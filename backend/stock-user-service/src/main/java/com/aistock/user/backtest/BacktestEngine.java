package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.BoardLotRules;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * 纯函数历史回测引擎（25–27 + P2-6）：只用截至当前交易日的数据推进，收盘信号在下一正常交易日开盘成交。
 * 金额以整数分、费率以整数 ppm 计算，不使用浮点；不连接模拟账户或预测服务。
 */
public final class BacktestEngine {
    private static final BigDecimal ONE_MILLION=BigDecimal.valueOf(1_000_000L);
    private static final BigDecimal HUNDRED=BigDecimal.valueOf(100L);
    private static final MathContext SQRT_CTX=new MathContext(18,RoundingMode.HALF_UP);
    private static final long LOT=100L;
    private static final Set<String> SUPPORTED_KINDS=Set.of("BUY_HOLD","DUAL_MA","MACD_CROSS","RSI_REVERSION","BOLL_BREAK","CUSTOM_STRATEGY");

    private BacktestEngine(){}

    public record Config(String kind,LocalDate startDate,LocalDate endDate,long initialCapitalFen,
                         StrategyFees fees,StrategyParameters parameters,String instrumentId,boolean limitCheckEnabled,
                         com.aistock.user.strategy.StrategyDomainRecords.ConditionTree customConditions,
                         com.aistock.user.strategy.StrategyDomainRecords.ExitPlanConfig customExitPlan,
                         List<BigDecimal> barAmountsYuan){
        public Config(String kind,LocalDate startDate,LocalDate endDate,long initialCapitalFen,
                      StrategyFees fees,StrategyParameters parameters){
            this(kind,startDate,endDate,initialCapitalFen,fees,parameters,null,false,null,null,null);
        }
        public Config(String kind,LocalDate startDate,LocalDate endDate,long initialCapitalFen,
                      StrategyFees fees,StrategyParameters parameters,String instrumentId,boolean limitCheckEnabled){
            this(kind,startDate,endDate,initialCapitalFen,fees,parameters,instrumentId,limitCheckEnabled,null,null,null);
        }
    }
    public record Bar(LocalDate date,long openFen,long closeFen,Long highFen,Long lowFen){
        public Bar(LocalDate date,long openFen,long closeFen){this(date,openFen,closeFen,null,null);}
    }
    public record Output(BacktestMetrics metrics,List<Trade> trades,List<EquityPoint> equityCurve,
                         List<Signal> signals,Recalculation recalculation,List<String> warnings){}

    private record FeeParts(long commissionFen,long stampFen,long transferFen,long totalFen){}
    private record Pending(LocalDate signalDate,String action,String reason){}
    private record Outcome(Trade trade,String skipReason,Long realizedPnlFen){}

    private static final class State {
        long cash;
        long position;
        long costBasis;
        long entryPriceFen;
        long peakCloseFen;
        long totalFees;
        LocalDate lastBuyDate;
        State(long cash){this.cash=cash;}
    }

    public static Output run(Config config,List<Bar> supplied){
        if(config==null||config.startDate()==null||config.endDate()==null||config.endDate().isBefore(config.startDate()))
            throw dataInsufficient("回测区间无效");
        if(config.initialCapitalFen()<=0)throw calculationError("初始资金须为正数");
        String kind=config.kind();
        if(!SUPPORTED_KINDS.contains(kind))throw calculationError("不支持的策略类型");
        List<Bar> bars=new ArrayList<>(supplied==null?List.of():supplied);
        bars.sort(Comparator.comparing(Bar::date));
        for(int i=0;i<bars.size();i++){
            Bar bar=bars.get(i);
            if(bar==null||bar.date()==null||bar.openFen()<=0||bar.closeFen()<=0)throw dataInsufficient("行情存在无效价格或日期");
            if(i>0&&bars.get(i-1).date().equals(bar.date()))throw dataInsufficient("行情日期存在重复");
        }
        List<Bar> rangeBars=new ArrayList<>();
        for(Bar bar:bars)if(!bar.date().isBefore(config.startDate())&&!bar.date().isAfter(config.endDate()))rangeBars.add(bar);
        if(rangeBars.isEmpty())throw dataInsufficient("所选区间内没有可用交易日行情，无法回测");

        StrategyParameters params=config.parameters()==null?new StrategyParameters(null,null):config.parameters();
        boolean buyHold="BUY_HOLD".equals(kind);
        boolean dual="DUAL_MA".equals(kind);
        int shortWindow=0,longWindow=0;
        if(dual){
            if(params.shortWindow()==null||params.longWindow()==null)throw calculationError("双均线策略缺少窗口参数");
            shortWindow=params.shortWindow();longWindow=params.longWindow();
            if(shortWindow<2||longWindow<3||longWindow>250||shortWindow>=longWindow)throw calculationError("双均线窗口参数无效");
            if(bars.size()<longWindow)throw dataInsufficient("历史行情不足长期均线窗口（需 "+longWindow+" 个正常交易日，实际 "+bars.size()+" 个）");
        }
        int macdFast=params.fastWindow()==null?12:params.fastWindow();
        int macdSlow=params.slowWindow()==null?26:params.slowWindow();
        int macdSignal=params.signalWindow()==null?9:params.signalWindow();
        if("MACD_CROSS".equals(kind)){
            if(macdFast<2||macdSlow<=macdFast||macdSlow>120||macdSignal<2||macdSignal>60)throw calculationError("MACD 参数无效");
            if(bars.size()<macdSlow+macdSignal)throw dataInsufficient("历史行情不足 MACD 预热窗口");
        }
        int rsiPeriod=params.rsiPeriod()==null?14:params.rsiPeriod();
        int oversold=params.oversold()==null?30:params.oversold();
        int overbought=params.overbought()==null?70:params.overbought();
        if("RSI_REVERSION".equals(kind)){
            if(rsiPeriod<2||rsiPeriod>60||oversold<5||overbought>95||oversold>=overbought)throw calculationError("RSI 参数无效");
            if(bars.size()<rsiPeriod+2)throw dataInsufficient("历史行情不足 RSI 预热窗口");
        }
        int bollPeriod=params.bollPeriod()==null?20:params.bollPeriod();
        int bollK=params.bollK()==null?2:params.bollK();
        if("BOLL_BREAK".equals(kind)){
            if(bollPeriod<5||bollPeriod>120||bollK<1||bollK>5)throw calculationError("BOLL 参数无效");
            if(bars.size()<bollPeriod)throw dataInsufficient("历史行情不足布林带预热窗口");
        }
        Integer stopLossPpm=params.stopLossPpm();
        Integer takeProfitPpm=params.takeProfitPpm();
        Integer trailingStopPpm=params.trailingStopPpm();
        int positionRatioPpm=params.positionRatioPpm()==null?1_000_000:params.positionRatioPpm();
        if(positionRatioPpm<100_000||positionRatioPpm>1_000_000)throw calculationError("单次目标仓位比例须在 10% 至 100% 之间");

        // Precompute indicator arrays using strictly causal prefix passes over bars[].
        BigDecimal[] macdDif=null,macdDea=null,rsiArr=null,ma5Arr=null,ma20Arr=null;
        boolean isCustom="CUSTOM_STRATEGY".equals(kind);
        if("MACD_CROSS".equals(kind)){
            var out=computeMacd(bars,macdFast,macdSlow,macdSignal);
            macdDif=out[0];macdDea=out[1];
        }else if("RSI_REVERSION".equals(kind)){
            rsiArr=computeRsi(bars,rsiPeriod);
        }else if(isCustom){
            if(config.customConditions()==null||config.customExitPlan()==null)throw calculationError("自定义策略缺少条件或退出配置快照");
            var out=computeMacd(bars,12,26,9);
            macdDif=out[0];macdDea=out[1];
            rsiArr=computeRsi(bars,14);
            ma5Arr=computeSma(bars,5);
            ma20Arr=computeSma(bars,20);
        }

        Map<LocalDate,Integer> indexByDate=new HashMap<>();
        for(int i=0;i<bars.size();i++)indexByDate.put(bars.get(i).date(),i);
        List<String> warnings=new ArrayList<>();
        int firstRangeIndex=indexByDate.get(rangeBars.get(0).date());
        if(dual&&firstRangeIndex<longWindow-1)
            warnings.add("区间开始前历史日线不足长期均线窗口，均线信号将在积累满 "+longWindow+" 个正常交易日后开始。");
        if(config.limitCheckEnabled())
            warnings.add("已启用一字涨跌停过滤（按常规板块 10%/20% 近似估算 "+BoardLotRules.LIMIT_PRICE_BASIS_CURRENT_NAME+"，不含历史逐日 ST 状态）。");
        if(isCustom)
            warnings.add("自定义策略回放不包含历史 Transformer 五日预测前瞻（无逐日历史预测快照），含预测字段条件按待数据三值逻辑处理；按单次目标仓位比例推进。");

        State state=new State(config.initialCapitalFen());
        List<Trade> trades=new ArrayList<>();
        List<Signal> signals=new ArrayList<>();
        List<EquityPoint> curve=new ArrayList<>();
        Pending pending=null;
        int target=0;
        long peak=config.initialCapitalFen();
        int currentDdDays=0,maxDdDays=0;
        BigDecimal maxDrawdown=BigDecimal.ZERO.setScale(4,RoundingMode.HALF_UP);
        BigDecimal initial=BigDecimal.valueOf(config.initialCapitalFen());

        for(int r=0;r<rangeBars.size();r++){
            Bar bar=rangeBars.get(r);
            int index=indexByDate.get(bar.date());
            Long prevCloseFen=index>0?bars.get(index-1).closeFen():null;

            if(buyHold&&r==0){
                Outcome outcome=execute(config,state,bar,prevCloseFen,positionRatioPpm,"BUY","买入持有：首个交易日开盘建仓");
                recordOutcome(trades,signals,bar.date(),bar.date(),"BUY","买入持有：首个交易日开盘建仓",outcome);
            }else if(pending!=null){
                Outcome outcome=execute(config,state,bar,prevCloseFen,positionRatioPpm,pending.action(),pending.reason());
                recordOutcome(trades,signals,pending.signalDate(),bar.date(),pending.action(),pending.reason(),outcome);
                // If one-word limit-down blocked a sell, keep pending sell for the next open day.
                boolean deferLimitSell="SELL".equals(pending.action())&&outcome.trade()==null
                        &&outcome.skipReason()!=null&&outcome.skipReason().contains("一字跌停");
                // Roll back target when a BUY is skipped so later valid buy signals are not permanently suppressed.
                if("BUY".equals(pending.action())&&outcome.trade()==null&&state.position==0){
                    target=0;
                }
                pending=deferLimitSell?pending:null;
            }

            if(state.position>0&&bar.closeFen()>state.peakCloseFen){
                state.peakCloseFen=bar.closeFen();
            }

            long equity=add(mul(state.position,bar.closeFen()),state.cash);
            String nav=BigDecimal.valueOf(equity).divide(initial,6,RoundingMode.HALF_UP).toPlainString();
            if(equity>=peak){peak=equity;currentDdDays=0;}
            else{currentDdDays++;if(currentDdDays>maxDdDays)maxDdDays=currentDdDays;}
            BigDecimal drawdown=BigDecimal.valueOf(peak-equity).multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(peak),4,RoundingMode.HALF_UP);
            if(drawdown.compareTo(maxDrawdown)>0)maxDrawdown=drawdown;
            curve.add(new EquityPoint(bar.date().toString(),state.cash,state.position,bar.closeFen(),equity,nav,drawdown.toPlainString()));

            if(pending!=null)continue;

            // Optional risk controls on held position (signal at close, execute next trading day open, respects T+1).
            String riskReason=checkRiskExit(state,bar.closeFen(),stopLossPpm,takeProfitPpm,trailingStopPpm);
            if(riskReason!=null){
                target=0;
                if(r+1<rangeBars.size())pending=new Pending(bar.date(),"SELL",riskReason);
                else signals.add(new Signal(bar.date().toString(),"SELL",riskReason+"；区间结束，无下一交易日执行",null,"SKIPPED"));
                continue;
            }

            // Evaluate strategy signal strictly using data up to `index`.
            Pending next=isCustom
                    ? evaluateCustomStrategy(config,bars,index,bar,state,target,ma5Arr,ma20Arr,macdDif,macdDea,rsiArr)
                    : evaluateStrategy(kind,bars,index,bar,target,shortWindow,longWindow,
                            macdDif,macdDea,rsiArr,oversold,overbought,bollPeriod,bollK);
            if(next!=null){
                target="BUY".equals(next.action())?1:0;
                if(r+1<rangeBars.size())pending=next;
                else signals.add(new Signal(bar.date().toString(),next.action(),next.reason()+"；区间结束，无下一交易日执行",null,"SKIPPED"));
            }
        }

        Bar last=rangeBars.get(rangeBars.size()-1);
        long finalEquity=add(state.cash,mul(state.position,last.closeFen()));
        long finalPositionValue=mul(state.position,last.closeFen());
        long closed=0,wins=0,losses=0,flat=0;
        long winSum=0,lossAbsSum=0;
        for(Trade trade:trades){
            if(!"SELL".equals(trade.side()))continue;
            closed++;
            long pnl=trade.realizedPnlFen()==null?0:trade.realizedPnlFen();
            if(pnl>0){wins++;winSum+=pnl;}else if(pnl<0){losses++;lossAbsSum+=(-pnl);}else flat++;
        }
        String winRate=closed==0?null:BigDecimal.valueOf(wins*100L).divide(BigDecimal.valueOf(closed),4,RoundingMode.HALF_UP).toPlainString();
        String totalReturn=BigDecimal.valueOf(finalEquity-config.initialCapitalFen()).multiply(HUNDRED)
                .divide(initial,4,RoundingMode.HALF_UP).toPlainString();
        String finalNav=BigDecimal.valueOf(finalEquity).divide(initial,6,RoundingMode.HALF_UP).toPlainString();
        if(buyHold&&trades.isEmpty())warnings.add("初始资金不足以按 100 股整手买入，未产生交易。");
        if(!buyHold&&trades.isEmpty()&&signals.isEmpty())warnings.add(dual?"区间内未产生均线交叉信号。":"区间内未产生策略交易信号。");

        Recalculation recalculation=recalculate(config,trades);
        if(!recalculation.passed())throw calculationError("回测逐笔复算不一致");

        String feeDrag=BigDecimal.valueOf(state.totalFees).multiply(HUNDRED)
                .divide(initial,4,RoundingMode.HALF_UP).toPlainString();
        String profitLossRatio=(wins>0&&losses>0&&lossAbsSum>0)
                ?BigDecimal.valueOf(winSum).multiply(BigDecimal.valueOf(losses))
                .divide(BigDecimal.valueOf(lossAbsSum).multiply(BigDecimal.valueOf(wins)),4,RoundingMode.HALF_UP).toPlainString()
                :null;
        String annualized=computeAnnualizedReturn(config.initialCapitalFen(),finalEquity,rangeBars.size());
        String sharpe=computeSharpeRatio(curve);

        BacktestMetrics metrics=new BacktestMetrics(config.initialCapitalFen(),finalEquity,state.cash,state.position,
                finalPositionValue,totalReturn,finalNav,maxDrawdown.toPlainString(),state.totalFees,trades.size(),closed,
                wins,losses,flat,winRate,annualized,sharpe,profitLossRatio,maxDdDays,feeDrag);
        return new Output(metrics,List.copyOf(trades),List.copyOf(curve),List.copyOf(signals),recalculation,List.copyOf(warnings));
    }

    private static void recordOutcome(List<Trade> trades,List<Signal> signals,LocalDate signalDate,LocalDate execDate,
                                      String action,String reason,Outcome outcome){
        if(outcome.trade()!=null){
            trades.add(outcome.trade());
            signals.add(new Signal(signalDate.toString(),action,reason,execDate.toString(),"EXECUTED"));
        }else{
            signals.add(new Signal(signalDate.toString(),action,reason+"（"+outcome.skipReason()+"）",execDate.toString(),"SKIPPED"));
        }
    }

    private static String checkRiskExit(State state,long closeFen,Integer stopLossPpm,Integer takeProfitPpm,Integer trailingStopPpm){
        if(state.position<=0||state.entryPriceFen<=0)return null;
        if(stopLossPpm!=null&&stopLossPpm>0){
            long trigger=BigDecimal.valueOf(state.entryPriceFen)
                    .multiply(BigDecimal.valueOf(1_000_000L-stopLossPpm))
                    .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
            if(closeFen<=trigger)return "固定止损触发";
        }
        if(takeProfitPpm!=null&&takeProfitPpm>0){
            long trigger=BigDecimal.valueOf(state.entryPriceFen)
                    .multiply(BigDecimal.valueOf(1_000_000L+takeProfitPpm))
                    .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
            if(closeFen>=trigger)return "固定止盈触发";
        }
        if(trailingStopPpm!=null&&trailingStopPpm>0&&state.peakCloseFen>0){
            long trigger=BigDecimal.valueOf(state.peakCloseFen)
                    .multiply(BigDecimal.valueOf(1_000_000L-trailingStopPpm))
                    .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
            if(closeFen<=trigger)return "移动止损触发";
        }
        return null;
    }

    private static Pending evaluateStrategy(String kind,List<Bar> bars,int index,Bar bar,int target,
                                            int shortWindow,int longWindow,
                                            BigDecimal[] macdDif,BigDecimal[] macdDea,
                                            BigDecimal[] rsiArr,int oversold,int overbought,
                                            int bollPeriod,int bollK){
        if("DUAL_MA".equals(kind)){
            if(index<longWindow-1)return null;
            BigInteger sumFast=BigInteger.ZERO,sumSlow=BigInteger.ZERO;
            for(int k=index-shortWindow+1;k<=index;k++)sumFast=sumFast.add(BigInteger.valueOf(bars.get(k).closeFen()));
            for(int k=index-longWindow+1;k<=index;k++)sumSlow=sumSlow.add(BigInteger.valueOf(bars.get(k).closeFen()));
            int cmp=sumFast.multiply(BigInteger.valueOf(longWindow)).compareTo(sumSlow.multiply(BigInteger.valueOf(shortWindow)));
            if(cmp==0)return null;
            int desired=cmp>0?1:0;
            if(desired==target)return null;
            return new Pending(bar.date(),desired==1?"BUY":"SELL",
                    desired==1?"双均线金叉：短期均线上穿长期均线":"双均线死叉：短期均线下穿长期均线");
        }
        if("MACD_CROSS".equals(kind)&&index>=1&&macdDif[index]!=null&&macdDea[index]!=null&&macdDif[index-1]!=null&&macdDea[index-1]!=null){
            int prevCmp=macdDif[index-1].compareTo(macdDea[index-1]);
            int curCmp=macdDif[index].compareTo(macdDea[index]);
            if(target==0&&prevCmp<=0&&curCmp>0)return new Pending(bar.date(),"BUY","MACD 金叉：DIF 上穿 DEA");
            if(target==1&&prevCmp>=0&&curCmp<0)return new Pending(bar.date(),"SELL","MACD 死叉：DIF 下穿 DEA");
            return null;
        }
        if("RSI_REVERSION".equals(kind)&&index>=1&&rsiArr[index]!=null&&rsiArr[index-1]!=null){
            BigDecimal os=BigDecimal.valueOf(oversold),ob=BigDecimal.valueOf(overbought);
            if(target==0&&rsiArr[index-1].compareTo(os)<=0&&rsiArr[index].compareTo(os)>0)
                return new Pending(bar.date(),"BUY","RSI 回升突破超卖线 "+oversold);
            if(target==1&&rsiArr[index].compareTo(ob)>=0)
                return new Pending(bar.date(),"SELL","RSI 触及超买线 "+overbought);
            return null;
        }
        if("BOLL_BREAK".equals(kind)&&index>=bollPeriod){
            BigDecimal[] prevBand=computeBoll(bars,index-1,bollPeriod,bollK);
            BigDecimal[] curBand=computeBoll(bars,index,bollPeriod,bollK);
            BigDecimal prevClose=BigDecimal.valueOf(bars.get(index-1).closeFen());
            BigDecimal curClose=BigDecimal.valueOf(bar.closeFen());
            if(target==0&&prevClose.compareTo(prevBand[1])<=0&&curClose.compareTo(curBand[1])>0)
                return new Pending(bar.date(),"BUY","BOLL 下轨反弹买入");
            if(target==1&&curClose.compareTo(curBand[0])>=0)
                return new Pending(bar.date(),"SELL","BOLL 触及上轨卖出");
        }
        return null;
    }

    private static BigDecimal[] computeSma(List<Bar> bars,int window){
        int n=bars.size();
        BigDecimal[] sma=new BigDecimal[n];
        BigInteger sum=BigInteger.ZERO;
        for(int i=0;i<n;i++){
            sum=sum.add(BigInteger.valueOf(bars.get(i).closeFen()));
            if(i>=window)sum=sum.subtract(BigInteger.valueOf(bars.get(i-window).closeFen()));
            if(i>=window-1)sma[i]=new BigDecimal(sum).divide(BigDecimal.valueOf(window*100L),4,RoundingMode.HALF_UP);
        }
        return sma;
    }

    private static Pending evaluateCustomStrategy(
            Config config,List<Bar> bars,int index,Bar bar,State state,int target,
            BigDecimal[] ma5Arr,BigDecimal[] ma20Arr,BigDecimal[] macdDif,BigDecimal[] macdDea,BigDecimal[] rsiArr){
        Long highExcl=null,lowExcl=null;
        if(index>=1){
            for(int k=Math.max(0,index-20);k<index;k++){
                long c=bars.get(k).closeFen();
                if(highExcl==null||c>highExcl)highExcl=c;
                if(lowExcl==null||c<lowExcl)lowExcl=c;
            }
        }
        long highIncl=bar.closeFen();
        for(int k=Math.max(0,index-19);k<=index;k++){
            if(bars.get(k).closeFen()>highIncl)highIncl=bars.get(k).closeFen();
        }
        BigDecimal dd20=highIncl>0?BigDecimal.valueOf(highIncl-bar.closeFen()).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(highIncl),4,RoundingMode.HALF_UP):null;
        int downDays=0;
        for(int k=index;k>=1;k--){
            if(bars.get(k).closeFen()<bars.get(k-1).closeFen())downDays++;
            else break;
        }
        BigDecimal ret1d=index>=1&&bars.get(index-1).closeFen()>0
                ?BigDecimal.valueOf(bar.closeFen()-bars.get(index-1).closeFen()).multiply(HUNDRED)
                        .divide(BigDecimal.valueOf(bars.get(index-1).closeFen()),4,RoundingMode.HALF_UP):null;
        BigDecimal volRatio=null;
        var amts=config.barAmountsYuan();
        if(amts!=null&&amts.size()==bars.size()&&index>=24){
            BigDecimal a5=avgAmt(amts,index-4,index+1);
            BigDecimal a20=avgAmt(amts,index-24,index-4);
            if(a5!=null&&a20!=null&&a20.signum()>0)volRatio=a5.divide(a20,4,RoundingMode.HALF_UP);
        }
        var snap=new com.aistock.user.strategy.StrategyDomainRecords.MarketBarSnapshot(
                config.instrumentId()==null?"SH600000":config.instrumentId(),
                bar.date(),"bt-v1",false,false,false,
                bar.closeFen(),index>=1?bars.get(index-1).closeFen():null,
                ma5Arr[index],index>=1?ma5Arr[index-1]:null,
                ma20Arr[index],index>=1?ma20Arr[index-1]:null,
                macdDif[index]==null?null:macdDif[index].movePointLeft(2),
                index>=1&&macdDif[index-1]!=null?macdDif[index-1].movePointLeft(2):null,
                macdDea[index]==null?null:macdDea[index].movePointLeft(2),
                index>=1&&macdDea[index-1]!=null?macdDea[index-1].movePointLeft(2):null,
                rsiArr[index],index>=1?rsiArr[index-1]:null,
                volRatio,dd20,highExcl,lowExcl,downDays,ret1d,null,null);
        if(target==1&&state.position>0){
            long avgCost=state.costBasis>0?state.costBasis/state.position:state.entryPriceFen;
            int holdDays=state.lastBuyDate==null?1:(int)Math.max(1L,java.time.temporal.ChronoUnit.DAYS.between(state.lastBuyDate,bar.date()));
            var exitRes=com.aistock.user.strategy.StrategyExitEngine.evaluate(
                    config.customExitPlan(),snap,state.position,state.position,avgCost,state.position,
                    state.peakCloseFen>0?state.peakCloseFen:null,bar.date(),Set.of(),holdDays,null,false);
            var sell=exitRes.triggers().stream().filter(t->!t.pausedForReview()&&t.suggestedSellQty()>0).findFirst();
            if(sell.isPresent())return new Pending(bar.date(),"SELL",sell.get().label()+"："+sell.get().detail());
            return null;
        }
        if(target==0){
            var cond=com.aistock.user.strategy.StrategyConditionEvaluator.evaluate(config.customConditions(),snap,null);
            if(cond.state()==com.aistock.user.strategy.StrategyConditionEvaluator.TriState.TRUE){
                return new Pending(bar.date(),"BUY","自定义策略条件满足");
            }
        }
        return null;
    }

    private static BigDecimal avgAmt(List<BigDecimal> amts,int from,int to){
        BigDecimal sum=BigDecimal.ZERO;int cnt=0;
        for(int i=from;i<to;i++){BigDecimal v=amts.get(i);if(v!=null&&v.signum()>0){sum=sum.add(v);cnt++;}}
        return cnt==0?null:sum.divide(BigDecimal.valueOf(cnt),4,RoundingMode.HALF_UP);
    }

    private static BigDecimal[][] computeMacd(List<Bar> bars,int fast,int slow,int signal){
        int n=bars.size();
        BigDecimal[] dif=new BigDecimal[n],dea=new BigDecimal[n];
        BigDecimal emaFast=null,emaSlow=null,deaVal=null;
        BigDecimal sumFast=BigDecimal.ZERO,sumSlow=BigDecimal.ZERO,sumDif=BigDecimal.ZERO;
        int cFast=0,cSlow=0,cDif=0;
        BigDecimal two=BigDecimal.valueOf(2);
        for(int i=0;i<n;i++){
            BigDecimal close=BigDecimal.valueOf(bars.get(i).closeFen());
            if(emaFast==null){sumFast=sumFast.add(close);cFast++;if(cFast==fast)emaFast=sumFast.divide(BigDecimal.valueOf(fast),12,RoundingMode.HALF_UP);}
            else emaFast=emaFast.add(close.subtract(emaFast).multiply(two).divide(BigDecimal.valueOf(fast+1L),12,RoundingMode.HALF_UP));
            if(emaSlow==null){sumSlow=sumSlow.add(close);cSlow++;if(cSlow==slow)emaSlow=sumSlow.divide(BigDecimal.valueOf(slow),12,RoundingMode.HALF_UP);}
            else emaSlow=emaSlow.add(close.subtract(emaSlow).multiply(two).divide(BigDecimal.valueOf(slow+1L),12,RoundingMode.HALF_UP));
            if(emaFast!=null&&emaSlow!=null){
                dif[i]=emaFast.subtract(emaSlow);
                if(deaVal==null){sumDif=sumDif.add(dif[i]);cDif++;if(cDif==signal)deaVal=sumDif.divide(BigDecimal.valueOf(signal),12,RoundingMode.HALF_UP);}
                else deaVal=deaVal.add(dif[i].subtract(deaVal).multiply(two).divide(BigDecimal.valueOf(signal+1L),12,RoundingMode.HALF_UP));
                dea[i]=deaVal;
            }
        }
        return new BigDecimal[][]{dif,dea};
    }

    private static BigDecimal[] computeRsi(List<Bar> bars,int period){
        int n=bars.size();
        BigDecimal[] rsi=new BigDecimal[n];
        BigDecimal gainSum=BigDecimal.ZERO,lossSum=BigDecimal.ZERO,avgGain=null,avgLoss=null;
        for(int i=1;i<n;i++){
            BigDecimal delta=BigDecimal.valueOf(bars.get(i).closeFen()-bars.get(i-1).closeFen());
            BigDecimal gain=delta.max(BigDecimal.ZERO),loss=delta.negate().max(BigDecimal.ZERO);
            if(i<=period){
                gainSum=gainSum.add(gain);lossSum=lossSum.add(loss);
                if(i==period){
                    avgGain=gainSum.divide(BigDecimal.valueOf(period),12,RoundingMode.HALF_UP);
                    avgLoss=lossSum.divide(BigDecimal.valueOf(period),12,RoundingMode.HALF_UP);
                }
            }else{
                avgGain=avgGain.multiply(BigDecimal.valueOf(period-1L)).add(gain).divide(BigDecimal.valueOf(period),12,RoundingMode.HALF_UP);
                avgLoss=avgLoss.multiply(BigDecimal.valueOf(period-1L)).add(loss).divide(BigDecimal.valueOf(period),12,RoundingMode.HALF_UP);
            }
            if(avgGain!=null){
                BigDecimal total=avgGain.add(avgLoss);
                rsi[i]=total.signum()==0?BigDecimal.valueOf(50):avgGain.multiply(HUNDRED).divide(total,12,RoundingMode.HALF_UP);
            }
        }
        return rsi;
    }

    private static BigDecimal[] computeBoll(List<Bar> bars,int endIndex,int period,int k){
        BigDecimal sum=BigDecimal.ZERO;
        for(int i=endIndex-period+1;i<=endIndex;i++)sum=sum.add(BigDecimal.valueOf(bars.get(i).closeFen()));
        BigDecimal mid=sum.divide(BigDecimal.valueOf(period),12,RoundingMode.HALF_UP);
        BigDecimal varSum=BigDecimal.ZERO;
        for(int i=endIndex-period+1;i<=endIndex;i++){
            BigDecimal diff=BigDecimal.valueOf(bars.get(i).closeFen()).subtract(mid);
            varSum=varSum.add(diff.multiply(diff));
        }
        BigDecimal var=varSum.divide(BigDecimal.valueOf(period),18,RoundingMode.HALF_UP);
        BigDecimal sigma=var.signum()==0?BigDecimal.ZERO:var.sqrt(SQRT_CTX);
        BigDecimal offset=sigma.multiply(BigDecimal.valueOf(k));
        return new BigDecimal[]{mid.add(offset),mid.subtract(offset)};
    }

    private static String computeAnnualizedReturn(long initialFen,long finalFen,int tradingDays){
        if(initialFen<=0||finalFen<=0||tradingDays<=0)return null;
        double ratio=(double)finalFen/initialFen;
        double ann=(Math.pow(ratio,252.0/tradingDays)-1.0)*100.0;
        if(!Double.isFinite(ann))return null;
        return BigDecimal.valueOf(ann).setScale(4,RoundingMode.HALF_UP).toPlainString();
    }

    private static String computeSharpeRatio(List<EquityPoint> curve){
        if(curve.size()<3)return null;
        int m=curve.size()-1;
        double[] rets=new double[m];
        double sum=0;
        for(int i=0;i<m;i++){
            long prev=curve.get(i).equityFen(),cur=curve.get(i+1).equityFen();
            if(prev<=0)return null;
            rets[i]=(double)(cur-prev)/prev;
            sum+=rets[i];
        }
        double mean=sum/m;
        double varSum=0;
        for(double r:rets){double d=r-mean;varSum+=d*d;}
        double std=Math.sqrt(varSum/m);
        if(!Double.isFinite(std)||std==0)return null;
        double sharpe=(mean/std)*Math.sqrt(252.0);
        if(!Double.isFinite(sharpe))return null;
        return BigDecimal.valueOf(sharpe).setScale(4,RoundingMode.HALF_UP).toPlainString();
    }

    private static Outcome execute(Config config,State state,Bar bar,Long prevCloseFen,int positionRatioPpm,String action,String reason){
        try{
            if(config.limitCheckEnabled()&&prevCloseFen!=null&&bar.highFen()!=null&&bar.lowFen()!=null){
                if("BUY".equals(action)&&BoardLotRules.isOneWordLimitUp(bar.openFen(),bar.highFen(),bar.lowFen(),prevCloseFen,config.instrumentId(),false))
                    return new Outcome(null,"一字涨停封板无法买入",null);
                if("SELL".equals(action)&&BoardLotRules.isOneWordLimitDown(bar.openFen(),bar.highFen(),bar.lowFen(),prevCloseFen,config.instrumentId(),false))
                    return new Outcome(null,"一字跌停封板顺延卖出",null);
            }
            if("BUY".equals(action)){
                if(state.position>0)return new Outcome(null,"已有持仓",null);
                long price=slipped(bar.openFen(),config.fees().slippagePpm(),1);
                long budget=positionRatioPpm>=1_000_000?state.cash
                        :BigDecimal.valueOf(state.cash).multiply(BigDecimal.valueOf(positionRatioPpm))
                        .divide(ONE_MILLION,0,RoundingMode.DOWN).longValueExact();
                int minQty=BoardLotRules.minBuyQty(config.instrumentId());
                int step=BoardLotRules.buyStep(config.instrumentId());
                long quantity=budget/price;
                if(quantity<minQty)return new Outcome(null,"可用资金不足 "+minQty+" 股",null);
                quantity=minQty+((quantity-minQty)/step)*step;
                FeeParts fee=null;
                while(quantity>=minQty){
                    long amount=mul(quantity,price);
                    fee=fees(config.fees(),amount,false);
                    if(add(amount,fee.totalFen())<=state.cash)break;
                    quantity-=step;
                }
                if(quantity<minQty)return new Outcome(null,"可用资金不足 "+minQty+" 股",null);
                long amount=mul(quantity,price);
                fee=fees(config.fees(),amount,false);
                long total=add(amount,fee.totalFen());
                state.cash=sub(state.cash,total);
                state.position=add(state.position,quantity);
                state.costBasis=add(state.costBasis,total);
                state.entryPriceFen=price;
                state.peakCloseFen=bar.closeFen();
                state.lastBuyDate=bar.date();
                state.totalFees=add(state.totalFees,fee.totalFen());
                return new Outcome(new Trade(bar.date().toString(),"BUY",quantity,price,amount,fee.commissionFen(),fee.stampFen(),
                        fee.transferFen(),fee.totalFen(),state.cash,state.position,null,reason),null,null);
            }
            if(!"SELL".equals(action))throw calculationError("不支持的交易方向");
            if(state.position<=0)return new Outcome(null,"无可卖持仓",null);
            if(state.lastBuyDate!=null&&!bar.date().isAfter(state.lastBuyDate))return new Outcome(null,"T+1 限制",null);
            long quantity=state.position;
            long price=slipped(bar.openFen(),config.fees().slippagePpm(),-1);
            long amount=mul(quantity,price);
            FeeParts fee=fees(config.fees(),amount,true);
            long net=sub(amount,fee.totalFen());
            long realized=sub(net,state.costBasis);
            state.cash=add(state.cash,net);
            state.position=0;
            state.costBasis=0;
            state.entryPriceFen=0;
            state.peakCloseFen=0;
            state.lastBuyDate=null;
            state.totalFees=add(state.totalFees,fee.totalFen());
            return new Outcome(new Trade(bar.date().toString(),"SELL",quantity,price,amount,fee.commissionFen(),fee.stampFen(),
                    fee.transferFen(),fee.totalFen(),state.cash,state.position,realized,reason),null,realized);
        }catch(ArithmeticException error){
            throw calculationError("成交金额或费用超出计算范围");
        }
    }

    /** 逐笔复算：从初始资金与空仓按成交流水独立重放，核对金额、费用、现金与持仓。 */
    public static Recalculation recalculate(Config config,List<Trade> trades){
        long cash=config.initialCapitalFen(),position=0;
        int checked=0;
        try{
            for(Trade trade:trades){
                if(trade==null||trade.quantity()<=0||trade.priceFen()<=0||trade.amountFen()<=0)return new Recalculation(checked,false);
                boolean sell="SELL".equals(trade.side());
                if(!sell&&!"BUY".equals(trade.side()))return new Recalculation(checked,false);
                long amount=mul(trade.quantity(),trade.priceFen());
                if(amount!=trade.amountFen())return new Recalculation(checked,false);
                FeeParts fee=fees(config.fees(),amount,sell);
                if(fee.commissionFen()!=trade.commissionFen()||fee.stampFen()!=trade.stampFen()
                        ||fee.transferFen()!=trade.transferFen()||fee.totalFen()!=trade.feeFen())
                    return new Recalculation(checked,false);
                if(sell){
                    if(position!=trade.quantity())return new Recalculation(checked,false);
                    cash=add(cash,sub(amount,fee.totalFen()));
                    position=0;
                }else{
                    int minQty=BoardLotRules.minBuyQty(config.instrumentId());
                    int step=BoardLotRules.buyStep(config.instrumentId());
                    if(position!=0||trade.quantity()<minQty||(trade.quantity()-minQty)%step!=0)return new Recalculation(checked,false);
                    cash=sub(cash,add(amount,fee.totalFen()));
                    position=add(position,trade.quantity());
                }
                if(cash!=trade.cashAfterFen()||position!=trade.positionAfter())return new Recalculation(checked,false);
                if(cash<0)return new Recalculation(checked,false);
                checked++;
            }
        }catch(ArithmeticException error){
            return new Recalculation(checked,false);
        }
        return new Recalculation(checked,true);
    }

    private static FeeParts fees(StrategyFees fees,long amountFen,boolean sell){
        long commission=Math.max(roundPpm(amountFen,fees.commissionPpm()),fees.minCommissionFen());
        long stamp=sell?roundPpm(amountFen,fees.stampPpm()):0;
        long transfer=roundPpm(amountFen,fees.transferPpm());
        return new FeeParts(commission,stamp,transfer,add(add(commission,stamp),transfer));
    }

    private static long roundPpm(long amountFen,int ppm){
        if(ppm==0)return 0;
        return BigDecimal.valueOf(amountFen).multiply(BigDecimal.valueOf(ppm))
                .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
    }

    private static long slipped(long openFen,int slippagePpm,int direction){
        long factor=1_000_000L+(long)direction*slippagePpm;
        long value=BigDecimal.valueOf(openFen).multiply(BigDecimal.valueOf(factor))
                .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
        if(value<=0)throw calculationError("滑点调整后成交价无效");
        return value;
    }

    private static long add(long a,long b){return Math.addExact(a,b);}
    private static long sub(long a,long b){return Math.subtractExact(a,b);}
    private static long mul(long a,long b){return Math.multiplyExact(a,b);}

    private static BusinessException dataInsufficient(String message){
        return new BusinessException("BACKTEST_DATA_INSUFFICIENT",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
    private static BusinessException calculationError(String message){
        return new BusinessException("BACKTEST_CALCULATION_ERROR",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
