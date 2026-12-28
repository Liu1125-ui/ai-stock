package com.aistock.user.portfolio;

import com.aistock.user.watchlist.IndexDailyClient;
import com.aistock.user.watchlist.IndustryClient;
import com.aistock.user.watchlist.RawDailyClient;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static com.aistock.user.portfolio.PortfolioAnalyticsRecords.*;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;

/** 真实组合分析：资金调整后净值曲线/回撤、波动与相关性、集中度、收益归因对账、沪深300共同日期基准。 */
@Service
public class PortfolioAnalyticsService {
    private static final MathContext MC=new MathContext(18,RoundingMode.HALF_UP);
    private static final String INDEX_ID="CSI_300";
    private final PortfolioLedgerService ledger;
    private final PortfolioValuationService valuations;
    private final RawDailyClient raw;
    private final IndexDailyClient index;
    private final IndustryClient industry;
    private final Clock clock;
    private final String token;
    private final BigDecimal threshold;

    @Autowired
    public PortfolioAnalyticsService(PortfolioLedgerService ledger,PortfolioValuationService valuations,
                                     RawDailyClient raw,IndexDailyClient index,IndustryClient industry,Clock clock,
                                     @Value("${aistock.internal.token:}")String token,
                                     @Value("${aistock.portfolio.concentration-threshold-percent:50}")BigDecimal threshold){
        this.ledger=ledger;this.valuations=valuations;this.raw=raw;this.index=index;this.industry=industry;this.clock=clock;this.token=token;
        this.threshold=threshold==null?new BigDecimal("50"):threshold;
    }

    public Analysis analyze(UUID owner){
        if(!ledger.active(owner))return new Analysis(false,null,null,null,null);
        LedgerData data=ledger.data(owner);
        List<Valuation> all=valuations.rows(owner);
        Set<String> staleDates=new TreeSet<>();
        Set<String> incompleteDates=new TreeSet<>();
        List<Valuation> valid=new ArrayList<>();
        for(Valuation valuation:all){
            if("INCOMPLETE".equals(valuation.state())){incompleteDates.add(valuation.valuationDate());}
            boolean matches=matchesLedger(data,valuation);
            if(!matches)staleDates.add(valuation.valuationDate());
            if("COMPLETE".equals(valuation.state())&&matches)valid.add(valuation);
        }
        valid.sort(Comparator.comparing(Valuation::valuationDate));
        Curve curve=buildCurve(data,valid,staleDates,incompleteDates);
        Risk risk=buildRisk(data,valid,all,curve,staleDates,incompleteDates);
        Attribution attribution=buildAttribution(data,all,staleDates);
        Benchmark benchmark=buildBenchmark(data,valid);
        return new Analysis(true,curve,risk,attribution,benchmark);
    }

    // ---------- 21 资产曲线 ----------

    private Curve buildCurve(LedgerData data,List<Valuation> valid,Set<String> staleDates,Set<String> incompleteDates){
        List<String> stale=List.copyOf(staleDates),incomplete=List.copyOf(incompleteDates);
        if(valid.isEmpty()){
            return new Curve("INSUFFICIENT","尚无完整估值，请先计算并保存估值",List.of(),null,null,null,null,null,stale,incomplete);
        }
        List<CurvePoint> points=new ArrayList<>();
        Valuation first=valid.get(0);
        points.add(new CurvePoint(first.valuationDate(),first.cashFen(),first.marketValueFen(),first.equityFen(),100.0,0.0));
        if(valid.size()<2){
            return new Curve("INSUFFICIENT","至少需要两个完整估值日才能计算区间收益与回撤",List.copyOf(points),
                    first.valuationDate(),first.valuationDate(),null,null,0L,stale,incomplete);
        }
        if(first.equityFen()<=0){
            return new Curve("INSUFFICIENT","期初估值为零，无法计算资金调整后收益与回撤",List.copyOf(points),
                    first.valuationDate(),valid.get(valid.size()-1).valuationDate(),null,null,null,stale,incomplete);
        }
        double indexValue=100.0,peak=100.0,maxDrawdown=0.0;
        BigDecimal factor=BigDecimal.ONE;
        boolean broken=false;
        Valuation previous=first;
        for(int i=1;i<valid.size();i++){
            Valuation current=valid.get(i);
            long flow=externalFlowBetween(data,previous.valuationDate(),current.valuationDate());
            if(previous.equityFen()<=0){broken=true;break;}
            BigDecimal ratio=BigDecimal.valueOf(current.equityFen()-flow).divide(BigDecimal.valueOf(previous.equityFen()),14,RoundingMode.HALF_UP);
            factor=factor.multiply(ratio,MC);
            indexValue=indexValue*((double)(current.equityFen()-flow)/(double)previous.equityFen());
            if(indexValue>peak)peak=indexValue;
            else if(peak>0)maxDrawdown=Math.max(maxDrawdown,(peak-indexValue)/peak*100.0);
            points.add(new CurvePoint(current.valuationDate(),current.cashFen(),current.marketValueFen(),current.equityFen(),
                    PortfolioSupport.round4(indexValue),PortfolioSupport.round4(indexValue-100.0)));
            previous=current;
        }
        String lastDate=points.get(points.size()-1).date();
        if(broken){
            return new Curve("INSUFFICIENT","区间内存在估值为零的日期，无法连续计算收益",List.copyOf(points),
                    first.valuationDate(),lastDate,null,null,null,stale,incomplete);
        }
        long totalFlow=externalFlowBetween(data,first.valuationDate(),lastDate);
        Double twr=PortfolioSupport.percent4(factor.subtract(BigDecimal.ONE).doubleValue());
        return new Curve("AVAILABLE",null,List.copyOf(points),first.valuationDate(),lastDate,
                twr,PortfolioSupport.round4(maxDrawdown),totalFlow,stale,incomplete);
    }

    private boolean matchesLedger(LedgerData data,Valuation valuation){
        LocalDate date=LocalDate.parse(valuation.valuationDate());
        DerivedState derived=ledger.derivedAt(data,date);
        if(derived.cashFen()!=valuation.cashFen())return false;
        List<LedgerPosition> holdings=derived.positions();
        List<ValuationPosition> stored=valuation.positions();
        if(holdings.size()!=stored.size())return false;
        for(int i=0;i<holdings.size();i++){
            LedgerPosition a=holdings.get(i);ValuationPosition b=stored.get(i);
            if(!a.instrumentId().equals(b.instrumentId())||a.quantity()!=b.quantity())return false;
        }
        return true;
    }

    /** 区间 (fromExclusive, toInclusive] 的外部净流入（DEPOSIT +，WITHDRAW 已存为负）。 */
    private static long externalFlowBetween(LedgerData data,String fromExclusive,String toInclusive){
        LocalDate from=LocalDate.parse(fromExclusive),to=LocalDate.parse(toInclusive);
        long total=0;
        for(TxRow row:data.rows()){
            if(!("DEPOSIT".equals(row.type())||"WITHDRAW".equals(row.type())))continue;
            if(row.tradeDate().isAfter(from)&&!row.tradeDate().isAfter(to))total=Math.addExact(total,row.amountFen());
        }
        return total;
    }

    // ---------- 22 风险分析 ----------

    private Risk buildRisk(LedgerData data,List<Valuation> valid,List<Valuation> all,Curve curve,Set<String> staleDates,Set<String> incompleteDates){
        String asOfDate=valid.isEmpty()?null:valid.get(valid.size()-1).valuationDate();
        Double curveDrawdown=curve==null?null:curve.maxDrawdownPercent();
        List<String> notes=new ArrayList<>();
        notes.add("波动与相关性按最近 21 个共同交易日（20 个日收益率）、当前持仓数量固定不变计算，未计入现金、交易与费用，口径与 ValuationRisk 一致。");
        notes.add("相关性与波动样本较短（20 个日收益率），仅作参考，不构成确定结论。");
        notes.add("最大回撤按已保存完整估值的资金调整后净值指数（剔除外部出入金影响）计算。");
        notes.add("行业风险按最新完整估值持仓市值与行情服务当前行业分类快照汇总；缺失分类计入未分类、不推断归属，不重算历史成分。");
        if(valid.isEmpty()){
            List<String> missing=new ArrayList<>();
            if(!incompleteDates.isEmpty())missing.add("存在 "+incompleteDates.size()+" 个不完整估值日（缺价不填零）");
            if(!staleDates.isEmpty())missing.add("存在 "+staleDates.size()+" 个与最新账本不一致的过期估值日");
            return new Risk(null,"UNAVAILABLE","尚无完整估值，无法计算波动与相关性",null,21,
                    new Correlation("UNAVAILABLE","尚无完整估值，无法计算相关性",null,List.of()),
                    new Concentration("UNAVAILABLE","尚无完整估值，无法计算集中度",null,null,
                            PortfolioSupport.round4(threshold.doubleValue()),null),
                    new IndustryRisk("UNAVAILABLE","尚无完整估值，无法计算行业风险",null,null,List.of(),0,0L,null),
                    curveDrawdown,List.copyOf(notes),List.copyOf(missing));
        }
        Valuation latest=valid.get(valid.size()-1);
        List<ValuationPosition> holdings=latest.positions().stream().filter(p->p.quantity()>0&&p.priceFen()!=null&&p.marketValueFen()!=null)
                .sorted(Comparator.comparing(ValuationPosition::instrumentId)).toList();
        Concentration concentration=concentration(holdings);
        IndustryRisk industry=industryRisk(holdings);
        List<String> missing=new ArrayList<>();
        if(!incompleteDates.isEmpty())missing.add("存在 "+incompleteDates.size()+" 个不完整估值日（缺价不填零，不计入曲线）");
        if(!staleDates.isEmpty())missing.add("存在 "+staleDates.size()+" 个与最新账本不一致的过期估值日");
        if(holdings.isEmpty()){
            return new Risk(latest.valuationDate(),"UNAVAILABLE","当前无持仓，无法计算波动与相关性",null,21,
                    new Correlation("NOT_APPLICABLE","当前无持仓，无需计算相关性",null,List.of()),
                    concentration,industry,curveDrawdown,List.copyOf(notes),List.copyOf(missing));
        }
        LocalDate asOf=LocalDate.parse(latest.valuationDate());
        Map<String,Map<String,Long>> series=new TreeMap<>();
        List<String> failures=new ArrayList<>();
        boolean quoteFailure=false;
        for(ValuationPosition holding:holdings){
            Map<String,Long> prices=fetchPriceMap(holding.instrumentId(),asOf.minusDays(60),asOf);
            if(prices==null){failures.add(holding.instrumentId()+" 行情不可用");quoteFailure=true;continue;}
            series.put(holding.instrumentId(),prices);
        }
        if(quoteFailure){
            missing.addAll(failures);
            String reason="部分持仓行情不可用："+String.join("、",failures);
            return new Risk(latest.valuationDate(),"UNAVAILABLE",reason,null,21,
                    new Correlation("UNAVAILABLE","行情数据不足，无法计算相关性",null,List.of()),
                    concentration,industry,curveDrawdown,List.copyOf(notes),List.copyOf(missing));
        }
        Set<String> common=null;
        for(Map<String,Long> prices:series.values()){
            if(common==null)common=new TreeSet<>(prices.keySet());
            else common.retainAll(prices.keySet());
        }
        List<String> commonDates=common==null?List.of():new ArrayList<>(common);
        if(commonDates.size()>21)commonDates=commonDates.subList(commonDates.size()-21,commonDates.size());
        Correlation correlation;
        if(holdings.size()==1){
            correlation=new Correlation("NOT_APPLICABLE","仅一只持仓，无需计算相关性",null,List.of());
        }else if(commonDates.size()<21){
            String reason="共同有效交易日不足 21 个（实际 "+commonDates.size()+" 个），样本不足不输出结论";
            if(holdings.size()>1)correlation=new Correlation("INSUFFICIENT",reason,null,List.of());
            else correlation=new Correlation("NOT_APPLICABLE","仅一只持仓，无需计算相关性",null,List.of());
            missing.add(reason);
            return new Risk(latest.valuationDate(),"INSUFFICIENT",reason,null,21,correlation,concentration,industry,curveDrawdown,List.copyOf(notes),List.copyOf(missing));
        }else{
            correlation=correlation(holdings,series,commonDates);
        }
        if(commonDates.size()<21){
            String reason="共同有效交易日不足 21 个（实际 "+commonDates.size()+" 个），样本不足不输出结论";
            missing.add(reason);
            return new Risk(latest.valuationDate(),"INSUFFICIENT",reason,null,21,correlation,concentration,industry,curveDrawdown,List.copyOf(notes),List.copyOf(missing));
        }
        double[] portfolioValues=new double[commonDates.size()];
        for(int t=0;t<commonDates.size();t++){
            long value=0;
            for(ValuationPosition holding:holdings){
                Long price=series.get(holding.instrumentId()).get(commonDates.get(t));
                value=Math.addExact(value,Math.multiplyExact(holding.quantity(),price));
            }
            portfolioValues[t]=value;
        }
        double[] returns=new double[commonDates.size()-1];
        for(int t=1;t<commonDates.size();t++)returns[t-1]=portfolioValues[t]/portfolioValues[t-1]-1.0;
        double mean=0;for(double r:returns)mean+=r;mean/=returns.length;
        double variance=0;for(double r:returns)variance+=(r-mean)*(r-mean);variance/=returns.length;
        Double volatility=PortfolioSupport.round4(Math.sqrt(variance)*100.0);
        return new Risk(latest.valuationDate(),"AVAILABLE",null,volatility,21,correlation,concentration,industry,
                curveDrawdown,List.copyOf(notes),List.copyOf(missing));
    }

    private Concentration concentration(List<ValuationPosition> holdings){
        double thresholdPercent=PortfolioSupport.round4(threshold.doubleValue());
        if(holdings.isEmpty())return new Concentration("UNAVAILABLE","当前无持仓，无法计算集中度",null,null,thresholdPercent,null);
        long total=0;
        for(ValuationPosition p:holdings)total=Math.addExact(total,p.marketValueFen());
        if(total<=0)return new Concentration("UNAVAILABLE","持仓总市值为零，无法计算集中度",null,null,thresholdPercent,null);
        ValuationPosition top=holdings.stream().sorted(Comparator.comparingLong(ValuationPosition::marketValueFen).reversed()
                .thenComparing(ValuationPosition::instrumentId)).findFirst().orElseThrow();
        BigDecimal weight=BigDecimal.valueOf(top.marketValueFen()).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total),8,RoundingMode.HALF_UP);
        boolean triggered=weight.compareTo(threshold)>0;
        return new Concentration("AVAILABLE",null,top.instrumentId(),PortfolioSupport.round4(weight.doubleValue()),thresholdPercent,triggered);
    }

    /**
     * 行业风险：按最新完整估值持仓市值与行情服务当前行业分类快照汇总。
     * 缺失/未知分类计入未分类，不推断归属；不重算历史成分。
     * 行情或分类不可用时只降级本段，不阻断其余风险指标。
     */
    private IndustryRisk industryRisk(List<ValuationPosition> holdings){
        if(holdings.isEmpty())return new IndustryRisk("UNAVAILABLE","当前无持仓，无法计算行业风险",null,null,List.of(),0,0L,null);
        long total=0;
        try{
            for(ValuationPosition holding:holdings)total=Math.addExact(total,holding.marketValueFen());
        }catch(ArithmeticException overflow){
            return new IndustryRisk("UNAVAILABLE","持仓市值超出可计算范围，无法计算行业风险",null,null,List.of(),0,0L,null);
        }
        if(total<=0)return new IndustryRisk("UNAVAILABLE","持仓总市值为零，无法计算行业风险",null,null,List.of(),0,0L,null);
        if(token==null||token.isBlank())
            return new IndustryRisk("UNAVAILABLE","行情服务内部令牌未配置，无法读取当前行业分类",null,null,List.of(),0,0L,null);
        // 行情内部接口每次最多 100 只；持仓超过 100 只时分批读取同一当前快照。
        List<String> ids=holdings.stream().map(ValuationPosition::instrumentId).distinct().toList();
        String standard=null,snapshotDate=null;
        Map<String,String> industryById=new HashMap<>();
        for(int start=0;start<ids.size();start+=100){
            List<String> batch=ids.subList(start,Math.min(start+100,ids.size()));
            IndustryClient.Snapshot snapshot;
            try{
                var reply=industry.industry(String.join(",",batch),token);
                if(reply==null||!"OK".equals(reply.code())||reply.data()==null)
                    return new IndustryRisk("UNAVAILABLE","行情服务行业分类暂不可用，未计算行业风险",null,null,List.of(),0,0L,null);
                snapshot=reply.data();
            }catch(RuntimeException error){
                return new IndustryRisk("UNAVAILABLE","行情服务行业分类暂不可用，未计算行业风险",null,null,List.of(),0,0L,null);
            }
            String partStandard=blankToNull(snapshot.standard()),partDate=blankToNull(snapshot.snapshotDate());
            if(snapshot.items()==null||snapshot.items().isEmpty())
                return new IndustryRisk("UNAVAILABLE","行情服务未配置当前行业分类快照，未计算行业风险",partStandard,partDate,List.of(),0,0L,null);
            if(standard==null&&snapshotDate==null){standard=partStandard;snapshotDate=partDate;}
            else if(!Objects.equals(standard,partStandard)||!Objects.equals(snapshotDate,partDate))
                return new IndustryRisk("UNAVAILABLE","行业分类快照在查询期间发生变化，请稍后重试",null,null,List.of(),0,0L,null);
            for(IndustryClient.Item item:snapshot.items()){
                if(item==null||item.instrumentId()==null||item.industry()==null||item.industry().isBlank())continue;
                industryById.put(item.instrumentId(),item.industry());
            }
        }
        Map<String,long[]> totals=new HashMap<>();
        int classifiedCount=0,unclassifiedCount=0;
        long classifiedValue=0,unclassifiedValue=0;
        for(ValuationPosition holding:holdings){
            String name=industryById.get(holding.instrumentId());
            if(name==null){
                unclassifiedCount++;
                unclassifiedValue=Math.addExact(unclassifiedValue,holding.marketValueFen());
                continue;
            }
            classifiedCount++;
            classifiedValue=Math.addExact(classifiedValue,holding.marketValueFen());
            long[] bucket=totals.computeIfAbsent(name,key->new long[2]);
            bucket[0]++;
            bucket[1]=Math.addExact(bucket[1],holding.marketValueFen());
        }
        double coverage=weightPercent(classifiedValue,total);
        if(classifiedCount==0)
            return new IndustryRisk("UNAVAILABLE","持仓股票均未匹配到当前行业分类（未分类 "+unclassifiedCount+" 只），不推断行业归属",
                    standard,snapshotDate,List.of(),unclassifiedCount,unclassifiedValue,coverage);
        List<IndustryGroup> groups=new ArrayList<>();
        for(var entry:totals.entrySet())
            groups.add(new IndustryGroup(entry.getKey(),(int)entry.getValue()[0],entry.getValue()[1],
                    weightPercent(entry.getValue()[1],total)));
        groups.sort(Comparator.comparingLong(IndustryGroup::marketValueFen).reversed().thenComparing(IndustryGroup::industry));
        String reason=classifiedCount<2
                ?"已分类持仓仅 "+classifiedCount+" 只（不足 2 只），样本不足，仅列示行业分布数据，不作确定行业集中风险结论"
                :null;
        return new IndustryRisk("AVAILABLE",reason,standard,snapshotDate,List.copyOf(groups),unclassifiedCount,unclassifiedValue,coverage);
    }

    /** 市值占比（百分比，4 位小数）：分母为最新完整估值全部持仓市值（含未分类）。 */
    private static double weightPercent(long value,long total){
        return PortfolioSupport.round4(BigDecimal.valueOf(value).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total),8,RoundingMode.HALF_UP).doubleValue());
    }

    private static String blankToNull(String value){return value==null||value.isBlank()?null:value;}

    private Correlation correlation(List<ValuationPosition> holdings,Map<String,Map<String,Long>> series,List<String> commonDates){
        List<CorrelationPair> pairs=new ArrayList<>();
        double sum=0;int valid=0;
        for(int i=0;i<holdings.size();i++){
            for(int j=i+1;j<holdings.size();j++){
                String a=holdings.get(i).instrumentId(),b=holdings.get(j).instrumentId();
                double[] ra=returns(series.get(a),commonDates),rb=returns(series.get(b),commonDates);
                Double value=pearson(ra,rb);
                pairs.add(new CorrelationPair(a,b,value));
                if(value!=null){sum+=value;valid++;}
            }
        }
        if(valid==0)return new Correlation("INSUFFICIENT","持仓收益率无波动，无法计算相关性",null,List.copyOf(pairs));
        return new Correlation("AVAILABLE",null,PortfolioSupport.round4(sum/valid),List.copyOf(pairs));
    }

    private static double[] returns(Map<String,Long> prices,List<String> dates){
        double[] out=new double[dates.size()-1];
        for(int t=1;t<dates.size();t++)out[t-1]=(double)prices.get(dates.get(t))/prices.get(dates.get(t-1))-1.0;
        return out;
    }

    private static Double pearson(double[] x,double[] y){
        double mx=0,my=0;for(int i=0;i<x.length;i++){mx+=x[i];my+=y[i];}mx/=x.length;my/=y.length;
        double cov=0,vx=0,vy=0;
        for(int i=0;i<x.length;i++){double dx=x[i]-mx,dy=y[i]-my;cov+=dx*dy;vx+=dx*dx;vy+=dy*dy;}
        if(vx<=0||vy<=0)return null;
        double r=cov/Math.sqrt(vx*vy);
        if(r>1.0)r=1.0;if(r<-1.0)r=-1.0;
        return PortfolioSupport.round4(r);
    }

    /** 区间 RAW 正常收盘价（date → 分）；行情不可用/空返回 null。 */
    private Map<String,Long> fetchPriceMap(String instrumentId,LocalDate from,LocalDate to){
        if(token==null||token.isBlank())return null;
        try{
            var reply=raw.rawDaily(instrumentId,from.toString(),to.toString(),token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null||reply.data().bars()==null)return null;
            Map<String,Long> map=new TreeMap<>();
            for(var bar:reply.data().bars()){
                if(bar==null||bar.tradeStatus()!=1)continue;
                Long fen=PortfolioSupport.priceFen(bar.close());
                if(fen!=null)map.put(bar.date(),fen);
            }
            return map;
        }catch(RuntimeException error){return null;}
    }

    private Long quoteAt(String instrumentId,LocalDate date){
        if(token==null||token.isBlank())return null;
        try{
            var reply=raw.rawDaily(instrumentId,date.toString(),date.toString(),token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null||reply.data().bars()==null)return null;
            for(var bar:reply.data().bars()){
                if(bar!=null&&date.toString().equals(bar.date())&&bar.tradeStatus()==1)return PortfolioSupport.priceFen(bar.close());
            }
            return null;
        }catch(RuntimeException error){return null;}
    }

    // ---------- 23 收益归因 ----------

    private Attribution buildAttribution(LedgerData data,List<Valuation> all,Set<String> staleDates){
        List<Valuation> complete=all.stream().filter(v->"COMPLETE".equals(v.state())).sorted(Comparator.comparing(Valuation::valuationDate)).toList();
        for(Valuation valuation:complete){
            if(staleDates.contains(valuation.valuationDate()))
                return attributionState("STALE","存在早于最新账本流水的完整估值，请重新计算对应日期估值后再对账",null,null);
        }
        if(complete.size()<2)return attributionState("INSUFFICIENT","至少需要两个完整估值日才能计算收益归因",null,null);
        Valuation start=complete.get(0),end=complete.get(complete.size()-1);
        String from=start.valuationDate(),to=end.valuationDate();
        Map<String,Long> startPrices=new TreeMap<>(),endPrices=new TreeMap<>();
        for(ValuationPosition p:start.positions())startPrices.put(p.instrumentId(),p.priceFen());
        for(ValuationPosition p:end.positions())endPrices.put(p.instrumentId(),p.priceFen());
        List<TxRow> period=new ArrayList<>();
        Set<String> needed=new TreeSet<>();
        needed.addAll(startPrices.keySet());needed.addAll(endPrices.keySet());
        LocalDate fromDate=LocalDate.parse(from),toDate=LocalDate.parse(to);
        for(TxRow row:data.rows()){
            if(!row.tradeDate().isAfter(fromDate)||row.tradeDate().isAfter(toDate))continue;
            period.add(row);
            if(row.instrumentId()!=null&&("BUY".equals(row.type())||"SELL".equals(row.type())||("CORRECTION".equals(row.type())&&row.quantity()!=null)))
                needed.add(row.instrumentId());
        }
        Map<String,Long> resolvedEnd=new TreeMap<>(endPrices);
        for(String instrument:needed){
            if(resolvedEnd.containsKey(instrument))continue;
            Long price=quoteAt(instrument,toDate);
            if(price==null)return attributionState("UNAVAILABLE","缺少 "+instrument+" 在 "+to+" 的收盘价，无法完成收益归因",from,to);
            resolvedEnd.put(instrument,price);
        }
        try{
            long priceImpact=0;
            for(ValuationPosition p:start.positions()){
                long delta=Math.subtractExact(resolvedEnd.get(p.instrumentId()),p.priceFen());
                priceImpact=Math.addExact(priceImpact,Math.multiplyExact(p.quantity(),delta));
            }
            long tradeImpact=0,feeOutflow=0,dividends=0,corrections=0,externalFlow=0;
            for(TxRow row:period){
                switch(row.type()){
                    case "BUY","SELL" -> {
                        long endPrice=resolvedEnd.get(row.instrumentId());
                        long signed=("BUY".equals(row.type())?1:-1)*row.quantity();
                        tradeImpact=Math.addExact(tradeImpact,Math.multiplyExact(signed,Math.subtractExact(endPrice,row.priceFen())));
                        feeOutflow=Math.addExact(feeOutflow,row.feeFen());
                    }
                    case "DIVIDEND" -> dividends=Math.addExact(dividends,row.amountFen());
                    case "FEE" -> feeOutflow=Math.addExact(feeOutflow,-row.amountFen());
                    case "DEPOSIT","WITHDRAW" -> externalFlow=Math.addExact(externalFlow,row.amountFen());
                    case "CORRECTION" -> {
                        long impact=row.amountFen();
                        if(row.quantity()!=null)impact=Math.addExact(impact,Math.multiplyExact(row.quantity(),resolvedEnd.get(row.instrumentId())));
                        corrections=Math.addExact(corrections,impact);
                    }
                    default -> { }
                }
            }
            long feeImpact=-feeOutflow;
            long actual=Math.subtractExact(end.equityFen(),start.equityFen());
            long netGain=Math.subtractExact(actual,externalFlow);
            long sum=priceImpact;
            for(long item:new long[]{tradeImpact,dividends,feeImpact,corrections,externalFlow})sum=Math.addExact(sum,item);
            long difference=Math.subtractExact(sum,actual);
            return new Attribution("AVAILABLE",null,from,to,start.equityFen(),end.equityFen(),externalFlow,netGain,
                    priceImpact,tradeImpact,dividends,feeImpact,corrections,externalFlow,actual,difference,difference==0);
        }catch(ArithmeticException overflow){
            return attributionState("UNAVAILABLE","金额超出可计算范围，无法完成收益归因",from,to);
        }
    }

    private static Attribution attributionState(String state,String reason,String from,String to){
        return new Attribution(state,reason,from,to,null,null,null,null,null,null,null,null,null,null,null,null,null);
    }

    // ---------- 24 基准对照 ----------

    private Benchmark buildBenchmark(LedgerData data,List<Valuation> valid){
        String indexName="沪深300",indexType="价格指数（不含分红）";
        if(valid.isEmpty())
            return benchmarkUnavailable("尚无完整估值，无法计算基准对照",null,null,null,List.of(),indexName,indexType);
        String from=valid.get(0).valuationDate(),to=valid.get(valid.size()-1).valuationDate();
        if(token==null||token.isBlank())
            return benchmarkUnavailable("指数行情服务未配置，基准暂不可用",from,to,null,List.of(),indexName,indexType);
        Map<String,BigDecimal> closes=new TreeMap<>();
        try{
            var reply=index.indexDaily(INDEX_ID,from,to,token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null||!"AVAILABLE".equals(reply.data().state())||reply.data().points()==null)
                return benchmarkUnavailable("沪深300指数行情暂不可用或覆盖不足",from,to,null,List.of(),indexName,indexType);
            for(var point:reply.data().points()){
                if(point==null||point.date()==null||point.close()==null)continue;
                try{
                    BigDecimal close=new BigDecimal(point.close().strip());
                    if(close.signum()>0)closes.put(point.date(),close);
                }catch(RuntimeException ignored){/* 非法点位不参与比较 */}
            }
        }catch(RuntimeException error){
            return benchmarkUnavailable("沪深300指数行情暂不可用或覆盖不足",from,to,null,List.of(),indexName,indexType);
        }
        Map<String,Valuation> byDate=new HashMap<>();
        for(Valuation valuation:valid)byDate.put(valuation.valuationDate(),valuation);
        List<String> common=new ArrayList<>();
        for(String date:byDate.keySet())if(closes.containsKey(date))common.add(date);
        common.sort(Comparator.naturalOrder());
        if(common.size()<2)return benchmarkUnavailable("组合估值与沪深300共同日期不足两个，不比较",from,to,common.size(),List.of(),indexName,indexType);
        List<BenchmarkPoint> points=new ArrayList<>();
        BigDecimal factor=BigDecimal.ONE;
        double indexValue=100.0;
        String first=common.get(0);
        points.add(new BenchmarkPoint(first,100.0,closes.get(first).stripTrailingZeros().toPlainString()));
        String previousDate=first;
        Valuation previous=byDate.get(first);
        if(previous.equityFen()<=0)return benchmarkUnavailable("组合起始估值为零，无法比较基准",from,to,common.size(),List.of(),indexName,indexType);
        for(int i=1;i<common.size();i++){
            String currentDate=common.get(i);
            Valuation current=byDate.get(currentDate);
            if(previous.equityFen()<=0)return benchmarkUnavailable("组合中间估值为零，无法比较基准",from,to,common.size(),List.of(),indexName,indexType);
            long flow=externalFlowBetween(data,previousDate,currentDate);
            BigDecimal ratio=BigDecimal.valueOf(current.equityFen()-flow).divide(BigDecimal.valueOf(previous.equityFen()),14,RoundingMode.HALF_UP);
            factor=factor.multiply(ratio,MC);
            indexValue=indexValue*((double)(current.equityFen()-flow)/(double)previous.equityFen());
            points.add(new BenchmarkPoint(currentDate,PortfolioSupport.round4(indexValue),closes.get(currentDate).stripTrailingZeros().toPlainString()));
            previous=current;previousDate=currentDate;
        }
        BigDecimal benchmarkReturn=closes.get(common.get(common.size()-1))
                .divide(closes.get(first),14,RoundingMode.HALF_UP).subtract(BigDecimal.ONE);
        double portfolioReturn=PortfolioSupport.percent4(factor.subtract(BigDecimal.ONE).doubleValue());
        double benchmarkPercent=PortfolioSupport.percent4(benchmarkReturn.doubleValue());
        return new Benchmark("AVAILABLE",null,INDEX_ID,indexName,indexType,from,to,common.size(),
                portfolioReturn,benchmarkPercent,PortfolioSupport.round4(portfolioReturn-benchmarkPercent),List.copyOf(points));
    }

    private static Benchmark benchmarkUnavailable(String reason,String from,String to,Integer commonDates,List<BenchmarkPoint> points,String indexName,String indexType){
        return new Benchmark("UNAVAILABLE",reason,INDEX_ID,indexName,indexType,from,to,commonDates,null,null,null,List.copyOf(points));
    }
}
