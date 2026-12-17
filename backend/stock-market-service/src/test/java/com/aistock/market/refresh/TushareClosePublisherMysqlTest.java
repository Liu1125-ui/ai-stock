package com.aistock.market.refresh;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aistock.market.calendar.CalendarRecords;
import com.aistock.market.calendar.CalendarService;
import com.aistock.market.ingestion.CandidateValidator;
import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.quotation.RawBar;
import com.aistock.market.quotation.TradingDay;
import com.aistock.market.version.MarketVersionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("mysql")
class TushareClosePublisherMysqlTest {
    @Test
    void publishesStagedBarOnceAndKeepsHistoryAndMissingStock() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://127.0.0.1:13326/stock_market_tushare_close_verify?serverTimezone=UTC");
        config.setUsername("root");
        var password = System.getenv("AISTOCK_TUSHARE_VERIFY_DB_PASSWORD");
        assertNotNull(password);
        config.setPassword(password);
        try (var dataSource = new HikariDataSource(config)) {
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(dataSource);
            var repository = new MarketVersionRepository(jdbc);
            var service = new PublicationService(repository, new CandidateValidator());
            var ledger = new TushareCloseLedger(jdbc);
            var prior = LocalDate.parse("2026-12-03");
            var target = prior.plusDays(1);
            var fetched = Instant.parse("2026-12-04T12:01:00Z");
            String stock = "SZ000001";
            String missing = "SZ000006";
            var base = service.publish(seed(stock, prior, fetched.minus(Duration.ofDays(1))));
            var missingBase = service.publish(seed(missing, prior, fetched.minus(Duration.ofDays(1))));
            var batch = TushareDailyBatchClient.normalize(new ObjectMapper().readTree("""
                    {"code":0,"data":{"fields":["ts_code","trade_date","open","high","low","close","vol","amount"],
                    "items":[["000001.SZ","20261204",11,13,10,12,1.25,2.5]]}}
                    """), target, Set.of(stock));
            var attempt = ledger.claim(target, fetched.minusSeconds(1)).orElseThrow();
            assertTrue(ledger.stage(attempt, fetched, batch));

            var calendar = mock(CalendarService.class);
            var days = List.of(new CalendarRecords.Day(target, true));
            when(calendar.covering(target, target)).thenReturn(Optional.of(new CalendarRecords.Snapshot(
                    UUID.randomUUID(), new CalendarRecords.Candidate("baostock", target, target, fetched,
                    CalendarService.hash(days), days))));
            var clock = Clock.fixed(fetched, ZoneOffset.UTC);
            new TushareClosePublisher(ledger, calendar, repository, service, clock, true, stock + "," + missing).tick();
            var newHead = ledger.closeHead(stock).orElseThrow();
            assertEquals(2L, newHead.revision());
            assertEquals(target, newHead.end());
            var bars = repository.bars(newHead.versionId());
            assertEquals(2, bars.size());
            assertEquals(0, new BigDecimal("12").compareTo(bars.get(1).close()));
            assertEquals(0, new BigDecimal("125").compareTo(bars.get(1).volumeShares()));
            assertEquals(0, new BigDecimal("2500").compareTo(bars.get(1).amountYuan()));
            assertEquals(1, repository.bars(base.versionId()).size());
            assertEquals(missingBase.versionId(), ledger.closeHead(missing).orElseThrow().versionId());

            new TushareClosePublisher(ledger, calendar, repository, service, clock, true, stock + "," + missing).tick();
            assertEquals(newHead, ledger.closeHead(stock).orElseThrow());
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM market_ingestion_operation WHERE operation_id=?
                    """, Integer.class, "tushare-close-2026-12-04-SZ000001"));
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "AISTOCK_TUSHARE_SIX_REPLAY_FIXTURE", matches = ".+")
    void replaysRealClosingBatchForAllSixCanaries() throws Exception {
        var fixturePath = System.getenv("AISTOCK_TUSHARE_SIX_REPLAY_FIXTURE");
        var password = System.getenv("AISTOCK_TUSHARE_VERIFY_DB_PASSWORD");
        assertNotNull(fixturePath);
        assertNotNull(password);
        var mapper = new ObjectMapper().findAndRegisterModules();
        var fixture = mapper.readTree(java.nio.file.Path.of(fixturePath).toFile());
        var calendar = mapper.treeToValue(fixture.get("calendar"), CalendarRecords.Candidate.class);
        var batch = fixture.get("batch");
        var day = LocalDate.parse(batch.get("tradeDate").textValue());
        var fetched = Instant.parse(fixture.get("fetched").textValue());
        var clock = Clock.fixed(fetched, ZoneOffset.UTC);
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://127.0.0.1:13326/stock_market_tushare_six_replay?serverTimezone=UTC");
        config.setUsername("root");
        config.setPassword(password);
        try (var db = new HikariDataSource(config)) {
            Flyway.configure().dataSource(db).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(db);
            assertEquals("stock_market_tushare_six_replay", jdbc.queryForObject("SELECT DATABASE()", String.class));
            jdbc.update("""
                    INSERT INTO independent_calendar_version(version_id,provider,range_start,range_end,fetched_at,source_hash,candidate_json)
                    VALUES(?,?,?,?,?,?,?)
                    """, fixture.get("calendar_id").textValue(), calendar.provider(), calendar.start(), calendar.end(),
                    java.sql.Timestamp.from(calendar.fetchedAt()), calendar.sourcePayloadHash(),
                    mapper.writeValueAsString(fixture.get("calendar")));
            var calendars = new CalendarService(jdbc, mock(com.aistock.market.calendar.CalendarCollector.class), clock, 7);
            assertTrue(calendars.covering(day, day).isPresent());

            var repository = new MarketVersionRepository(jdbc);
            var service = new PublicationService(repository, new CandidateValidator());
            var ledger = new TushareCloseLedger(jdbc);
            var initialVersions = new java.util.TreeMap<String, String>();
            var expectedBars = new java.util.TreeMap<String, List<RawBar>>();
            for (var sample : fixture.get("samples")) {
                String stock = sample.get("stock").textValue();
                var bars = new java.util.ArrayList<RawBar>();
                for (var row : sample.get("bars")) {
                    bars.add(new RawBar(LocalDate.parse(row.get(0).textValue()), decimal(row, 1), decimal(row, 2),
                            decimal(row, 3), decimal(row, 4), decimal(row, 5), decimal(row, 6), 1, null));
                }
                assertEquals(61, bars.size());
                assertEquals(day, bars.get(60).date());
                var baselineDays = calendar.days().stream()
                        .filter(d -> !d.date().isBefore(bars.get(0).date()) && d.date().isBefore(day))
                        .map(d -> new TradingDay(d.date(), d.open())).toList();
                var base = service.publish(new MarketCandidate("replay-base-" + stock, stock, stock,
                        sample.get("name").textValue(), true, "ACTIVE", "tushare", "RAW",
                        fetched.minus(Duration.ofDays(1)), null, "2".repeat(64), bars.subList(0, 60), baselineDays, 0L));
                initialVersions.put(stock, base.versionId());
                expectedBars.put(stock, bars);
            }
            assertEquals(6, initialVersions.size());
            var attempt = ledger.claim(day, fetched.minusSeconds(1)).orElseThrow();
            assertTrue(ledger.stage(attempt, fetched, new TushareDailyBatchClient.Batch(
                    fixture.get("count").intValue(), fixture.get("digest").textValue(), mapper.writeValueAsString(batch))));

            var scope = String.join(",", initialVersions.keySet());
            new TushareClosePublisher(ledger, calendars, repository, service, clock, true, scope).tick();
            for (var entry : initialVersions.entrySet()) {
                var stock = entry.getKey();
                var head = ledger.closeHead(stock).orElseThrow();
                assertEquals(2L, head.revision(), stock);
                assertEquals(day, head.end(), stock);
                assertNotEquals(entry.getValue(), head.versionId(), stock);
                var oldBars = repository.bars(entry.getValue());
                var newBars = repository.bars(head.versionId());
                assertEquals(60, oldBars.size(), stock);
                assertEquals(61, newBars.size(), stock);
                assertEquals(oldBars, newBars.subList(0, 60), stock);
                for (int i = 0; i < newBars.size(); i++) {
                    assertBarEquals(expectedBars.get(stock).get(i), newBars.get(i));
                }
                assertEquals(head.versionId(), jdbc.queryForObject("""
                        SELECT version_id FROM market_ingestion_operation WHERE operation_id=? AND state='AVAILABLE'
                        """, String.class, "tushare-close-" + day + "-" + stock));
            }
            new TushareClosePublisher(ledger, calendars, repository, service, clock, true, scope).tick();
            assertEquals(6, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM market_ingestion_operation WHERE operation_id LIKE 'tushare-close-%'
                    """, Integer.class));
            for (var stock : initialVersions.keySet()) {
                assertEquals(2L, ledger.closeHead(stock).orElseThrow().revision(), stock);
            }
            System.out.println("Real closing replay: 6/6 heads advanced, 366 bars matched and all prior versions persisted");
        }
    }

    private BigDecimal decimal(com.fasterxml.jackson.databind.JsonNode row, int column) {
        return new BigDecimal(row.get(column).asText());
    }

    private void assertBarEquals(RawBar expected, RawBar actual) {
        assertEquals(expected.date(), actual.date());
        assertEquals(0, expected.open().compareTo(actual.open()));
        assertEquals(0, expected.high().compareTo(actual.high()));
        assertEquals(0, expected.low().compareTo(actual.low()));
        assertEquals(0, expected.close().compareTo(actual.close()));
        assertEquals(0, expected.volumeShares().compareTo(actual.volumeShares()));
        assertEquals(0, expected.amountYuan().compareTo(actual.amountYuan()));
    }

    private MarketCandidate seed(String stock, LocalDate day, Instant fetched) {
        var bar = new RawBar(day, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.ONE, BigDecimal.ONE, 1, null);
        return new MarketCandidate("verify-base-" + stock, stock, stock, "Canary stock", true, "ACTIVE",
                "tushare", "RAW", fetched, null, "1".repeat(64), List.of(bar),
                List.of(new TradingDay(day, true)), 0L);
    }
}
