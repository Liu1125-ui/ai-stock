package com.aistock.user.portfolio;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.IndexDailyClient;
import com.aistock.user.watchlist.IndustryClient;
import com.aistock.user.watchlist.MarketCalendarClient;
import com.aistock.user.watchlist.RawDailyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import static com.aistock.user.portfolio.PortfolioAnalyticsRecords.*;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;
import static org.junit.jupiter.api.Assertions.*;

/** 21 估值/曲线、22 风险、23 归因、24 基准的隔离 MySQL 测试（行情内部客户端使用固定数据替身）。 */
@Tag("mysql")
class PortfolioValuationAnalyticsMysqlTest {
    private final AuthDatabaseFixture f=new AuthDatabaseFixture();
    private final Clock clock=Clock.fixed(Instant.parse("2026-09-30T00:00:00Z"),ZoneOffset.UTC);
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    private final PlatformTransactionManager tx=new DataSourceTransactionManager(f.jdbc().getDataSource());
    private final PortfolioLedgerService ledger=new PortfolioLedgerService(f.jdbc(),tx,json,clock);
    private static final MathContext MC=new MathContext(18,RoundingMode.HALF_UP);
    private static final String TOKEN="test-token";

    // ---------- 测试支撑 ----------

    private Identity user(){
        UUID id=UUID.randomUUID();
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                id.toString(),id+"@example.com",id+"@example.com");
        return new Identity(id,"USER",false,1);
    }
    private void opening(Identity owner,String instrument,long quantity,String cost,int revision){
        f.jdbc().update("insert into position_book(user_id,revision,updated_at) values(?,?,now(3)) on duplicate key update revision=?",owner.userId().toString(),revision,revision);
        f.jdbc().update("insert into `position`(position_id,user_id,instrument_id,quantity,average_cost,revision,created_at,updated_at) values(?,?,?,?,?,1,now(3),now(3))",
                UUID.randomUUID().toString(),owner.userId().toString(),instrument,quantity,new BigDecimal(cost));
    }
    private static TransactionInput tx(String type,String instrument,String date,Long qty,String price,String fee,String amount,String note){
        return new TransactionInput(UUID.randomUUID().toString(),type,instrument,date,qty,price,fee,amount,note);
    }
    private static boolean weekday(LocalDate date){
        return date.getDayOfWeek()!=DayOfWeek.SATURDAY&&date.getDayOfWeek()!=DayOfWeek.SUNDAY;
    }
    private static MarketCalendarClient calendar(Set<LocalDate> closed){
        return (start,end,token)->{
            LocalDate from=LocalDate.parse(start),to=LocalDate.parse(end);
            List<MarketCalendarClient.Day> days=new ArrayList<>();
            for(LocalDate d=from;!d.isAfter(to);d=d.plusDays(1)){
                days.add(new MarketCalendarClient.Day(d.toString(),weekday(d)&&!closed.contains(d)));
            }
            return ApiResponse.success(new MarketCalendarClient.Snapshot("cal-v1",
                    new MarketCalendarClient.Candidate("test",start,end,"2026-09-30T00:00:00Z","hash",days)),"t");
        };
    }
    private static RawDailyClient.Bar bar(LocalDate date,String close,int tradeStatus){
        return new RawDailyClient.Bar(date.toString(),close,close,close,close,tradeStatus);
    }
    private static RawDailyClient raw(BiFunction<String,LocalDate,RawDailyClient.Bar> provider){
        return (instrumentId,from,to,token)->{
            LocalDate start=LocalDate.parse(from),end=LocalDate.parse(to);
            List<RawDailyClient.Bar> bars=new ArrayList<>();
            for(LocalDate d=start;!d.isAfter(end);d=d.plusDays(1)){
                if(!weekday(d))continue;
                RawDailyClient.Bar value=provider.apply(instrumentId,d);
                if(value!=null)bars.add(value);
            }
            return ApiResponse.success(new RawDailyClient.RawDaily(instrumentId,"AVAILABLE","raw-v1",bars),"t");
        };
    }
    private static IndexDailyClient index(Map<String,String> closes,String state){
        return (indexId,from,to,token)->{
            List<IndexDailyClient.Point> points=new ArrayList<>();
            for(var entry:closes.entrySet())points.add(new IndexDailyClient.Point(entry.getKey(),entry.getValue()));
            return ApiResponse.success(new IndexDailyClient.IndexDaily(indexId,state,"test",points),"t");
        };
    }
    private static final Map<String,String> DEFAULT_INDUSTRY=Map.of(
            "SH600030","J66货币金融服务","SZ000002","K70房地产业");
    /** 行情内部行业映射替身：按请求 ids 返回当前快照，未知代码为 null。 */
    private static IndustryClient industry(Map<String,String> mapping,String snapshotDate,String standard){
        return (ids,token)->{
            List<IndustryClient.Item> items=new ArrayList<>();
            for(String id:ids.split(","))items.add(new IndustryClient.Item(id,mapping.get(id)));
            return ApiResponse.success(new IndustryClient.Snapshot(snapshotDate,standard,items),"t");
        };
    }
    private static IndustryClient industry(Map<String,String> mapping){return industry(mapping,"2026-12-14","证监会行业分类");}
    private PortfolioValuationService valuations(RawDailyClient raw,MarketCalendarClient calendar){
        return new PortfolioValuationService(f.jdbc(),tx,json,clock,ledger,raw,calendar,TOKEN);
    }
    private PortfolioAnalyticsService analytics(RawDailyClient raw,IndexDailyClient index){
        return analytics(raw,index,industry(DEFAULT_INDUSTRY));
    }
    private PortfolioAnalyticsService analytics(RawDailyClient raw,IndexDailyClient index,IndustryClient industry){
        return new PortfolioAnalyticsService(ledger,valuations(raw,calendar(Set.of())),raw,index,industry,clock,TOKEN,new BigDecimal("50"));
    }
    private static BusinessException expectError(Runnable action,String code,int status){
        BusinessException error=assertThrows(BusinessException.class,action::run);
        assertEquals(code,error.code());
        assertEquals(status,error.status().value());
        return error;
    }
    private static BigDecimal ratio(long a,long b){return BigDecimal.valueOf(a).divide(BigDecimal.valueOf(b),14,RoundingMode.HALF_UP);}
    private static double round4(double value){return Math.round(value*10000.0)/10000.0;}
    private static double percent4(double ratio){return round4(ratio*100.0);}

    // ---------- 21 估值 ----------

    @Test void savesCompleteAndIncompleteValuationsWithMissingReasonsAndCalendarRules(){
        Identity owner=user(),other=user(),empty=user();
        opening(owner,"SH600030",100,"10.000000",1);
        ledger.open(owner.userId(),"2026-09-01");
        ledger.append(owner.userId(),tx("DEPOSIT",null,"2026-09-01",null,null,null,"5000.00",null));
        ledger.append(owner.userId(),tx("BUY","SZ000002","2026-09-02",100L,"20.00","5.00",null,null));
        ledger.open(empty.userId(),"2026-09-01");

        Set<LocalDate> closed=Set.of(LocalDate.of(2026,9,12));
        MarketCalendarClient cal=calendar(closed);
        LocalDate d7=LocalDate.of(2026,9,7),d8=LocalDate.of(2026,9,8),d9=LocalDate.of(2026,9,9),d10=LocalDate.of(2026,9,10);
        Map<String,Map<LocalDate,RawDailyClient.Bar>> quotes=new HashMap<>();
        quotes.put("SH600030",Map.of(
                d7,bar(d7,"10.50",1),
                d8,bar(d8,"10.00",1),
                d10,bar(d10,"-1.00",1)));
        quotes.put("SZ000002",Map.of(
                d7,bar(d7,"21.00",1),
                d8,bar(d8,"21.50",0),
                d9,bar(d9,"22.00",1)));
        RawDailyClient raw=(instrumentId,from,to,token)->{
            if(instrumentId.equals("SZ000002")&&from.equals("2026-09-10"))throw new IllegalStateException("market down");
            LocalDate start=LocalDate.parse(from),end=LocalDate.parse(to);
            List<RawDailyClient.Bar> bars=new ArrayList<>();
            for(LocalDate d=start;!d.isAfter(end);d=d.plusDays(1)){
                RawDailyClient.Bar value=quotes.getOrDefault(instrumentId,Map.of()).get(d);
                if(value!=null)bars.add(value);
            }
            return ApiResponse.success(new RawDailyClient.RawDaily(instrumentId,"AVAILABLE","raw-v1",bars),"t");
        };
        var service=valuations(raw,cal);

        // 未启用账本：查询空、保存 409。
        assertTrue(service.valuations(other.userId()).points().isEmpty());
        expectError(()->service.save(other.userId(),d7),"PORTFOLIO_LEDGER_NOT_OPEN",409);

        // 完整估值 + 幂等复用（相同内容不刷新 computed_at）。
        ValuationResult first=service.save(owner.userId(),d7);
        assertFalse(first.reused());
        assertEquals("COMPLETE",first.valuation().state());
        assertEquals(299500L,first.valuation().cashFen());
        assertEquals(315000L,first.valuation().marketValueFen());
        assertEquals(614500L,first.valuation().equityFen());
        assertTrue(first.valuation().missing().isEmpty());
        assertEquals(2,first.valuation().positions().size());
        assertNotNull(first.valuation().computedAt());
        ValuationResult replay=service.save(owner.userId(),d7);
        assertTrue(replay.reused());
        assertEquals(first.valuation().computedAt(),replay.valuation().computedAt());
        assertEquals(first.valuation(),replay.valuation());

        // 停牌 → INCOMPLETE：已知价保留，缺价行 null，整体金额 NULL（不填零/不沿用前值）。
        ValuationResult suspended=service.save(owner.userId(),d8);
        assertFalse(suspended.reused());
        assertEquals("INCOMPLETE",suspended.valuation().state());
        assertNull(suspended.valuation().marketValueFen());
        assertNull(suspended.valuation().equityFen());
        assertEquals(299500L,suspended.valuation().cashFen());
        assertEquals(List.of(new MissingQuote("SZ000002","SUSPENDED")),suspended.valuation().missing());
        assertEquals(new ValuationPosition("SH600030",100,1000L,100000L),suspended.valuation().positions().get(0));
        assertEquals(new ValuationPosition("SZ000002",100,null,null),suspended.valuation().positions().get(1));

        // 无日线 → NO_DATA。
        ValuationResult noData=service.save(owner.userId(),d9);
        assertEquals("INCOMPLETE",noData.valuation().state());
        assertEquals(List.of(new MissingQuote("SH600030","NO_DATA")),noData.valuation().missing());
        assertNull(noData.valuation().equityFen());
        assertEquals(new ValuationPosition("SZ000002",100,2200L,220000L),noData.valuation().positions().get(1));

        // 非法收盘价 → INVALID；行情异常 → UNAVAILABLE。
        ValuationResult invalid=service.save(owner.userId(),d10);
        assertEquals("INCOMPLETE",invalid.valuation().state());
        assertEquals(List.of(new MissingQuote("SH600030","INVALID"),new MissingQuote("SZ000002","UNAVAILABLE")),invalid.valuation().missing());

        // 无持仓：市值 0 且 COMPLETE。
        ValuationResult zero=service.save(empty.userId(),d7);
        assertEquals("COMPLETE",zero.valuation().state());
        assertEquals(0L,zero.valuation().marketValueFen());
        assertEquals(0L,zero.valuation().equityFen());
        assertTrue(zero.valuation().positions().isEmpty());
        assertTrue(zero.valuation().missing().isEmpty());

        // 落库列表按日期升序，未启用账号空。
        var listed=service.valuations(owner.userId()).points();
        assertEquals(List.of("2026-09-07","2026-09-08","2026-09-09","2026-09-10"),listed.stream().map(Valuation::valuationDate).toList());
        assertTrue(service.valuations(other.userId()).points().isEmpty());

        // 日期规则：非开市日、早于启用日、晚于 cutoff 均 422。
        LocalDate closedDay=closed.iterator().next();
        expectError(()->service.save(owner.userId(),closedDay),"PORTFOLIO_VALUATION_DATE_INVALID",422);
        expectError(()->service.save(owner.userId(),LocalDate.of(2026,8,31)),"PORTFOLIO_VALUATION_DATE_INVALID",422);
        expectError(()->service.save(owner.userId(),LocalDate.of(2026,9,30)),"PORTFOLIO_VALUATION_DATE_INVALID",422);

        // 日历不可用 → 503，不写假估值。
        PortfolioValuationService noCalendar=valuations(raw,(start,end,token)->{throw new IllegalStateException("down");});
        expectError(()->noCalendar.save(owner.userId(),null),"MARKET_CALENDAR_UNAVAILABLE",503);
        expectError(()->noCalendar.save(owner.userId(),d7),"MARKET_CALENDAR_UNAVAILABLE",503);
        assertEquals(4,service.valuations(owner.userId()).points().size());
    }

    // ---------- 21/22/23/24 综合分析 ----------

    @Test void computesCurveAttributionRiskAndBenchmarkThenMarksStaleAfterLedgerChange(){
        Identity owner=user();
        opening(owner,"SH600030",100,"10.000000",1);
        ledger.open(owner.userId(),"2026-09-01");
        ledger.append(owner.userId(),tx("DEPOSIT",null,"2026-09-01",null,null,null,"5000.00",null));
        ledger.append(owner.userId(),tx("BUY","SZ000002","2026-09-01",100L,"20.00","5.00",null,null));
        ledger.append(owner.userId(),tx("SELL","SH600030","2026-09-02",40L,"10.50","2.00",null,null));
        ledger.append(owner.userId(),tx("DIVIDEND","SH600030","2026-09-02",null,null,null,"50.00",null));
        ledger.append(owner.userId(),tx("BUY","SH600030","2026-09-03",10L,"10.20","3.00",null,null));
        ledger.append(owner.userId(),tx("FEE","SH600030","2026-09-03",null,null,null,"5.00",null));
        ledger.append(owner.userId(),tx("DEPOSIT",null,"2026-09-03",null,null,null,"1000.00",null));
        ledger.append(owner.userId(),tx("CORRECTION","SZ000002","2026-09-04",10L,null,null,"-1.00","补记数量"));
        ledger.append(owner.userId(),tx("WITHDRAW",null,"2026-09-04",null,null,null,"500.00",null));

        LocalDate d1=LocalDate.of(2026,9,1),d2=LocalDate.of(2026,9,2),d3=LocalDate.of(2026,9,3),d4=LocalDate.of(2026,9,4);
        Map<LocalDate,Map<String,String>> fixed=Map.of(
                d1,Map.of("SH600030","10.00","SZ000002","20.00"),
                d2,Map.of("SH600030","10.50","SZ000002","21.00"),
                d3,Map.of("SH600030","10.20","SZ000002","20.50"),
                d4,Map.of("SH600030","11.00","SZ000002","22.00"));
        RawDailyClient raw=(instrumentId,from,to,token)->{
            LocalDate start=LocalDate.parse(from),end=LocalDate.parse(to);
            List<RawDailyClient.Bar> bars=new ArrayList<>();
            for(LocalDate d=start;!d.isAfter(end);d=d.plusDays(1)){
                if(!weekday(d))continue;
                String close;
                if(fixed.containsKey(d)&&fixed.get(d).containsKey(instrumentId))close=fixed.get(d).get(instrumentId);
                else{
                    long index=java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(2026,8,1),d);
                    if(instrumentId.equals("SH600030"))close=String.format(java.util.Locale.ROOT,"%.2f",10.00+0.01*(index%9));
                    else if(instrumentId.equals("SZ000002"))close=String.format(java.util.Locale.ROOT,"%.2f",20.00+0.05*(index%7));
                    else throw new IllegalStateException("unknown instrument");
                }
                bars.add(bar(d,close,1));
            }
            return ApiResponse.success(new RawDailyClient.RawDaily(instrumentId,"AVAILABLE","raw-v1",bars),"t");
        };
        Map<String,String> indexCloses=new java.util.LinkedHashMap<>();
        indexCloses.put("2026-09-01","4000");
        indexCloses.put("2026-09-02","4040");
        indexCloses.put("2026-09-03","3960");
        var service=valuations(raw,calendar(Set.of()));
        PortfolioAnalyticsService analytics=new PortfolioAnalyticsService(ledger,service,raw,index(indexCloses,"AVAILABLE"),
                industry(DEFAULT_INDUSTRY),clock,TOKEN,new BigDecimal("50"));

        // 四日完整估值。
        assertEquals(599500L,service.save(owner.userId(),d1).valuation().equityFen());
        assertEquals(619300L,service.save(owner.userId(),d2).valuation().equityFen());
        assertEquals(711700L,service.save(owner.userId(),d3).valuation().equityFen());
        assertEquals(704200L,service.save(owner.userId(),d4).valuation().equityFen());

        Analysis analysis=analytics.analyze(owner.userId());
        assertTrue(analysis.active());

        // 曲线：TWR、净值指数、最大回撤、区间净流入。
        Curve curve=analysis.curve();
        assertEquals("AVAILABLE",curve.state());
        assertEquals("2026-09-01",curve.startDate());
        assertEquals("2026-09-04",curve.endDate());
        assertEquals(List.of("2026-09-01","2026-09-02","2026-09-03","2026-09-04"),curve.points().stream().map(CurvePoint::date).toList());
        assertEquals(100.0,curve.points().get(0).twrIndex());
        assertEquals(50000L,curve.netExternalFlowFen());
        assertTrue(curve.staleDates().isEmpty());
        assertTrue(curve.incompleteDates().isEmpty());
        BigDecimal factor=BigDecimal.ONE.multiply(ratio(619300,599500),MC).multiply(ratio(611700,619300),MC).multiply(ratio(754200,711700),MC);
        assertEquals(percent4(factor.subtract(BigDecimal.ONE).doubleValue()),curve.twrPercent());
        assertEquals(1.2272,curve.maxDrawdownPercent(),0.001);

        // 归因：逐项对账（区间 (09-01, 09-04]）。
        Attribution attribution=analysis.attribution();
        assertEquals("AVAILABLE",attribution.state());
        assertEquals("2026-09-01",attribution.fromDate());
        assertEquals("2026-09-04",attribution.toDate());
        assertEquals(599500L,attribution.equityStartFen());
        assertEquals(704200L,attribution.equityEndFen());
        assertEquals(30000L,attribution.priceImpactFen());
        assertEquals(-1200L,attribution.tradeImpactFen());
        assertEquals(5000L,attribution.dividendImpactFen());
        assertEquals(-1000L,attribution.feeImpactFen());
        assertEquals(21900L,attribution.correctionImpactFen());
        assertEquals(50000L,attribution.externalFlowFen());
        assertEquals(104700L,attribution.actualChangeFen());
        assertEquals(54700L,attribution.netGainFen());
        assertEquals(0L,attribution.differenceFen());
        assertTrue(attribution.reconciled());

        // 风险：波动、相关性、集中度、回撤、行业集中度（当前分类快照，不重算历史成分）。
        Risk risk=analysis.risk();
        assertEquals("2026-09-04",risk.asOfDate());
        assertEquals("AVAILABLE",risk.volatilityState());
        assertNotNull(risk.volatilityPercent());
        assertTrue(risk.volatilityPercent()>0);
        assertEquals(21,risk.windowDays());
        assertEquals("AVAILABLE",risk.correlation().state());
        assertEquals(1,risk.correlation().pairs().size());
        assertEquals("SH600030",risk.correlation().pairs().get(0).a());
        assertEquals("SZ000002",risk.correlation().pairs().get(0).b());
        assertNotNull(risk.correlation().pairs().get(0).value());
        assertNotNull(risk.correlation().average());
        assertEquals("AVAILABLE",risk.concentration().state());
        assertEquals("SZ000002",risk.concentration().topInstrumentId());
        assertEquals(75.8621,risk.concentration().topWeightPercent(),0.0001);
        assertEquals(50.0,risk.concentration().thresholdPercent());
        assertTrue(risk.concentration().concentrationTriggered());
        IndustryRisk industry=risk.industryRisk();
        assertEquals("AVAILABLE",industry.state());
        assertNull(industry.reason());
        assertEquals("证监会行业分类",industry.standard());
        assertEquals("2026-12-14",industry.snapshotDate());
        assertEquals(2,industry.groups().size());
        // 2026-09-04 持仓：SH600030 70×11.00=77000；SZ000002 110×22.00=242000；总市值 319000。
        assertEquals("K70房地产业",industry.groups().get(0).industry());
        assertEquals(1,industry.groups().get(0).count());
        assertEquals(242000L,industry.groups().get(0).marketValueFen());
        assertEquals(75.8621,industry.groups().get(0).weightPercent(),0.0001);
        assertEquals("J66货币金融服务",industry.groups().get(1).industry());
        assertEquals(77000L,industry.groups().get(1).marketValueFen());
        assertEquals(24.1379,industry.groups().get(1).weightPercent(),0.0001);
        assertEquals(0,industry.unclassifiedCount());
        assertEquals(0L,industry.unclassifiedValueFen());
        assertEquals(100.0,industry.coveragePercent(),0.0001);
        assertNotNull(risk.maxDrawdownPercent());
        assertEquals(1.2272,risk.maxDrawdownPercent(),0.001);
        assertTrue(risk.notes().stream().anyMatch(note->note.contains("样本")));

        // 基准：仅取共同日期（09-04 指数缺失），价格指数不含分红。
        Benchmark benchmark=analysis.benchmark();
        assertEquals("AVAILABLE",benchmark.state());
        assertEquals("CSI_300",benchmark.indexId());
        assertEquals("沪深300",benchmark.indexName());
        assertTrue(benchmark.indexType().contains("不含分红"));
        assertEquals(3,benchmark.commonDates());
        assertEquals(List.of("2026-09-01","2026-09-02","2026-09-03"),benchmark.points().stream().map(BenchmarkPoint::date).toList());
        assertEquals(100.0,benchmark.points().get(0).portfolioIndex());
        assertEquals("4000",benchmark.points().get(0).indexClose());
        BigDecimal bf=BigDecimal.ONE.multiply(ratio(619300,599500),MC).multiply(ratio(611700,619300),MC);
        double expectedPortfolio=percent4(bf.subtract(BigDecimal.ONE).doubleValue());
        double expectedBenchmark=percent4(new BigDecimal("3960").divide(new BigDecimal("4000"),14,RoundingMode.HALF_UP).subtract(BigDecimal.ONE).doubleValue());
        assertEquals(expectedPortfolio,benchmark.portfolioReturnPercent());
        assertEquals(expectedBenchmark,benchmark.benchmarkReturnPercent());
        assertEquals(round4(expectedPortfolio-expectedBenchmark),benchmark.excessPercent());

        // 追加一笔早于最新估值的流水 → 09-03/09-04 估值过期，归因 STALE，风险退到最近有效完整估值。
        ledger.append(owner.userId(),tx("FEE","SH600030","2026-09-03",null,null,null,"1.00","补记费用"));
        Analysis stale=analytics.analyze(owner.userId());
        assertEquals(List.of("2026-09-03","2026-09-04"),stale.curve().staleDates());
        assertEquals("STALE",stale.attribution().state());
        assertNull(stale.attribution().priceImpactFen());
        assertEquals("2026-09-02",stale.risk().asOfDate());

        // 重新计算这两个日期：内容变化覆盖更新（reused=false），Stale 清除且重新对账。
        // 新增 FEE 1.00 元（100 分）：09-03 权益 711600、09-04 权益 704100。
        ValuationResult refreshed3=service.save(owner.userId(),d3);
        assertFalse(refreshed3.reused());
        ValuationResult refreshed4=service.save(owner.userId(),d4);
        assertFalse(refreshed4.reused());
        assertEquals(711600L,refreshed3.valuation().equityFen());
        assertEquals(704100L,refreshed4.valuation().equityFen());
        Analysis refreshed=analytics.analyze(owner.userId());
        assertTrue(refreshed.curve().staleDates().isEmpty());
        assertEquals("AVAILABLE",refreshed.attribution().state());
        assertTrue(refreshed.attribution().reconciled());
        assertEquals(0L,refreshed.attribution().differenceFen());
        assertEquals(-1100L,refreshed.attribution().feeImpactFen());
        assertEquals(50000L,refreshed.attribution().externalFlowFen());
        assertEquals(104600L,refreshed.attribution().actualChangeFen());

        // 基准不可用：组合曲线/风险/归因仍正常，基准数值为 null 且 points 空。
        PortfolioAnalyticsService noIndex=new PortfolioAnalyticsService(ledger,service,raw,index(indexCloses,"UNAVAILABLE"),
                industry(DEFAULT_INDUSTRY),clock,TOKEN,new BigDecimal("50"));
        Analysis missingIndex=noIndex.analyze(owner.userId());
        assertEquals("UNAVAILABLE",missingIndex.benchmark().state());
        assertNull(missingIndex.benchmark().portfolioReturnPercent());
        assertNull(missingIndex.benchmark().benchmarkReturnPercent());
        assertNull(missingIndex.benchmark().excessPercent());
        assertTrue(missingIndex.benchmark().points().isEmpty());
        assertEquals("AVAILABLE",missingIndex.curve().state());
        assertEquals("AVAILABLE",missingIndex.risk().volatilityState());
        assertEquals("AVAILABLE",missingIndex.attribution().state());

        // 未启用账号：全部分析段为 null。
        Identity other=user();
        Analysis inactive=analytics.analyze(other.userId());
        assertFalse(inactive.active());
        assertNull(inactive.curve());
        assertNull(inactive.risk());
        assertNull(inactive.attribution());
        assertNull(inactive.benchmark());
    }

    @Test void flowOnlyAccountHasZeroTwrAndUnavailableBenchmarkKeepsCurve(){
        Identity owner=user();
        ledger.open(owner.userId(),"2026-09-01");
        ledger.append(owner.userId(),tx("DEPOSIT",null,"2026-09-01",null,null,null,"1000.00",null));
        ledger.append(owner.userId(),tx("DEPOSIT",null,"2026-09-02",null,null,null,"500.00",null));
        RawDailyClient raw=raw((instrumentId,date)->null);
        var service=valuations(raw,calendar(Set.of()));
        assertEquals(100000L,service.save(owner.userId(),LocalDate.of(2026,9,1)).valuation().equityFen());
        assertEquals(150000L,service.save(owner.userId(),LocalDate.of(2026,9,2)).valuation().equityFen());
        PortfolioAnalyticsService analytics=new PortfolioAnalyticsService(ledger,service,raw,
                index(Map.of("2026-09-01","4000","2026-09-02","4000"),"AVAILABLE"),industry(DEFAULT_INDUSTRY),
                clock,TOKEN,new BigDecimal("50"));
        Analysis analysis=analytics.analyze(owner.userId());
        Curve curve=analysis.curve();
        assertEquals("AVAILABLE",curve.state());
        // 仅入金、价格不变（无持仓）→ TWR 必须为 0，净值指数保持 100。
        assertEquals(0.0,curve.twrPercent());
        assertEquals(0.0,curve.maxDrawdownPercent());
        assertEquals(100.0,curve.points().get(1).twrIndex());
        assertEquals(0.0,curve.points().get(1).returnPercent());
        assertEquals(50000L,curve.netExternalFlowFen());
        Attribution attribution=analysis.attribution();
        assertEquals("AVAILABLE",attribution.state());
        assertEquals(50000L,attribution.externalFlowFen());
        assertEquals(50000L,attribution.actualChangeFen());
        assertEquals(0L,attribution.netGainFen());
        assertTrue(attribution.reconciled());
        Risk risk=analysis.risk();
        assertEquals("UNAVAILABLE",risk.volatilityState());
        assertNull(risk.volatilityPercent());
        assertEquals("NOT_APPLICABLE",risk.correlation().state());
        assertEquals("UNAVAILABLE",risk.concentration().state());
        assertEquals("UNAVAILABLE",risk.industryRisk().state());
        assertEquals("当前无持仓，无法计算行业风险",risk.industryRisk().reason());
        assertTrue(risk.industryRisk().groups().isEmpty());
        assertNull(risk.industryRisk().coveragePercent());
        // 同点位基准：组合与基准收益均为 0，对比可用。
        assertEquals("AVAILABLE",analysis.benchmark().state());
        assertEquals(0.0,analysis.benchmark().portfolioReturnPercent());
        assertEquals(0.0,analysis.benchmark().benchmarkReturnPercent());
        assertEquals(0.0,analysis.benchmark().excessPercent());
    }

    @Test void singleHoldingAndShortHistoryReportNotApplicableOrInsufficientWithoutNumbers(){
        Identity owner=user();
        opening(owner,"SH600030",100,"10.000000",1);
        ledger.open(owner.userId(),"2026-09-01");
        ledger.append(owner.userId(),tx("DEPOSIT",null,"2026-09-01",null,null,null,"5000.00",null));
        LocalDate d1=LocalDate.of(2026,9,1),d2=LocalDate.of(2026,9,2);
        Map<LocalDate,String> closes=Map.of(d1,"10.00",d2,"10.50");
        RawDailyClient raw=(instrumentId,from,to,token)->{
            LocalDate start=LocalDate.parse(from),end=LocalDate.parse(to);
            List<RawDailyClient.Bar> bars=new ArrayList<>();
            for(LocalDate d=start;!d.isAfter(end);d=d.plusDays(1)){
                if(closes.containsKey(d))bars.add(bar(d,closes.get(d),1));
            }
            return ApiResponse.success(new RawDailyClient.RawDaily(instrumentId,"AVAILABLE","raw-v1",bars),"t");
        };
        var service=valuations(raw,calendar(Set.of()));
        assertEquals(600000L,service.save(owner.userId(),d1).valuation().equityFen());
        assertEquals(605000L,service.save(owner.userId(),d2).valuation().equityFen());
        PortfolioAnalyticsService analytics=new PortfolioAnalyticsService(ledger,service,raw,
                index(Map.of("2026-09-01","4000","2026-09-02","4000"),"AVAILABLE"),industry(DEFAULT_INDUSTRY),
                clock,TOKEN,new BigDecimal("50"));
        Analysis analysis=analytics.analyze(owner.userId());
        assertEquals("AVAILABLE",analysis.curve().state());
        assertEquals(100.8333,analysis.curve().points().get(1).twrIndex(),0.001);
        Risk risk=analysis.risk();
        // 仅 2 个共同交易日，不足 21 个：不输出波动数字；单只持仓相关性 NOT_APPLICABLE。
        assertEquals("INSUFFICIENT",risk.volatilityState());
        assertNull(risk.volatilityPercent());
        assertEquals("NOT_APPLICABLE",risk.correlation().state());
        assertNull(risk.correlation().average());
        assertTrue(risk.correlation().pairs().isEmpty());
        assertTrue(risk.missing().stream().anyMatch(item->item.contains("21")));
        // 单只持仓集中度 100% > 50%。
        assertEquals("AVAILABLE",risk.concentration().state());
        assertEquals("SH600030",risk.concentration().topInstrumentId());
        assertEquals(100.0,risk.concentration().topWeightPercent());
        assertTrue(risk.concentration().concentrationTriggered());
        // 仅一只已分类持仓：列出行业分布数据，但说明样本不足、不作确定行业集中风险结论。
        assertEquals("AVAILABLE",risk.industryRisk().state());
        assertTrue(risk.industryRisk().reason().contains("不足 2 只"));
        assertEquals(1,risk.industryRisk().groups().size());
        assertEquals("J66货币金融服务",risk.industryRisk().groups().get(0).industry());
        assertEquals(100.0,risk.industryRisk().groups().get(0).weightPercent());
        assertEquals(100.0,risk.industryRisk().coveragePercent());
        // 基准共同日期仅 2 个仍可对照（收益一致为 0）。
        assertEquals("AVAILABLE",analysis.benchmark().state());
        assertEquals(2,analysis.benchmark().commonDates());
    }

    // ---------- 定时补齐 ----------

    @Test void valuationJobBackfillsIdempotentlyAndIsolatesFailures(){
        LocalDate cutoff=LocalDate.of(2026,9,29);
        LocalDate latest=cutoff;
        while(!weekday(latest))latest=latest.minusDays(1);
        final LocalDate expected=latest;
        Identity good=user(),empty=user(),bad=user(),inactive=user();
        opening(good,"SH600030",100,"10.000000",1);
        ledger.open(good.userId(),"2026-09-01");
        ledger.append(good.userId(),tx("DEPOSIT",null,"2026-09-01",null,null,null,"5000.00",null));
        ledger.open(empty.userId(),"2026-09-01");
        opening(bad,"SH999999",10,"5.000000",1);
        ledger.open(bad.userId(),"2026-09-01");
        ledger.append(bad.userId(),tx("DEPOSIT",null,"2026-09-01",null,null,null,"1000.00",null));

        RawDailyClient raw=(instrumentId,from,to,token)->{
            if(instrumentId.equals("SH999999"))throw new IllegalStateException("quote down");
            return ApiResponse.success(new RawDailyClient.RawDaily(instrumentId,"AVAILABLE","raw-v1",
                    List.of(bar(expected,"10.50",1))),"t");
        };
        var service=valuations(raw,calendar(Set.of()));
        var job=new PortfolioValuationJob(service,f.jdbc(),true);
        job.poll();

        var goodRows=service.rows(good.userId());
        assertEquals(1,goodRows.size());
        assertEquals(expected.toString(),goodRows.get(0).valuationDate());
        assertEquals("COMPLETE",goodRows.get(0).state());
        assertEquals(500000L+105000L,goodRows.get(0).equityFen());
        var emptyRows=service.rows(empty.userId());
        assertEquals(1,emptyRows.size());
        assertEquals("COMPLETE",emptyRows.get(0).state());
        assertEquals(0L,emptyRows.get(0).equityFen());
        // 行情异常不使定时任务中止：异常账号保存为不完整估值（原因 UNAVAILABLE），其他账号仍正常完整估值。
        var badRows=service.rows(bad.userId());
        assertEquals(1,badRows.size());
        assertEquals("INCOMPLETE",badRows.get(0).state());
        assertNull(badRows.get(0).equityFen());
        assertEquals(List.of(new MissingQuote("SH999999","UNAVAILABLE")),badRows.get(0).missing());
        assertTrue(service.rows(inactive.userId()).isEmpty());

        // 再次轮询幂等：不新增行、不刷新 computed_at。
        var firstComputed=goodRows.get(0).computedAt();
        job.poll();
        assertEquals(1,service.rows(good.userId()).size());
        assertEquals(1,service.rows(empty.userId()).size());
        assertEquals(firstComputed,service.rows(good.userId()).get(0).computedAt());

        // 关闭开关时不执行。
        f.jdbc().update("delete from portfolio_valuation where user_id=?",good.userId().toString());
        new PortfolioValuationJob(service,f.jdbc(),false).poll();
        assertTrue(service.rows(good.userId()).isEmpty());
    }
}
