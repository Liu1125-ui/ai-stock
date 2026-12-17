package com.aistock.market.adminquery;

import static com.aistock.market.adminquery.AdminMarketRecords.*;
import static com.aistock.market.adminquery.MarketDataQuality.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 38 数据质量纯函数：覆盖/原因分类、覆盖率、样本、500 条明细截断与对账不变量。 */
class MarketDataQualityTest {
    private static final LocalDate DAY=LocalDate.parse("2026-10-20");
    private static BigDecimal d(String value) {return new BigDecimal(value);}
    private static Row row(String id,String version,BigDecimal o,BigDecimal h,BigDecimal l,BigDecimal c,Integer status) {return new Row(id,version,o,h,l,c,status);}
    private static Row covered(String id) {return row(id,"v-"+id,d("10"),d("12"),d("9"),d("11"),1);}
    private static Row noVersion(String id) {return row(id,null,null,null,null,null,null);}
    private static Row noBar(String id) {return row(id,"v-"+id,null,null,null,null,null);}
    private static Row suspended(String id) {return row(id,"v-"+id,d("10"),d("12"),d("9"),d("11"),0);}
    private static Row invalid(String id,BigDecimal o,BigDecimal h,BigDecimal l,BigDecimal c,Integer status) {return row(id,"v-"+id,o,h,l,c,status);}
    private static String id(int n) {return String.format("SH6%05d",n);}
    private static Outcome calculate(List<Row> rows) {return MarketDataQuality.calculate("SH",DAY,rows);}
    @Test void breaksDownCoverageBySecurityTypeWhileReconcilingTheTotal() {
        var rows=List.of(
                new Row("SH600030","v1",d("10"),d("12"),d("9"),d("11"),1,"STOCK"),
                new Row("SH600036","v2",d("10"),d("12"),d("9"),d("11"),0,"STOCK"),
                new Row("SH600276",null,null,null,null,null,null,"STOCK"),
                new Row("SH510300",null,null,null,null,null,null,"ETF"),
                new Row("SHI000300","v3",d("10"),d("12"),d("9"),d("11"),1,"INDEX"));
        var outcome=calculate(rows);
        assertEquals(5,outcome.expectedCount());
        assertEquals(2,outcome.coveredCount());
        assertEquals(3,outcome.missingCount());
        assertEquals(List.of("STOCK","ETF","INDEX"),outcome.bySecurityType().stream().map(TypeCoverage::securityType).toList());
        var stock=outcome.bySecurityType().get(0);
        assertEquals(3,stock.expectedCount());assertEquals(1,stock.coveredCount());
        assertEquals(2,stock.missingCount());assertEquals(new BigDecimal("33.33"),stock.coveragePercent());
        var etf=outcome.bySecurityType().get(1);
        assertEquals(1,etf.expectedCount());assertEquals(0,etf.coveredCount());
        assertEquals(new BigDecimal("0.00"),etf.coveragePercent());
        var index=outcome.bySecurityType().get(2);
        assertEquals(1,index.expectedCount());assertEquals(1,index.coveredCount());
        assertEquals(new BigDecimal("100.00"),index.coveragePercent());
        assertEquals(outcome.expectedCount(),outcome.bySecurityType().stream().mapToInt(TypeCoverage::expectedCount).sum());
        assertEquals(outcome.coveredCount(),outcome.bySecurityType().stream().mapToInt(TypeCoverage::coveredCount).sum());
        assertEquals(outcome.missingCount(),outcome.bySecurityType().stream().mapToInt(TypeCoverage::missingCount).sum());
    }
    @Test void classifiesAllReasonsAndReconcilesCountsWithIndependentDetail() {
        var rows=new ArrayList<Row>();
        rows.add(covered("SH600030"));rows.add(covered("SH600276"));
        rows.add(suspended("SH600036"));
        rows.add(invalid("SH600039",d("-1"),d("12"),d("9"),d("11"),0)); // 停牌优先于无效 OHLC
        rows.add(noVersion("SH600000"));rows.add(noVersion("SH600001"));
        rows.add(row("SH600018",null,d("10"),d("12"),d("9"),d("11"),1)); // 无可用版本优先于 bar
        rows.add(noBar("SH601318"));
        rows.add(invalid("SH600010",d("10"),d("9"),d("8"),d("9"),1)); // high<open
        rows.add(invalid("SH600011",d("10"),d("11"),d("9"),d("12"),1)); // high<close
        rows.add(invalid("SH600012",d("-1"),d("12"),d("9"),d("11"),1)); // 非正价格
        rows.add(invalid("SH600013",d("10"),d("12"),d("11"),d("11"),1)); // low>open
        rows.add(invalid("SH600014",d("10"),d("12"),d("9"),d("11"),2)); // 异常交易状态
        rows.add(invalid("SH600015",d("10"),d("8"),d("9"),d("8.5"),1)); // high<open
        rows.add(invalid("SH600016",null,null,null,null,1)); // 有 bar 状态但价格缺失
        rows.add(covered("SH600017"));
        // 独立明细：不由被测函数推导，直接按口径写死期望。
        var independent=new TreeMap<String,String>();
        for(var stock:List.of("SH600000","SH600001","SH600018"))independent.put(stock,NO_AVAILABLE_VERSION);
        independent.put("SH601318",NO_BAR);
        independent.put("SH600036",SUSPENDED);independent.put("SH600039",SUSPENDED);
        for(var stock:List.of("SH600010","SH600011","SH600012","SH600013","SH600014","SH600015","SH600016"))independent.put(stock,INVALID_BAR);
        Collections.shuffle(rows,new Random(38));
        var outcome=calculate(rows);
        assertEquals(16,outcome.expectedCount());
        assertEquals(3,outcome.coveredCount());
        assertEquals(13,outcome.missingCount());
        assertEquals(new BigDecimal("18.75"),outcome.coveragePercent());
        assertEquals(outcome.expectedCount(),outcome.coveredCount()+outcome.missingCount());
        assertEquals(outcome.missingCount(),outcome.reasons().stream().mapToInt(QualityReason::count).sum());
        assertEquals(List.of(NO_AVAILABLE_VERSION,NO_BAR,SUSPENDED,INVALID_BAR),outcome.reasons().stream().map(QualityReason::code).toList());
        assertEquals(List.of(3,1,2,7),outcome.reasons().stream().map(QualityReason::count).toList());
        assertEquals(List.of("SH600000","SH600001","SH600018"),outcome.reasons().get(0).samples());
        assertEquals(List.of("SH601318"),outcome.reasons().get(1).samples());
        assertEquals(List.of("SH600036","SH600039"),outcome.reasons().get(2).samples());
        assertEquals(List.of("SH600010","SH600011","SH600012","SH600013","SH600014","SH600015","SH600016"),outcome.reasons().get(3).samples());
        // 与独立明细逐条对账：集合、顺序、原因一致。
        assertEquals(new ArrayList<>(independent.keySet()),outcome.missing().stream().map(QualityMissing::instrumentId).toList());
        for(var item:outcome.missing())assertEquals(independent.get(item.instrumentId()),item.reason(),item.instrumentId());
        assertEquals(independent.size(),outcome.missing().size());
        assertFalse(outcome.detailTruncated());
        // 每条原因样本都能在明细中找到且原因一致。
        for(var reason:outcome.reasons())for(var sample:reason.samples())assertEquals(reason.code(),independent.get(sample),sample);
    }
    @Test void capsReasonSamplesAtTenAndKeepsThemInsideTheDetail() {
        var rows=new ArrayList<Row>();
        rows.add(covered("SH600900"));rows.add(covered("SH600901"));
        for(int i=0;i<15;i++)rows.add(noBar(id(i)));
        Collections.reverse(rows);
        var outcome=calculate(rows);
        assertEquals(17,outcome.expectedCount());
        assertEquals(2,outcome.coveredCount());
        assertEquals(15,outcome.missingCount());
        assertEquals(1,outcome.reasons().size());
        var reason=outcome.reasons().get(0);
        assertEquals(NO_BAR,reason.code());
        assertEquals(15,reason.count());
        assertEquals(10,reason.samples().size());
        assertEquals(List.of("SH600000","SH600001","SH600002","SH600003","SH600004","SH600005","SH600006","SH600007","SH600008","SH600009"),reason.samples());
        assertEquals(15,outcome.missing().size());
        assertEquals(outcome.missing().stream().map(QualityMissing::instrumentId).sorted().toList(),outcome.missing().stream().map(QualityMissing::instrumentId).toList());
        var detailIds=outcome.missing().stream().map(QualityMissing::instrumentId).toList();
        for(var sample:reason.samples())assertTrue(detailIds.contains(sample));
        assertEquals(new BigDecimal("11.76"),outcome.coveragePercent());
    }
    @Test void truncatesMissingDetailAt500ButKeepsFullCountsAndSamplesWithinDetail() {
        var rows=new ArrayList<Row>();
        for(int i=0;i<5;i++)rows.add(noVersion(id(i)));
        for(int i=5;i<255;i++)rows.add(noBar(id(i)));
        for(int i=255;i<505;i++)rows.add(suspended(id(i)));
        Collections.shuffle(rows,new Random(380));
        var outcome=calculate(rows);
        assertEquals(505,outcome.expectedCount());
        assertEquals(0,outcome.coveredCount());
        assertEquals(505,outcome.missingCount());
        assertEquals(new BigDecimal("0.00"),outcome.coveragePercent());
        assertTrue(outcome.detailTruncated());
        assertEquals(DETAIL_LIMIT,outcome.missing().size());
        assertEquals(500,outcome.missing().size());
        assertEquals("SH600000",outcome.missing().get(0).instrumentId());
        assertEquals("SH600499",outcome.missing().get(499).instrumentId());
        assertEquals(505,outcome.reasons().stream().mapToInt(QualityReason::count).sum());
        assertEquals(List.of(5,250,250),outcome.reasons().stream().map(QualityReason::count).toList());
        assertEquals(List.of("SH600000","SH600001","SH600002","SH600003","SH600004"),outcome.reasons().get(0).samples());
        assertEquals(10,outcome.reasons().get(1).samples().size());
        assertEquals("SH600005",outcome.reasons().get(1).samples().get(0));
        assertEquals(10,outcome.reasons().get(2).samples().size());
        assertEquals("SH600255",outcome.reasons().get(2).samples().get(0));
        var detail=outcome.missing();
        var detailIds=detail.stream().map(QualityMissing::instrumentId).toList();
        for(var reason:outcome.reasons())for(var sample:reason.samples())assertEquals(reason.code(),detail.get(detailIds.indexOf(sample)).reason());
        long suspendedInDetail=detail.stream().filter(x->SUSPENDED.equals(x.reason())).count();
        assertEquals(245,suspendedInDetail);
        for(int i=0;i<500;i++)assertEquals(i<5?NO_AVAILABLE_VERSION:i<255?NO_BAR:SUSPENDED,detail.get(i).reason(),detail.get(i).instrumentId());
    }
    @Test void reasonThatOnlyExistsBeyondTheDetailCapStillCountsButHasNoSampleInDetail() {
        var rows=new ArrayList<Row>();
        for(int i=0;i<500;i++)rows.add(noBar(id(i)));
        rows.add(noVersion("SH600500"));
        var outcome=calculate(rows);
        assertEquals(501,outcome.expectedCount());
        assertEquals(501,outcome.missingCount());
        assertTrue(outcome.detailTruncated());
        assertEquals(500,outcome.missing().size());
        assertEquals(List.of(NO_AVAILABLE_VERSION,NO_BAR),outcome.reasons().stream().map(QualityReason::code).toList());
        assertEquals(1,outcome.reasons().get(0).count());
        assertTrue(outcome.reasons().get(0).samples().isEmpty());
        assertEquals(500,outcome.reasons().get(1).count());
        var detailIds=outcome.missing().stream().map(QualityMissing::instrumentId).toList();
        for(var reason:outcome.reasons())for(var sample:reason.samples())assertTrue(detailIds.contains(sample));
        assertEquals(501,outcome.reasons().stream().mapToInt(QualityReason::count).sum());
    }
    @Test void computesRoundedCoverageAndNullForEmptyMarket() {
        var empty=calculate(List.of());
        assertEquals(0,empty.expectedCount());
        assertEquals(0,empty.coveredCount());
        assertEquals(0,empty.missingCount());
        assertNull(empty.coveragePercent());
        assertTrue(empty.reasons().isEmpty());
        assertTrue(empty.missing().isEmpty());
        assertFalse(empty.detailTruncated());
        assertEquals(new BigDecimal("33.33"),coverage(1,3));
        assertEquals(new BigDecimal("66.67"),coverage(2,3));
        assertEquals(new BigDecimal("100.00"),coverage(1,1));
        assertEquals(new BigDecimal("12.50"),coverage(1,8));
        assertEquals(new BigDecimal("14.29"),coverage(1,7));
        assertEquals(new BigDecimal("16.67"),coverage(1,6));
    }
    private static BigDecimal coverage(int covered,int expected) {
        var rows=new ArrayList<Row>();
        for(int i=0;i<covered;i++)rows.add(covered(id(i)));
        for(int i=covered;i<expected;i++)rows.add(noBar(id(i)));
        var pct=calculate(rows).coveragePercent();
        assertNotNull(pct);
        assertEquals(2,pct.scale());
        return pct;
    }
    @Test void rejectsUninterpretableEvidenceAndInvalidScope() {
        assertThrows(IllegalArgumentException.class,()->MarketDataQuality.calculate(null,DAY,List.of()));
        assertThrows(IllegalArgumentException.class,()->MarketDataQuality.calculate("US",DAY,List.of()));
        assertThrows(IllegalArgumentException.class,()->MarketDataQuality.calculate("SH",null,List.of()));
        assertThrows(IllegalArgumentException.class,()->MarketDataQuality.calculate("SH",DAY,null));
        var withNull=new ArrayList<Row>();withNull.add(null);
        assertThrows(IllegalArgumentException.class,()->calculate(withNull));
        assertThrows(IllegalArgumentException.class,()->calculate(List.of(row("  ",null,null,null,null,null,null))));
        assertThrows(IllegalArgumentException.class,()->calculate(List.of(covered("SH600030"),covered("SH600030"))));
    }
    @Test void buildsFailedTaskJumpQueryForAdminTasks() {
        var failed=MarketDataQuality.failedTasks(DAY);
        assertEquals(FAILED_TASK_TYPE,failed.type());
        assertEquals(FAILED_TASK_STATE,failed.state());
        assertEquals(DAY,failed.createdFrom());
        assertEquals(DAY,failed.createdTo());
        assertEquals("/admin/tasks",failed.path());
        assertEquals("type=MARKET_REFRESH&state=FAILED&createdFrom=2026-10-20&createdTo=2026-10-20",failed.query());
        assertEquals("/admin/tasks?type=MARKET_REFRESH&state=FAILED&createdFrom=2026-10-20&createdTo=2026-10-20",failed.link());
        assertThrows(IllegalArgumentException.class,()->MarketDataQuality.failedTasks(null));
    }
}
