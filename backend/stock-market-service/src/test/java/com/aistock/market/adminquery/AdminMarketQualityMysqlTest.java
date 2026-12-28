package com.aistock.market.adminquery;

import static com.aistock.market.adminquery.AdminMarketRecords.*;
import static com.aistock.market.adminquery.MarketDataQuality.*;
import static org.junit.jupiter.api.Assertions.*;
import com.aistock.common.BusinessException;
import com.aistock.common.adminmarket.AdminMarketQuery;
import com.aistock.common.adminmarket.AdminMarketQuery.QualityFilter;
import com.aistock.market.support.MarketDatabaseFixture;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;

/**
 * 38 数据质量隔离 MySQL 验证：正常/停牌/缺版本/缺 bar/非法 bar、版本选择、详情截断、汇总与独立明细对账、空市场与非法查询。
 * 只读写显式隔离的 stock_market_test（MarketDatabaseFixture），不调用供应商、不触碰生产库。
 *
 * 说明：market_daily_bar 的 OHLC 约束在 MySQL 8 中由 CHECK 强制，正常写入无法产生非法 bar；
 * 非法 bar 用例临时对"高价>=开/收/低"这一条 CHECK 执行 NOT ENFORCED 插入坏行，读取后先删坏行再恢复 ENFORCED，
 * 并在恢复后断言坏行无法再次插入（证明约束已还原）。
 */
@Tag("mysql")
class AdminMarketQualityMysqlTest {
    static final Instant NOW=Instant.parse("2026-10-22T04:00:00Z");
    static final LocalDate DAY=LocalDate.parse("2026-10-20");
    JdbcTemplate j;AdminMarketReadRepository repo;int seq=0;
    @BeforeEach void init() {j=new MarketDatabaseFixture().jdbc();repo=new AdminMarketReadRepository(j);}
    @AfterEach void cleanupDemoInstrument() {if(j!=null)j.update("delete from instrument where instrument_id in ('SH600999','SH600998')");}
    private void stock(String id,String name,boolean demo) {j.update("insert into instrument(instrument_id,ticker,display_name,demo_only,listing_status) values(?,?,?,?,'ACTIVE')",id,id,name,demo);}
    private void stock(String id) {stock(id,id,false);}
    private String version(String id,String provider,Instant at,String status) {
        String v=UUID.randomUUID().toString();int n=++seq;
        j.update("insert into market_data_version(version_id,instrument_id,provider,price_basis,status,quality,content_hash,source_payload_hash,fetched_at,published_at,coverage_start,coverage_end) values(?,?,?,'RAW',?,'ROW_VALIDATED',?,?,?,?,'2026-10-19','2026-10-23')",
            v,id,provider,status,String.format("%064x",n),String.format("%064x",100000+n),Timestamp.from(at),Timestamp.from(at));
        return v;
    }
    private String available(String id,Instant at) {return version(id,"baostock",at,"AVAILABLE");}
    private void bar(String version,LocalDate date,String open,String high,String low,String close,String volume,String amount,int status) {
        j.update("insert into market_daily_bar(version_id,trade_date,open_price,high_price,low_price,close_price,volume_shares,amount_yuan,trade_status) values(?,?,?,?,?,?,?,?,?)",
            version,date,new BigDecimal(open),new BigDecimal(high),new BigDecimal(low),new BigDecimal(close),volume==null?null:new BigDecimal(volume),amount==null?null:new BigDecimal(amount),status);
    }
    private void validBar(String version,LocalDate date) {bar(version,date,"10","12","9","11","100","1100",1);}
    private void head(String instrument,String provider,String version) {j.update("insert into instrument_data_head(instrument_id,provider,price_basis,version_id,revision,checked_at,last_error_code) values(?,?,'RAW',?,2,?,null)",instrument,provider,version,Timestamp.from(NOW));}
    private static QualityFilter filter(String market,LocalDate date) {return new QualityFilter(market,date);}
    private Map<String,List<Map<String,Object>>> snapshot() {
        var snap=new LinkedHashMap<String,List<Map<String,Object>>>();
        for(var table:List.of("instrument","market_data_version","market_daily_bar","instrument_data_head"))snap.put(table,j.queryForList("select * from "+table+" order by 1,2"));
        return snap;
    }
    private static String value(Map<String,Object> row,String key) {
        for(var entry:row.entrySet())if(entry.getKey().equalsIgnoreCase(key))return String.valueOf(entry.getValue());
        throw new IllegalStateException("Missing column: "+key);
    }
    /**
     * 测试内独立复算明细：直接按 38 节口径从原始表查询，不复用 MarketDataQuality，
     * 返回 instrument_id -> 原因（null 表示覆盖）。
     */
    private TreeMap<String,String> independent(String market,LocalDate date) {
        var expected=j.queryForList("select instrument_id from instrument where demo_only=false and listing_status='ACTIVE' and left(instrument_id,2)=? order by instrument_id",String.class,market);
        var result=new TreeMap<String,String>();
        for(var id:expected) {
            var versions=j.queryForList("select version_id from market_data_version where instrument_id=? and status='AVAILABLE' order by published_at desc,version_id desc limit 1",String.class,id);
            if(versions.isEmpty()) {result.put(id,NO_AVAILABLE_VERSION);continue;}
            var bars=j.queryForList("select open_price as o,high_price as h,low_price as l,close_price as c,trade_status as s from market_daily_bar where version_id=? and trade_date=?",versions.get(0),date);
            if(bars.isEmpty()) {result.put(id,NO_BAR);continue;}
            var row=bars.get(0);int status=((Number)row.get("s")).intValue();
            if(status==0) {result.put(id,SUSPENDED);continue;}
            var open=(BigDecimal)row.get("o");var high=(BigDecimal)row.get("h");var low=(BigDecimal)row.get("l");var close=(BigDecimal)row.get("c");
            boolean valid=status==1&&open.signum()>0&&high.signum()>0&&low.signum()>0&&close.signum()>0
                &&high.compareTo(open.max(close).max(low))>=0&&low.compareTo(open.min(close).min(high))<=0;
            result.put(id,valid?null:INVALID_BAR);
        }
        return result;
    }
    private static List<QualityMissing> expectedMissing(TreeMap<String,String> detail) {
        var missing=new ArrayList<QualityMissing>();
        detail.forEach((id,reason)->{if(reason!=null)missing.add(new QualityMissing(id,reason));});
        return missing;
    }
    private static void assertReconciled(QualityReport report,TreeMap<String,String> detail) {
        var independentMissing=expectedMissing(detail);
        int independentCovered=(int)detail.values().stream().filter(Objects::isNull).count();
        assertEquals(detail.size(),report.expectedCount());
        assertEquals(independentCovered,report.coveredCount());
        assertEquals(independentMissing.size(),report.missingCount());
        assertEquals(report.coveredCount()+report.missingCount(),report.expectedCount());
        assertEquals(report.missingCount(),report.reasons().stream().mapToInt(QualityReason::count).sum());
        var reportedMissing=independentMissing.subList(0,Math.min(independentMissing.size(),DETAIL_LIMIT));
        assertEquals(reportedMissing,report.missing());
        assertEquals(independentMissing.size()>DETAIL_LIMIT,report.detailTruncated());
        assertEquals(Math.min(independentMissing.size(),DETAIL_LIMIT),report.missing().size());
        // 原因计数与样本都和独立明细一致：每个原因样本都在明细中且原因相同。
        var reasonCounts=new TreeMap<String,Integer>();
        for(var item:independentMissing)reasonCounts.merge(item.reason(),1,Integer::sum);
        for(var reason:report.reasons()) {
            assertEquals(reasonCounts.get(reason.code()),reason.count(),reason.code());
            assertTrue(reason.samples().size()<=SAMPLE_LIMIT);
            for(var sample:reason.samples()) {
                var found=report.missing().stream().filter(x->x.instrumentId().equals(sample)).findFirst();
                assertTrue(found.isPresent(),"样本必须出现在明细中: "+sample);
                assertEquals(reason.code(),found.get().reason(),sample);
            }
        }
        assertEquals(reasonCounts.keySet(),report.reasons().stream().map(QualityReason::code).collect(java.util.stream.Collectors.toSet()));
    }
    private static void assertFailedTasks(QualityReport report,String expectedDate) {
        var failed=report.failedTasks();
        assertEquals("MARKET_REFRESH",failed.type());
        assertEquals("FAILED",failed.state());
        assertEquals(LocalDate.parse(expectedDate),failed.createdFrom());
        assertEquals(LocalDate.parse(expectedDate),failed.createdTo());
        assertEquals("/admin/tasks",failed.path());
        assertEquals("type=MARKET_REFRESH&state=FAILED&createdFrom="+expectedDate+"&createdTo="+expectedDate,failed.query());
        assertEquals("/admin/tasks?"+failed.query(),failed.link());
    }

    @Test void classifiesEveryReachableReasonAndReconcilesWithIndependentDetail() {
        stock("SH600030","SH600030",false);stock("SH600276","SH600276",false);stock("SH600036","SH600036",false);
        stock("SH601318","SH601318",false);stock("SHE510300","SHE510300",false);stock("SHI000300","SHI000300",false);
        stock("SZ000002","SZ000002",false);stock("SZ000001","SZ000001",false);stock("HK00700","HK00700",false);
        stock("SH600999","SH600999",true);
        j.update("insert into instrument(instrument_id,ticker,display_name,demo_only) values('SH600998','SH600998','unknown listing',false)");
        validBar(available("SH600030",NOW),DAY);
        bar(available("SH600276",NOW),DAY,"10","12","9","11",null,null,0); // 停牌
        validBar(available("SHE510300",NOW),DAY);
        validBar(available("SZ000002",NOW),DAY);
        available("SZ000001",NOW); // 无 bar
        validBar(available("HK00700",NOW),DAY);
        var v601318=available("SH601318",NOW);validBar(v601318,DAY.plusDays(1)); // 只有相邻日期的 bar
        validBar(available("SH600999",NOW),DAY); // demo_only=true，不应进入期望集合
        available("SHI000300",NOW); // 无 bar（指数前缀 SH 也按市场前缀计入期望集合）
        var before=snapshot();

        var sh=repo.quality(filter("SH",DAY),NOW);
        assertEquals(NOW,sh.queriedAt());
        assertEquals("admin-market-quality-v1",sh.definitionVersion());
        assertEquals("SH",sh.market());assertEquals(DAY,sh.date());
        assertEquals(500,sh.detailLimit());
        assertEquals(6,sh.expectedCount());assertEquals(2,sh.coveredCount());assertEquals(4,sh.missingCount());
        assertEquals(new BigDecimal("33.33"),sh.coveragePercent());
        assertEquals(List.of(NO_AVAILABLE_VERSION,NO_BAR,SUSPENDED),sh.reasons().stream().map(QualityReason::code).toList());
        assertEquals(List.of(1,2,1),sh.reasons().stream().map(QualityReason::count).toList());
        assertEquals(List.of("SH600036"),sh.reasons().get(0).samples());
        assertEquals(List.of("SH601318","SHI000300"),sh.reasons().get(1).samples());
        assertEquals(List.of("SH600276"),sh.reasons().get(2).samples());
        assertEquals(List.of("SH600036","SH600276","SH601318","SHI000300"),sh.missing().stream().map(QualityMissing::instrumentId).toList());
        assertFailedTasks(sh,"2026-10-20");
        assertReconciled(sh,independent("SH",DAY));
        // 期望集合按市场前缀与 demo 口径：SH 含 SHE/SHI，不含 SZ/HK/demo。
        assertTrue(sh.missing().stream().noneMatch(x->x.instrumentId().startsWith("SZ")||x.instrumentId().startsWith("HK")||x.instrumentId().equals("SH600999")));

        var sz=repo.quality(filter("SZ",DAY),NOW);
        assertEquals(2,sz.expectedCount());assertEquals(1,sz.coveredCount());assertEquals(1,sz.missingCount());
        assertEquals(new BigDecimal("50.00"),sz.coveragePercent());
        assertEquals(List.of("SZ000001"),sz.missing().stream().map(QualityMissing::instrumentId).toList());
        assertFailedTasks(sz,"2026-10-20");
        assertReconciled(sz,independent("SZ",DAY));

        var hk=repo.quality(filter("HK",DAY),NOW);
        assertEquals(1,hk.expectedCount());assertEquals(1,hk.coveredCount());assertEquals(0,hk.missingCount());
        assertEquals(new BigDecimal("100.00"),hk.coveragePercent());
        assertTrue(hk.reasons().isEmpty());assertTrue(hk.missing().isEmpty());assertFalse(hk.detailTruncated());
        assertReconciled(hk,independent("HK",DAY));
        assertEquals(before,snapshot());
    }

    @Test void classifiesInvalidTradingBarAndRestoresTheOhlcConstraint() {
        stock("SH600030","SH600030",false);stock("SH600276","SH600276",false);
        validBar(available("SH600030",NOW),DAY);
        var bad=available("SH600276",NOW);
        String check=relaxHighPriceCheck();
        try {
            bar(bad,DAY,"10","11","9","12","100","1100",1); // high=11 < close=12：OHLC 不一致
            var report=repo.quality(filter("SH",DAY),NOW);
            assertEquals(2,report.expectedCount());assertEquals(1,report.coveredCount());assertEquals(1,report.missingCount());
            assertEquals(new BigDecimal("50.00"),report.coveragePercent());
            assertEquals(List.of(INVALID_BAR),report.reasons().stream().map(QualityReason::code).toList());
            assertEquals(1,report.reasons().get(0).count());
            assertEquals(List.of("SH600276"),report.reasons().get(0).samples());
            assertEquals(List.of(new QualityMissing("SH600276",INVALID_BAR)),report.missing());
            assertFailedTasks(report,"2026-10-20");
            assertReconciled(report,independent("SH",DAY));
        } finally {
            j.update("delete from market_daily_bar where version_id=? and trade_date=?",bad,DAY);
            j.execute("alter table market_daily_bar alter check `"+check+"` enforced");
        }
        assertThrows(DataAccessException.class,()->bar(bad,DAY,"10","11","9","12","100","1100",1),"恢复 CHECK 后非法 bar 不得再写入");
    }

    @Test void choosesTheLatestAvailableVersionPerInstrumentRegardlessOfHeadOrProvider() {
        stock("SH600030","SH600030",false);stock("SH600276","SH600276",false);stock("SH600036","SH600036",false);
        // SH600030：最新 AVAILABLE 无 bar；更老 AVAILABLE 有 bar；head 指向老版本；另有更新的 STAGING（有 bar）。
        var old600030=available("SH600030",NOW.minusSeconds(3600));validBar(old600030,DAY);
        var new600030=available("SH600030",NOW);
        var staging=version("SH600030","baostock",NOW.plusSeconds(60),"STAGING");validBar(staging,DAY);
        head("SH600030","baostock",old600030);
        // SH600276：最新 AVAILABLE 来自 tushare 且有 bar；更老 AVAILABLE（停牌）来自 baostock；head 指向老版本。
        var old600276=available("SH600276",NOW.minusSeconds(3600));bar(old600276,DAY,"10","12","9","11",null,null,0);
        var new600276=version("SH600276","tushare",NOW,"AVAILABLE");validBar(new600276,DAY);
        head("SH600276","baostock",old600276);
        // SH600036：最新 AVAILABLE 只有相邻日期的 bar；更老 AVAILABLE 有目标日 bar。
        var old600036=available("SH600036",NOW.minusSeconds(3600));validBar(old600036,DAY);
        var new600036=available("SH600036",NOW);validBar(new600036,DAY.plusDays(1));
        head("SH600036","baostock",new600036);
        var before=snapshot();

        var report=repo.quality(filter("SH",DAY),NOW);
        assertEquals(3,report.expectedCount());assertEquals(1,report.coveredCount());assertEquals(2,report.missingCount());
        assertEquals(new BigDecimal("33.33"),report.coveragePercent());
        assertEquals(List.of(new QualityMissing("SH600030",NO_BAR),new QualityMissing("SH600036",NO_BAR)),report.missing());
        // 独立复算：最新 AVAILABLE 跨 provider 按 published_at 取最新，不受 head 影响。
        var detail=independent("SH",DAY);
        assertEquals(NO_BAR,detail.get("SH600030")); // 不是老版本 covered，也不是 STAGING
        assertEquals(NO_BAR,detail.get("SH600036"));
        assertNull(detail.get("SH600276")); // tushare 最新可用且当日有有效 bar → covered；旧 baostock 停牌版本与 head 均不采用
        assertFalse(report.missing().stream().anyMatch(x->x.instrumentId().equals("SH600276")));
        assertReconciled(report,detail);
        assertEquals(before,snapshot());
    }

    @Test void truncatesDetailAt500AndKeepsFullCountsAndSamplesWithinDetail() {
        var instruments=new ArrayList<Object[]>();var versions=new ArrayList<Object[]>();var bars=new ArrayList<Object[]>();
        // 0..4 无版本；5..254 有版本无 bar；255..504 有版本且当日停牌。
        for(int i=0;i<505;i++) {
            String id=String.format("SH6%05d",i);instruments.add(new Object[]{id,id,id});
        }
        for(int i=5;i<505;i++) {
            String id=String.format("SH6%05d",i);String version=String.format("00000000-0000-0000-0000-%012d",i);
            versions.add(new Object[]{version,id,"AVAILABLE",String.format("%064x",i),String.format("%064x",100000+i),Timestamp.from(NOW),Timestamp.from(NOW)});
            if(i>=255)bars.add(new Object[]{version,DAY,new BigDecimal("10"),new BigDecimal("12"),new BigDecimal("9"),new BigDecimal("11"),null,null,0});
        }
        j.batchUpdate("insert into instrument(instrument_id,ticker,display_name,demo_only,listing_status) values(?,?,?,false,'ACTIVE')",instruments);
        j.batchUpdate("insert into market_data_version(version_id,instrument_id,provider,price_basis,status,quality,content_hash,source_payload_hash,fetched_at,published_at,coverage_start,coverage_end) values(?,?,'baostock','RAW',?,'ROW_VALIDATED',?,?,?,?,'2026-10-19','2026-10-23')",versions);
        j.batchUpdate("insert into market_daily_bar(version_id,trade_date,open_price,high_price,low_price,close_price,volume_shares,amount_yuan,trade_status) values(?,?,?,?,?,?,?,?,?)",bars);

        var report=repo.quality(filter("SH",DAY),NOW);
        assertEquals(505,report.expectedCount());assertEquals(0,report.coveredCount());assertEquals(505,report.missingCount());
        assertEquals(new BigDecimal("0.00"),report.coveragePercent());
        assertTrue(report.detailTruncated());
        assertEquals(500,report.missing().size());
        assertEquals("SH600000",report.missing().get(0).instrumentId());
        assertEquals("SH600499",report.missing().get(499).instrumentId());
        assertEquals(List.of(5,250,250),report.reasons().stream().map(QualityReason::count).toList());
        assertEquals(List.of("SH600000","SH600001","SH600002","SH600003","SH600004"),report.reasons().get(0).samples());
        assertEquals(10,report.reasons().get(1).samples().size());
        assertEquals("SH600005",report.reasons().get(1).samples().get(0));
        assertEquals(10,report.reasons().get(2).samples().size());
        assertEquals("SH600255",report.reasons().get(2).samples().get(0));
        assertFailedTasks(report,"2026-10-20");
        // 独立对账：全量明细 505 条，报告仅返回前 500 条；样本全部落在返回明细内。
        var detail=independent("SH",DAY);
        assertReconciled(report,detail);
        for(var reason:report.reasons())for(var sample:reason.samples()) {
            assertTrue(report.missing().stream().anyMatch(x->x.instrumentId().equals(sample)),sample);
        }
    }

    @Test void emptyMarketReportsZeroExpectedAndNullCoverage() {
        stock("SZ000002","SZ000002",false);
        validBar(available("SZ000002",NOW),DAY);
        var report=repo.quality(filter("SH",DAY),NOW);
        assertEquals("SH",report.market());assertEquals(DAY,report.date());
        assertEquals(0,report.expectedCount());assertEquals(0,report.coveredCount());assertEquals(0,report.missingCount());
        assertNull(report.coveragePercent());
        assertTrue(report.reasons().isEmpty());assertTrue(report.missing().isEmpty());
        assertFalse(report.detailTruncated());
        assertEquals(500,report.detailLimit());
        assertFailedTasks(report,"2026-10-20");
    }

    @Test void rejectsFutureDateAndInvalidMarketBeforeQuerying() {
        var tomorrow=LocalDate.ofInstant(NOW,AdminMarketQuery.ZONE).plusDays(1);
        var future=assertThrows(BusinessException.class,()->repo.quality(filter("SH",tomorrow),NOW));
        assertEquals("MARKET_ADMIN_QUERY_INVALID",future.code());assertEquals(400,future.status().value());
        for(var market:Arrays.asList("US","SHHK","sh","",null)) {
            var error=assertThrows(BusinessException.class,()->repo.quality(new QualityFilter(market,DAY),NOW));
            assertEquals("MARKET_ADMIN_QUERY_INVALID",error.code());assertEquals(400,error.status().value());
        }
        var noDate=assertThrows(BusinessException.class,()->repo.quality(new QualityFilter("SH",null),NOW));
        assertEquals("MARKET_ADMIN_QUERY_INVALID",noDate.code());assertEquals(400,noDate.status().value());
        var noNow=assertThrows(BusinessException.class,()->repo.quality(filter("SH",DAY),null));
        assertEquals(400,noNow.status().value());
        // 上海今天（NOW=2026-10-22T04:00Z → 上海 2026-10-22）允许查询；空市场返回 0 期望与 null 覆盖率。
        var today=repo.quality(filter("SH",LocalDate.of(2026,10,22)),NOW);
        assertEquals(0,today.expectedCount());assertNull(today.coveragePercent());
        // 解析入口同样拒绝未来日期；readPath 精确放行 quality。
        var query=new LinkedMultiValueMap<String,String>();query.add("market","SH");query.add("date","2026-10-23");
        assertThrows(BusinessException.class,()->AdminMarketQuery.quality(query,Clock.fixed(NOW,ZoneOffset.UTC)));
        assertTrue(AdminMarketQuery.readPath(AdminMarketQuery.QUALITY));
        assertFalse(AdminMarketQuery.readPath(AdminMarketQuery.QUALITY+"/extra"));
    }

    /** 仅定位并临时关闭"high>=open/close/low"这一条 CHECK；返回约束名供 finally 恢复。 */
    private String relaxHighPriceCheck() {
        var rows=j.queryForList("select tc.constraint_name as name, cc.check_clause as clause from information_schema.table_constraints tc join information_schema.check_constraints cc on cc.constraint_schema=tc.constraint_schema and cc.constraint_name=tc.constraint_name where tc.table_schema=database() and tc.table_name='market_daily_bar' and tc.constraint_type='CHECK'");
        for(var row:rows) {
            String clause=value(row,"clause");
            if(clause.contains("high_price")&&clause.contains("open_price")&&clause.contains(">=")) {
                String name=value(row,"name");
                if(!name.matches("[A-Za-z0-9_]+"))throw new IllegalStateException("Unexpected check constraint name");
                j.execute("alter table market_daily_bar alter check `"+name+"` not enforced");
                return name;
            }
        }
        throw new IllegalStateException("High-price check constraint not found");
    }
}
