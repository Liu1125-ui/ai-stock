package com.aistock.market.quotation;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.CandidateValidator;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.support.MarketDatabaseFixture;
import com.aistock.market.version.MarketVersionRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** 隔离 MySQL（13316/stock_market_test）：回测覆盖查询的上市/停牌/行业与缺失场景。 */
@Tag("mysql")
class BacktestCoverageMysqlTest {
    private static final String INSTRUMENT="SH600030";
    private static final String SNAPSHOT="coverage-test-20990101";
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-09-24T13:00:00Z"),ZoneOffset.UTC);

    private static String publish(MarketDatabaseFixture f){
        var rows=new ArrayList<RawBar>();
        rows.add(new RawBar(LocalDate.of(2026,6,17),new BigDecimal("10"),new BigDecimal("11"),new BigDecimal("9"),
                new BigDecimal("10.00"),new BigDecimal("10"),new BigDecimal("10"),1,null));
        rows.add(new RawBar(LocalDate.of(2026,6,18),new BigDecimal("10"),new BigDecimal("10"),new BigDecimal("10"),
                new BigDecimal("10.00"),new BigDecimal("10"),new BigDecimal("10"),0,null));
        rows.add(new RawBar(LocalDate.of(2026,6,19),new BigDecimal("10"),new BigDecimal("12"),new BigDecimal("10"),
                new BigDecimal("11.00"),new BigDecimal("10"),new BigDecimal("10"),1,null));
        return new PublicationService(new MarketVersionRepository(f.jdbc()),new CandidateValidator())
                .publish(new MarketCandidate("seed","SH600030","SH600030","SH600030",false,"UNKNOWN","baostock","RAW",
                        CLOCK.instant(),"source","a".repeat(64),rows,List.of(),0L)).versionId();
    }

    @Test void reportsListingCoverageBarsIndustryAndUnavailableHistoryDisclosure(){
        var f=new MarketDatabaseFixture();
        f.jdbc().update("DELETE FROM industry_snapshot_member WHERE snapshot_id=?",SNAPSHOT);
        f.jdbc().update("DELETE FROM industry_snapshot WHERE snapshot_id=?",SNAPSHOT);
        f.jdbc().update("DELETE FROM public_delisted_security WHERE instrument_id=?",INSTRUMENT);
        f.jdbc().update("DELETE FROM sw_industry_history WHERE snapshot_id=?",SNAPSHOT);
        String version=publish(f);
        f.jdbc().update("UPDATE instrument SET listing_status='ACTIVE',market='SH',security_type='STOCK',"
                +"ipo_date='2010-01-04',out_date=NULL,metadata_source='COVERAGE-TEST' WHERE instrument_id=?",INSTRUMENT);
        f.jdbc().update("INSERT INTO industry_snapshot(snapshot_id,snapshot_date,standard,source,content_hash,row_count,"
                        +"directory_count,matched_count,status,imported_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                SNAPSHOT,LocalDate.parse("2026-12-14"),"证监会行业分类","test","c".repeat(64),1,1,1,"CURRENT",
                java.sql.Timestamp.from(CLOCK.instant()));
        f.jdbc().update("INSERT INTO industry_snapshot_member(snapshot_id,instrument_id,effective_date,industry_code,"
                        +"industry_name,standard) VALUES (?,?,?,?,?,?)",
                SNAPSHOT,INSTRUMENT,LocalDate.parse("2026-12-14"),"J66","货币金融服务","证监会行业分类");
        f.jdbc().update("INSERT INTO sw_industry_history(snapshot_id,symbol,exchange,start_date,industry_code,update_time,"
                        +"imported_at) VALUES (?,?,?,?,?,?,?)",SNAPSHOT,"600030","SH",LocalDate.parse("2021-07-30"),
                "480101",LocalDate.parse("2025-12-15"),java.sql.Timestamp.from(CLOCK.instant()));
        try{
            var service=new BacktestCoverageService(f.jdbc(),CLOCK);
            var coverage=service.coverage(INSTRUMENT,LocalDate.of(2026,6,17),LocalDate.of(2026,6,19));
            assertEquals("SH600030",coverage.instrumentId());
            assertEquals("ACTIVE",coverage.listingStatus());
            assertEquals("SH",coverage.market());
            assertEquals("STOCK",coverage.securityType());
            assertEquals("2010-01-04",coverage.ipoDate());
            assertNull(coverage.outDate());
            assertFalse(coverage.inDelistedCatalog());
            assertNull(coverage.catalogListDate());
            assertEquals(version,coverage.dataVersionId());
            assertEquals("2026-06-17",coverage.versionCoverageStart());
            assertEquals("2026-06-19",coverage.versionCoverageEnd());
            assertTrue(coverage.versionCoversRequestedStart());
            assertTrue(coverage.versionCoversRequestedEnd());
            assertEquals(2,coverage.normalBarCount());
            assertEquals(1,coverage.suspendedBarCount());
            assertEquals("2026-06-17",coverage.firstBarDate());
            assertEquals("2026-06-19",coverage.lastBarDate());
            assertEquals("货币金融服务",coverage.industryName());
            assertEquals("J66",coverage.industryCode());
            assertEquals("证监会行业分类",coverage.industryStandard());
            assertEquals("2026-12-14",coverage.industrySnapshotDate());
            assertFalse(coverage.historicalIndustryAvailable());
            assertEquals(1,coverage.marketStockCount());
            assertEquals(1,coverage.ipoDateCoveredCount());
            assertEquals(0,coverage.delistedCatalogCount());
            assertEquals(1,coverage.industryCurrentMemberCount());
            assertEquals(1,coverage.industryHistoryRowCount());
            assertEquals(1,coverage.industryHistorySymbolCount());
            assertTrue(coverage.disclosures().stream().anyMatch(text->text.contains("不复权")));
            assertTrue(coverage.disclosures().stream().anyMatch(text->text.contains("幸存者偏差")));
            assertTrue(coverage.disclosures().stream().anyMatch(text->text.contains("无法按回测当日还原行业成员")));
            assertTrue(coverage.disclosures().stream().anyMatch(text->text.contains("1 个停牌日")));

            // 不存在的版本不降级到当前指针；删除当前指针前后，本次回测仍读取已固定的不可变版本。
            var unknown=assertThrows(com.aistock.common.BusinessException.class,()->
                    service.coverage(INSTRUMENT,LocalDate.of(2026,6,17),LocalDate.of(2026,6,19),"missing"));
            assertEquals(404,unknown.status().value());
            new org.springframework.transaction.support.TransactionTemplate(
                    new org.springframework.jdbc.datasource.DataSourceTransactionManager(f.jdbc().getDataSource())).executeWithoutResult(tx->{
                f.jdbc().update("DELETE FROM instrument_data_head WHERE instrument_id=? AND provider='baostock' AND price_basis='RAW'",
                        INSTRUMENT);
                assertNull(service.coverage(INSTRUMENT,LocalDate.of(2026,6,17),LocalDate.of(2026,6,19)).dataVersionId());
                assertEquals(coverage,service.coverage(INSTRUMENT,LocalDate.of(2026,6,17),LocalDate.of(2026,6,19),version));
                tx.setRollbackOnly();
            });

            // 区间超出数据版本覆盖范围时明确披露前后段未覆盖。
            var clipped=service.coverage(INSTRUMENT,LocalDate.of(2026,6,1),LocalDate.of(2026,6,30),version);
            assertFalse(clipped.versionCoversRequestedStart());
            assertFalse(clipped.versionCoversRequestedEnd());
            assertTrue(clipped.disclosures().stream().anyMatch(text->text.contains("区间前段未覆盖")));
            assertTrue(clipped.disclosures().stream().anyMatch(text->text.contains("区间后段未覆盖")));
        }finally{
            f.jdbc().update("DELETE FROM industry_snapshot_member WHERE snapshot_id=?",SNAPSHOT);
            f.jdbc().update("DELETE FROM industry_snapshot WHERE snapshot_id=?",SNAPSHOT);
            f.jdbc().update("DELETE FROM sw_industry_history WHERE snapshot_id=?",SNAPSHOT);
        }
    }

    @Test void rejectsInvalidInputAndMissingInstrumentOrNoDataVersion(){
        var f=new MarketDatabaseFixture();
        var service=new BacktestCoverageService(f.jdbc(),CLOCK);
        for(Runnable bad:List.<Runnable>of(
                ()->service.coverage("HK00700",LocalDate.of(2026,6,17),LocalDate.of(2026,6,19)),
                ()->service.coverage(INSTRUMENT,LocalDate.of(2026,6,19),LocalDate.of(2026,6,17)),
                ()->service.coverage(INSTRUMENT,LocalDate.of(2026,6,17),LocalDate.of(2026,9,25)),
                ()->service.coverage(INSTRUMENT,null,LocalDate.of(2026,6,19)))){
            var error=assertThrows(com.aistock.common.BusinessException.class,bad::run);
            assertEquals("VALIDATION_FAILED",error.code());
            assertEquals(400,error.status().value());
        }
        var missing=assertThrows(com.aistock.common.BusinessException.class,
                ()->service.coverage("SZ000002",LocalDate.of(2026,6,17),LocalDate.of(2026,6,19)));
        assertEquals("RESOURCE_NOT_FOUND",missing.code());
        assertEquals(404,missing.status().value());
        // 有证券目录但无 RAW 正常版本：仍返回对象并披露数据覆盖不可用。
        f.jdbc().update("INSERT INTO instrument(instrument_id,ticker,display_name,demo_only,listing_status,name_verified,"
                        +"security_type,market,ipo_date) VALUES (?,?,?,?,?,?,?,?,?)","SZ300001","300001","测试证券",false,
                "ACTIVE",true,"STOCK","SZ",LocalDate.parse("2015-01-05"));
        try{
            var coverage=service.coverage("SZ300001",LocalDate.of(2026,6,17),LocalDate.of(2026,6,19));
            assertNull(coverage.dataVersionId());
            assertFalse(coverage.versionCoversRequestedStart());
            assertFalse(coverage.versionCoversRequestedEnd());
            assertEquals(0,coverage.normalBarCount());
            assertNull(coverage.industryName());
            assertTrue(coverage.disclosures().stream().anyMatch(text->text.contains("数据覆盖不可用")));
            assertTrue(coverage.disclosures().stream().anyMatch(text->text.contains("当前行业覆盖缺失")));
        }finally{
            f.jdbc().update("DELETE FROM instrument WHERE instrument_id='SZ300001'");
        }
    }
}
