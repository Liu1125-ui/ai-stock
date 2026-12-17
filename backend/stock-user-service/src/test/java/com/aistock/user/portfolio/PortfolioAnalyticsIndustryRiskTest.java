package com.aistock.user.portfolio;

import com.aistock.common.ApiResponse;
import com.aistock.user.watchlist.IndexDailyClient;
import com.aistock.user.watchlist.IndustryClient;
import com.aistock.user.watchlist.RawDailyClient;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static com.aistock.user.portfolio.PortfolioAnalyticsRecords.*;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 22 行业风险：按最新完整估值持仓市值与行情当前行业分类快照汇总；行情/分类不可用只降级本段。 */
class PortfolioAnalyticsIndustryRiskTest {
    private static final UUID OWNER=UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-09-30T00:00:00Z"),ZoneOffset.UTC);
    private static final String TOKEN="test-token";
    private static final String DATE="2026-09-07";
    private static final String STANDARD="证监会行业分类";
    private static final String SNAPSHOT_DATE="2026-12-14";

    private static ValuationPosition holding(String id,long quantity,long priceFen){
        return new ValuationPosition(id,quantity,priceFen,quantity*priceFen);
    }

    private static Map<String,String> mapping(){
        Map<String,String> out=new HashMap<>();
        out.put("SH600030","J66货币金融服务");
        out.put("SZ000002","K70房地产业");
        return out;
    }

    /** 行情当前行业映射替身：按请求 ids 返回，未在 mapping 中的代码为 null（不推断）。 */
    private static IndustryClient snapshot(String snapshotDate,String standard,Map<String,String> mapping,
                                           AtomicReference<String> requested){
        return (ids,token)->{
            if(requested!=null)requested.set(ids);
            List<IndustryClient.Item> items=new ArrayList<>();
            for(String id:ids.split(","))items.add(new IndustryClient.Item(id,mapping.get(id)));
            return ApiResponse.success(new IndustryClient.Snapshot(snapshotDate,standard,items),"t");
        };
    }

    private static PortfolioAnalyticsService service(List<ValuationPosition> positions,IndustryClient industry){
        return service(positions,industry,TOKEN,true);
    }

    private static PortfolioAnalyticsService service(List<ValuationPosition> positions,IndustryClient industry,String token){
        return service(positions,industry,token,true);
    }

    private static PortfolioAnalyticsService service(List<ValuationPosition> positions,IndustryClient industry,
                                                     String token,boolean withValuation){
        PortfolioLedgerService ledger=mock(PortfolioLedgerService.class);
        PortfolioValuationService valuations=mock(PortfolioValuationService.class);
        LocalDate asOf=LocalDate.parse(DATE);
        RawDailyClient raw=(instrumentId,from,to,t)->ApiResponse.success(
                new RawDailyClient.RawDaily(instrumentId,"AVAILABLE","raw-v1",priceBars(asOf)),"t");
        IndexDailyClient index=(indexId,from,to,t)->ApiResponse.success(
                new IndexDailyClient.IndexDaily(indexId,"UNAVAILABLE","none",List.of()),"t");
        LedgerData data=new LedgerData(LocalDate.parse("2026-09-01"),1L,List.of(),List.of(),
                Instant.parse("2026-09-01T00:00:00Z"),Instant.parse("2026-09-01T00:00:00Z"));
        long marketValue=positions.stream().mapToLong(ValuationPosition::marketValueFen).sum();
        Valuation valuation=new Valuation(DATE,"COMPLETE",500000L,marketValue,500000L+marketValue,
                List.copyOf(positions),List.of(),Instant.parse("2026-09-07T10:00:00Z"));
        when(ledger.active(OWNER)).thenReturn(true);
        when(ledger.data(OWNER)).thenReturn(data);
        when(ledger.derivedAt(any(),any())).thenReturn(new DerivedState(valuation.cashFen(),
                positions.stream().map(p->new LedgerPosition(p.instrumentId(),p.quantity(),"1.000000")).toList()));
        when(valuations.rows(OWNER)).thenReturn(withValuation?List.of(valuation):List.of());
        return new PortfolioAnalyticsService(ledger,valuations,raw,index,industry,CLOCK,token,new BigDecimal("50"));
    }

    /** 截至估值日的 21 个交易日收盘价（10.00 起每日 +0.10），用于保持波动/相关性等其他风险指标可计算。 */
    private static List<RawDailyClient.Bar> priceBars(LocalDate asOf){
        List<RawDailyClient.Bar> bars=new ArrayList<>();
        for(int i=0;i<21;i++){
            String close=String.format(java.util.Locale.ROOT,"%.2f",10.00+0.10*i);
            bars.add(new RawDailyClient.Bar(asOf.minusDays(20-i).toString(),close,close,close,close,1));
        }
        return bars;
    }

    @Test void aggregatesCurrentIndustryByHoldingMarketValueWithUnclassifiedAndCoverage(){
        // 持仓按代码升序：SH600004 70000（未分类）、SH600030 105000（J66）、SZ000002 140000（K70）；总市值 315000。
        List<ValuationPosition> positions=List.of(
                holding("SH600004",100,700L),holding("SH600030",100,1050L),holding("SZ000002",100,1400L));
        AtomicReference<String> requested=new AtomicReference<>();
        Analysis analysis=service(positions,snapshot(SNAPSHOT_DATE,STANDARD,mapping(),requested)).analyze(OWNER);
        Risk risk=analysis.risk();
        IndustryRisk industry=risk.industryRisk();
        assertEquals("AVAILABLE",industry.state());
        assertNull(industry.reason());
        assertEquals(STANDARD,industry.standard());
        assertEquals(SNAPSHOT_DATE,industry.snapshotDate());
        assertEquals("SH600004,SH600030,SZ000002",requested.get());
        assertEquals(2,industry.groups().size());
        assertEquals("K70房地产业",industry.groups().get(0).industry());
        assertEquals(1,industry.groups().get(0).count());
        assertEquals(140000L,industry.groups().get(0).marketValueFen());
        assertEquals(44.4444,industry.groups().get(0).weightPercent(),0.0001);
        assertEquals("J66货币金融服务",industry.groups().get(1).industry());
        assertEquals(105000L,industry.groups().get(1).marketValueFen());
        assertEquals(33.3333,industry.groups().get(1).weightPercent(),0.0001);
        assertEquals(1,industry.unclassifiedCount());
        assertEquals(70000L,industry.unclassifiedValueFen());
        assertEquals(77.7778,industry.coveragePercent(),0.0001);
        // 其余风险指标保持原口径与可用性。
        assertEquals(DATE,risk.asOfDate());
        assertEquals("AVAILABLE",risk.concentration().state());
        assertEquals("SZ000002",risk.concentration().topInstrumentId());
        assertEquals(44.4444,risk.concentration().topWeightPercent(),0.0001);
        assertEquals("AVAILABLE",risk.volatilityState());
        assertEquals("AVAILABLE",risk.correlation().state());
        assertEquals(1.0,risk.correlation().average());
        assertEquals("INSUFFICIENT",analysis.curve().state());
        assertEquals("INSUFFICIENT",analysis.attribution().state());
        assertEquals("UNAVAILABLE",analysis.benchmark().state());
    }

    @Test void singleClassifiedHoldingListsDataWithInsufficientSampleReason(){
        Analysis analysis=service(List.of(holding("SH600030",100,1050L)),
                snapshot(SNAPSHOT_DATE,STANDARD,mapping(),null)).analyze(OWNER);
        IndustryRisk industry=analysis.risk().industryRisk();
        assertEquals("AVAILABLE",industry.state());
        assertTrue(industry.reason().contains("不足 2 只"));
        assertTrue(industry.reason().contains("不作确定行业集中风险结论"));
        assertEquals(1,industry.groups().size());
        assertEquals("J66货币金融服务",industry.groups().get(0).industry());
        assertEquals(100.0,industry.groups().get(0).weightPercent());
        assertEquals(0,industry.unclassifiedCount());
        assertEquals(100.0,industry.coveragePercent());
        assertEquals("NOT_APPLICABLE",analysis.risk().correlation().state());
        assertEquals("AVAILABLE",analysis.risk().volatilityState());
    }

    @Test void twoHoldingsWithOnlyOneClassifiedStillCaveatAndHalfCoverage(){
        // SH600030 105000（J66），SZ000002 105000（未分类）；总市值 210000。
        Analysis analysis=service(List.of(holding("SH600030",100,1050L),holding("SZ000002",100,1050L)),
                snapshot(SNAPSHOT_DATE,STANDARD,Map.of("SH600030","J66货币金融服务"),null)).analyze(OWNER);
        IndustryRisk industry=analysis.risk().industryRisk();
        assertEquals("AVAILABLE",industry.state());
        assertTrue(industry.reason().contains("已分类持仓仅 1 只"));
        assertEquals(1,industry.groups().size());
        assertEquals(50.0,industry.groups().get(0).weightPercent());
        assertEquals(1,industry.unclassifiedCount());
        assertEquals(105000L,industry.unclassifiedValueFen());
        assertEquals(50.0,industry.coveragePercent());
    }

    @Test void snapshotWithoutAnyMatchingHoldingIsUnavailableWithUnclassifiedData(){
        // SH600004/SH600999 均不在当前快照映射内（快照存在，但未匹配），不推断归属。
        Analysis analysis=service(List.of(holding("SH600004",100,700L),holding("SH600999",100,300L)),
                snapshot(SNAPSHOT_DATE,STANDARD,mapping(),null)).analyze(OWNER);
        IndustryRisk industry=analysis.risk().industryRisk();
        assertEquals("UNAVAILABLE",industry.state());
        assertTrue(industry.reason().contains("未匹配到当前行业分类"));
        assertTrue(industry.reason().contains("不推断行业归属"));
        assertEquals(STANDARD,industry.standard());
        assertEquals(SNAPSHOT_DATE,industry.snapshotDate());
        assertTrue(industry.groups().isEmpty());
        assertEquals(2,industry.unclassifiedCount());
        assertEquals(100000L,industry.unclassifiedValueFen());
        assertEquals(0.0,industry.coveragePercent());
        // 集中度与其余分析不受行业分类缺失影响。
        assertEquals("AVAILABLE",analysis.risk().concentration().state());
        assertEquals("AVAILABLE",analysis.risk().volatilityState());
        assertEquals("INSUFFICIENT",analysis.curve().state());
    }

    @Test void unconfiguredSnapshotReturnsUnavailableWithoutInventingMembers(){
        IndustryClient emptySnapshot=(ids,token)->ApiResponse.success(
                new IndustryClient.Snapshot(null,null,List.of()),"t");
        Analysis analysis=service(List.of(holding("SH600030",100,1050L),holding("SZ000002",100,1400L)),
                emptySnapshot).analyze(OWNER);
        IndustryRisk industry=analysis.risk().industryRisk();
        assertEquals("UNAVAILABLE",industry.state());
        assertTrue(industry.reason().contains("未配置当前行业分类快照"));
        assertNull(industry.standard());
        assertNull(industry.snapshotDate());
        assertTrue(industry.groups().isEmpty());
        assertEquals(0,industry.unclassifiedCount());
        assertEquals(0L,industry.unclassifiedValueFen());
        assertNull(industry.coveragePercent());
        assertEquals("AVAILABLE",analysis.risk().concentration().state());
        assertEquals("AVAILABLE",analysis.risk().volatilityState());
    }

    @Test void marketIndustryFailureOnlyDegradesIndustrySegment(){
        List<ValuationPosition> positions=List.of(holding("SH600030",100,1050L),holding("SZ000002",100,1400L));
        Analysis control=service(positions,snapshot(SNAPSHOT_DATE,STANDARD,mapping(),null)).analyze(OWNER);
        IndustryClient failing=(ids,token)->{throw new IllegalStateException("market down");};
        Analysis exceptionAnalysis=service(positions,failing).analyze(OWNER);
        Risk exceptionRisk=exceptionAnalysis.risk();
        assertEquals("UNAVAILABLE",exceptionRisk.industryRisk().state());
        assertTrue(exceptionRisk.industryRisk().reason().contains("行情服务行业分类暂不可用"));
        assertTrue(exceptionRisk.industryRisk().groups().isEmpty());
        assertNull(exceptionRisk.industryRisk().coveragePercent());
        assertEquals("AVAILABLE",exceptionRisk.concentration().state());
        assertEquals("AVAILABLE",exceptionRisk.volatilityState());
        // 除行业段外，其余风险/曲线/归因/基准与行业可用时完全一致。
        assertEquals(control.curve(),exceptionAnalysis.curve());
        assertEquals(control.attribution(),exceptionAnalysis.attribution());
        assertEquals(control.benchmark(),exceptionAnalysis.benchmark());
        assertEquals(control.risk().volatilityState(),exceptionRisk.volatilityState());
        assertEquals(control.risk().volatilityPercent(),exceptionRisk.volatilityPercent());
        assertEquals(control.risk().correlation(),exceptionRisk.correlation());
        assertEquals(control.risk().concentration(),exceptionRisk.concentration());
        assertEquals(control.risk().maxDrawdownPercent(),exceptionRisk.maxDrawdownPercent());

        IndustryClient rejected=(ids,token)->new ApiResponse<>("INTERNAL_ERROR","down",null,"t");
        Analysis rejectedAnalysis=service(positions,rejected).analyze(OWNER);
        assertEquals("UNAVAILABLE",rejectedAnalysis.risk().industryRisk().state());
        assertTrue(rejectedAnalysis.risk().industryRisk().reason().contains("暂不可用"));
        assertEquals("AVAILABLE",rejectedAnalysis.risk().volatilityState());
        assertEquals(control.curve(),rejectedAnalysis.curve());
    }

    @Test void missingInternalTokenSkipsMarketCallAndDegradesIndustryOnly(){
        IndustryClient industry=mock(IndustryClient.class);
        Analysis analysis=service(List.of(holding("SH600030",100,1050L)),industry,"",true).analyze(OWNER);
        IndustryRisk risk=analysis.risk().industryRisk();
        assertEquals("UNAVAILABLE",risk.state());
        assertTrue(risk.reason().contains("令牌未配置"));
        assertTrue(risk.groups().isEmpty());
        // 同一服务令牌也用于行情读取，令牌缺失时行情类指标一并降级，但不产生未捕获异常。
        assertEquals("UNAVAILABLE",analysis.risk().volatilityState());
        assertEquals("AVAILABLE",analysis.risk().concentration().state());
        verifyNoInteractions(industry);
    }

    @Test void noHoldingsOrNoCompleteValuationIsUnavailableWithoutMarketCall(){
        IndustryClient industry=mock(IndustryClient.class);
        Analysis noHoldings=service(List.of(),industry).analyze(OWNER);
        assertEquals("UNAVAILABLE",noHoldings.risk().industryRisk().state());
        assertEquals("当前无持仓，无法计算行业风险",noHoldings.risk().industryRisk().reason());
        assertNull(noHoldings.risk().industryRisk().coveragePercent());
        assertTrue(noHoldings.risk().industryRisk().groups().isEmpty());

        Analysis noValuation=service(List.of(holding("SH600030",100,1050L)),industry,TOKEN,false).analyze(OWNER);
        assertEquals("UNAVAILABLE",noValuation.risk().industryRisk().state());
        assertEquals("尚无完整估值，无法计算行业风险",noValuation.risk().industryRisk().reason());
        assertNull(noValuation.risk().industryRisk().standard());
        assertNull(noValuation.risk().industryRisk().snapshotDate());
        assertNull(noValuation.risk().industryRisk().coveragePercent());
        verifyNoInteractions(industry);
    }

    @Test void chunksHoldingsOverHundredAndRequiresSingleStableSnapshot(){
        List<ValuationPosition> positions=new ArrayList<>();
        Map<String,String> mapping=new HashMap<>();
        for(int i=1;i<=101;i++){
            String id=String.format("SH%06d",i);
            positions.add(holding(id,1,100L));
            mapping.put(id,"J66货币金融服务");
        }
        List<String> calls=new ArrayList<>();
        IndustryClient chunked=(ids,token)->{
            calls.add(ids);
            List<IndustryClient.Item> items=new ArrayList<>();
            for(String id:ids.split(","))items.add(new IndustryClient.Item(id,mapping.get(id)));
            return ApiResponse.success(new IndustryClient.Snapshot(SNAPSHOT_DATE,STANDARD,items),"t");
        };
        Analysis analysis=service(positions,chunked).analyze(OWNER);
        IndustryRisk industry=analysis.risk().industryRisk();
        // 行情接口 ids 1–100：101 只持仓拆成 100 + 1 两批，仍汇总为同一快照。
        assertEquals(2,calls.size());
        assertEquals(100,calls.get(0).split(",").length);
        assertEquals(1,calls.get(1).split(",").length);
        assertEquals("AVAILABLE",industry.state());
        assertNull(industry.reason());
        assertEquals(1,industry.groups().size());
        assertEquals(101,industry.groups().get(0).count());
        assertEquals(10100L,industry.groups().get(0).marketValueFen());
        assertEquals(100.0,industry.groups().get(0).weightPercent());
        assertEquals(0,industry.unclassifiedCount());
        assertEquals(100.0,industry.coveragePercent());
        assertEquals("AVAILABLE",analysis.risk().volatilityState());

        // 分批期间快照日期变化：不混合两套快照，按不可用处理并说明原因。
        AtomicInteger round=new AtomicInteger();
        IndustryClient changing=(ids,token)->{
            List<IndustryClient.Item> items=new ArrayList<>();
            for(String id:ids.split(","))items.add(new IndustryClient.Item(id,mapping.get(id)));
            String date=round.getAndIncrement()==0?"2026-12-14":"2026-12-15";
            return ApiResponse.success(new IndustryClient.Snapshot(date,STANDARD,items),"t");
        };
        Analysis mismatch=service(positions,changing).analyze(OWNER);
        assertEquals("UNAVAILABLE",mismatch.risk().industryRisk().state());
        assertTrue(mismatch.risk().industryRisk().reason().contains("快照在查询期间发生变化"));
        assertTrue(mismatch.risk().industryRisk().groups().isEmpty());
        assertNull(mismatch.risk().industryRisk().snapshotDate());
        assertEquals("AVAILABLE",mismatch.risk().volatilityState());
    }
}
