package com.aistock.market.quotation;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.market.forecast.ForecastInputService;
import com.aistock.market.indicator.TechnicalIndicators;
import com.aistock.market.ingestion.CandidateValidator;
import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.instrument.InstrumentQueryService;
import com.aistock.market.refresh.TushareCloseMerge;
import com.aistock.market.version.MarketVersionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("mysql")
class TushareBatchPublicationMysqlTest {
    private static final String DATABASE = "stock_market_tushare_probe";
    private static final String URL = "jdbc:mysql://127.0.0.1:13326/" + DATABASE + "?serverTimezone=UTC&rewriteBatchedStatements=true";
    private static final String BAO_SAMPLE = "SH600030";

    @Test
    void publishesRealBatchAndReadsItThroughTheMarketQueryService() throws Exception {
        var password = System.getenv("AISTOCK_TUSHARE_PROBE_DB_PASSWORD");
        var fixture = System.getenv("AISTOCK_TUSHARE_PROBE_FIXTURE");
        assertNotNull(password, "Isolated MySQL password required");
        assertNotNull(fixture, "Sanitized staged batch required");
        var input = new ObjectMapper().readTree(Path.of(fixture).toFile());
        var day = LocalDate.parse(input.path("day").asText());
        var digest = input.path("digest").asText();
        assertTrue(digest.matches("[a-f0-9]{64}"));
        var seenAt = Instant.parse(input.path("checked_at").asText());
        var clock = Clock.fixed(seenAt, ZoneOffset.UTC);
        var rows = input.path("rows");
        assertEquals(5217, rows.size());

        try (var dataSource = isolatedDataSource(password, DATABASE)) {
            var jdbc = new JdbcTemplate(dataSource);
            assertEquals(DATABASE, jdbc.queryForObject("SELECT DATABASE()", String.class));
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

            var versions = new MarketVersionRepository(jdbc);
            var publication = new PublicationService(versions, new CandidateValidator());
            var directory = new InstrumentQueryService(jdbc);
            var forecast = new ForecastInputService(versions, clock, 20);
            var query = new MarketQueryService(versions, directory, new TechnicalIndicators(),
                    clock, 12, 20, forecast, null, true);
            var featureOff = new MarketQueryService(versions, directory, new TechnicalIndicators(), clock, 12, 20);
            var bao = publication.publish(new MarketCandidate("probe-bao-history", BAO_SAMPLE, BAO_SAMPLE,
                    "中信证券", true, "ACTIVE", "baostock", "RAW", seenAt, null, "a".repeat(64),
                    List.of(new RawBar(day.minusDays(2), BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                            BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, 1, null)),
                    List.of(), null));
            MarketCandidate first = null;
            String firstVersion = null;
            long started = System.nanoTime();
            for (var row : rows) {
                String stock = row.get(0).asText();
                assertTrue(stock.matches("(SH|SZ)[0-9]{6}"));
                var bar = new RawBar(day, decimal(row, 1), decimal(row, 2), decimal(row, 3),
                        decimal(row, 4), decimal(row, 5), decimal(row, 6), 1, null);
                var candidate = new MarketCandidate("probe-ts-" + day + "-" + stock, stock, stock,
                        stock, false, "UNKNOWN", "tushare", "RAW", seenAt, digest, digest,
                        List.of(bar), List.of(new TradingDay(day, true)), null);
                var saved = publication.publish(candidate);
                if (first == null) {
                    first = candidate;
                    firstVersion = saved.versionId();
                }
            }
            double seconds = (System.nanoTime() - started) / 1e9;
            assertEquals(rows.size(), jdbc.queryForObject("""
                    SELECT COUNT(*) FROM instrument_data_head h JOIN market_data_version v ON h.version_id=v.version_id
                    JOIN market_daily_bar b ON b.version_id=v.version_id
                    WHERE h.provider='tushare' AND v.status='AVAILABLE' AND b.trade_date=?
                    """, Integer.class, day));
            assertNotNull(first);
            var replay = publication.publish(first);
            assertEquals(firstVersion, replay.versionId());
            assertTrue(replay.replayed());
            assertEquals("NO_DATA", featureOff.instrument(first.instrumentId()).summary().state());
            var summary = query.search(first.instrumentId(), 1, 20).items().get(0).summary();
            var detail = query.daily(first.instrumentId(), null, null, "RAW", null);
            assertEquals("tushare", summary.provider());
            assertEquals(firstVersion, summary.versionId());
            assertEquals(firstVersion, detail.versionId());
            assertEquals(day.toString(), summary.lastTradeDate());
            assertEquals(summary.lastTradeDate(), detail.lastTradeDate());
            assertEquals(day.toString(), detail.bars().get(0).date());
            assertEquals("NO_DATA", query.summaries(List.of(first.instrumentId())).get(0).forecastReadiness());
            assertEquals(bao.versionId(), query.instrument(BAO_SAMPLE).summary().versionId());
            assertEquals(bao.versionId(), query.daily(BAO_SAMPLE, null, null, "RAW", null).versionId());
            assertEquals(1, versions.bars(bao.versionId()).size());
            System.out.printf("Tushare formal isolation: %d bars published in %.3f s; replay, source isolation and query checks passed%n",
                    rows.size(), seconds);
        }
    }

    @Test
    void publishesRealHistoriesAndExportsMatchingPageResponses() throws Exception {
        var password = System.getenv("AISTOCK_TUSHARE_PROBE_DB_PASSWORD");
        var fixture = System.getenv("AISTOCK_TUSHARE_PROBE_FIXTURE");
        var browserFixture = System.getenv("AISTOCK_TUSHARE_PROBE_UI_FIXTURE");
        assertNotNull(password, "Isolated MySQL password required");
        assertNotNull(fixture, "Sanitized historical batch required");
        assertNotNull(browserFixture, "Response evidence destination required");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var input = mapper.readTree(Path.of(fixture).toFile());
        assertEquals("tushare", input.path("provider").asText());
        var histories = input.path("histories");
        var batches = input.path("batch_versions");
        assertEquals(5139, histories.size());
        assertEquals(60, batches.size());
        var dates = new java.util.ArrayList<LocalDate>(batches.size());
        batches.fieldNames().forEachRemaining(day -> dates.add(LocalDate.parse(day)));
        dates.sort(java.util.Comparator.naturalOrder());
        assertEquals(LocalDate.parse("2026-09-03"), dates.get(0));
        assertEquals(LocalDate.parse("2026-12-03"), dates.get(dates.size() - 1));
        var openDates = java.util.Set.copyOf(dates);
        var calendar = dates.get(0).datesUntil(dates.get(dates.size() - 1).plusDays(1))
                .map(day -> new TradingDay(day, openDates.contains(day))).toList();
        var digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(mapper.writeValueAsBytes(batches)));
        var seenAt = Instant.parse("2026-12-04T10:33:30Z");
        var clock = Clock.fixed(seenAt, ZoneOffset.UTC);
        String sample = "SH600021";
        var database = Boolean.parseBoolean(System.getenv("AISTOCK_TUSHARE_HISTORY_ISOLATED"))
                ? "stock_market_tushare_history" : DATABASE;
        try (var dataSource = isolatedDataSource(password, database)) {
            var jdbc = new JdbcTemplate(dataSource);
            assertEquals(database, jdbc.queryForObject("SELECT DATABASE()", String.class));
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
            var versions = new MarketVersionRepository(jdbc);
            var publication = new PublicationService(versions, new CandidateValidator());
            var query = new MarketQueryService(versions, new InstrumentQueryService(jdbc), new TechnicalIndicators(),
                    clock, 12, 20, new ForecastInputService(versions, clock, 20), null, true);
            var initial = histories.path(sample).get(0);
            var old = publication.publish(historyCandidate("initial-tushare", sample, seenAt, digest,
                    List.of(historyBar(initial)), List.of(calendar.get(0))));
            MarketCandidate sampleRequest = null;
            long started = System.nanoTime();
            var entries = histories.fields();
            while (entries.hasNext()) {
                var entry = entries.next();
                var stock = entry.getKey();
                assertTrue(stock.matches("(SH|SZ)[0-9]{6}$"));
                var bars = new java.util.ArrayList<RawBar>(dates.size());
                for (var row : entry.getValue()) bars.add(historyBar(row));
                assertEquals(dates, bars.stream().map(RawBar::date).toList());
                var candidate = historyCandidate("probe-ts-window-" + stock, stock, seenAt, digest, bars, calendar);
                publication.publish(candidate);
                if (sample.equals(stock)) sampleRequest = candidate;
            }
            double seconds = (System.nanoTime() - started) / 1e9;
            assertEquals(histories.size() * dates.size(), jdbc.queryForObject("""
                    SELECT COUNT(*) FROM instrument_data_head h JOIN market_data_version v ON h.version_id=v.version_id
                    JOIN market_daily_bar b ON b.version_id=v.version_id
                    WHERE h.provider='tushare' AND v.status='AVAILABLE'
                    """, Integer.class));
            assertNotNull(sampleRequest);
            assertTrue(publication.publish(sampleRequest).replayed());
            var firstDate = dates.get(0).toString();
            assertEquals(1, query.daily(sample, firstDate, firstDate, "RAW", old.versionId()).bars().size());
            var page = query.search("600021", 1, 20);
            var summary = page.items().get(0).summary();
            var detail = query.daily(sample, null, "2026-12-03", "RAW", null);
            assertEquals("tushare", summary.provider());
            assertEquals(summary.versionId(), detail.versionId());
            assertEquals("2026-12-03", summary.lastTradeDate());
            assertEquals(summary.lastTradeDate(), detail.lastTradeDate());
            assertEquals(dates.stream().map(LocalDate::toString).toList(),
                    detail.bars().stream().map(MarketResponseMapper.DailyPoint::date).toList());
            var last = historyBar(histories.path(sample).get(dates.size() - 1));
            var shifted = new RawBar(last.date().plusDays(1), last.open(), last.high(), last.low(), last.close(),
                    last.volumeShares(), last.amountYuan(), last.tradeStatus(), last.sourceAdjustmentRatio());
            var fail = historyCandidate("probe-batch-rollback", sample, seenAt, digest,
                    List.of(shifted), List.of(new TradingDay(shifted.date(), true)));
            jdbc.execute("""
                    CREATE TRIGGER reject_probe_daily BEFORE INSERT ON market_daily_bar
                    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='isolated batch rollback probe'
                    """);
            try {
                assertThrows(org.springframework.dao.DataAccessException.class, () -> publication.publish(fail));
            } finally {
                jdbc.execute("DROP TRIGGER reject_probe_daily");
            }
            assertEquals(detail.versionId(), query.daily(sample, null, "2026-12-03", "RAW", null).versionId());
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM market_ingestion_operation WHERE operation_id='probe-batch-rollback'",
                    Integer.class));
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM market_data_version WHERE status='STAGING'", Integer.class));
            var closeFixture = System.getenv("AISTOCK_TUSHARE_CLOSE_FIXTURE");
            if (closeFixture != null) {
                verifyCloseAppend(mapper, closeFixture, browserFixture, histories, calendar,
                        publication, jdbc, versions, sample, detail.versionId());
                return;
            }
            var controller = new MarketQueryController(query);
            mapper.writeValue(Path.of(browserFixture).toFile(), java.util.Map.of(
                    "stock", sample, "date", detail.lastTradeDate(),
                    "search", controller.search("600021", 1, 20, null, null, "isolated-probe"),
                    "instrument", controller.instrument(sample, "isolated-probe"),
                    "daily", controller.daily(sample, null, "2026-12-03", "RAW", null, "isolated-probe")));
            System.out.printf("Tushare multi-day isolation: %d histories, %d bars in %.3f s; old version and replay verified%n",
                    histories.size(), histories.size() * dates.size(), seconds);
        }
    }

    private void verifyCloseAppend(ObjectMapper mapper, String closeFixture, String browserFixture,
            com.fasterxml.jackson.databind.JsonNode histories, List<TradingDay> calendar,
            PublicationService publication, JdbcTemplate jdbc, MarketVersionRepository versions,
            String sample, String previousSampleId) throws Exception {
        var close = mapper.readTree(Path.of(closeFixture).toFile());
        String day = close.path("trade_date").asText();
        assertEquals("2026-12-04", day);
        var closeDate = LocalDate.parse(day);
        var digest = close.path("staging_digest").asText();
        assertTrue(digest.matches("[a-f0-9]{64}"));
        var seenAt = Instant.parse(close.path("seen_at").asText());
        var incoming = close.path("rows");
        assertEquals(5138, incoming.size());
        assertEquals("SH603213", close.path("preserved").get(0).asText());
        var closingCalendar = List.of(new TradingDay(closeDate, true));
        var stockRows = incoming.fields();
        MarketCandidate sampleUpdate = null;
        long started = System.nanoTime();
        while (stockRows.hasNext()) {
            var stockRow = stockRows.next();
            String stock = stockRow.getKey();
            var history = histories.get(stock);
            assertNotNull(history);
            var bars = new java.util.ArrayList<RawBar>(history.size() + 1);
            for (var row : history) bars.add(historyBar(row));
            var daily = historyBar(stockRow.getValue());
            var merged = TushareCloseMerge.append(bars, calendar, closeDate, daily, closingCalendar);
            assertEquals(TushareCloseMerge.State.READY, merged.state());
            Long revision = jdbc.queryForObject("""
                    SELECT revision FROM instrument_data_head
                    WHERE instrument_id=? AND provider='tushare' AND price_basis='RAW'
                    """, Long.class, stock);
            var candidate = new MarketCandidate("probe-ts-close-" + stock, stock, stock,
                    sample.equals(stock) ? "上海电力" : stock, sample.equals(stock),
                    "UNKNOWN", "tushare", "RAW", seenAt, digest, digest, merged.bars(), merged.calendar(), revision);
            publication.publish(candidate);
            if (sample.equals(stock)) sampleUpdate = candidate;
        }
        double seconds = (System.nanoTime() - started) / 1e9;
        assertEquals(5138, jdbc.queryForObject("""
                SELECT COUNT(*) FROM instrument_data_head h JOIN market_data_version v ON h.version_id=v.version_id
                WHERE h.provider='tushare' AND v.status='AVAILABLE' AND v.coverage_end=?
                """, Integer.class, closeDate));
        assertEquals(308340 + 5138, jdbc.queryForObject("""
                SELECT COUNT(*) FROM instrument_data_head h JOIN market_data_version v ON h.version_id=v.version_id
                JOIN market_daily_bar b ON b.version_id=v.version_id
                WHERE h.provider='tushare' AND v.status='AVAILABLE'
                """, Integer.class));
        assertNotNull(sampleUpdate);
        assertTrue(publication.publish(sampleUpdate).replayed());
        assertEquals(60, versions.bars(previousSampleId).size());
        var testClock = Clock.fixed(Instant.parse("2026-12-04T12:05:00Z"), ZoneOffset.UTC);
        var query = new MarketQueryService(versions, new InstrumentQueryService(jdbc), new TechnicalIndicators(),
                testClock, 12, 20, new ForecastInputService(versions, testClock, 20), null, true);
        var controller = new MarketQueryController(query);
        var page = query.search("600021", 1, 20);
        var detail = query.daily(sample, null, null, "RAW", null);
        assertEquals(day, detail.lastTradeDate());
        assertEquals(page.items().get(0).summary().versionId(), detail.versionId());
        assertEquals(60, detail.bars().size()); // Default three months excludes Sep 3 after one new trade day.
        assertEquals("2026-12-03", query.instrument("SH603213").summary().lastTradeDate());
        assertEquals(60, query.daily("SH603213", "2026-09-03", "2026-12-03", "RAW", null).bars().size());
        mapper.writeValue(Path.of(browserFixture).toFile(), java.util.Map.of(
                "stock", sample, "date", detail.lastTradeDate(),
                "search", controller.search("600021", 1, 20, null, null, "isolated-close-probe"),
                "instrument", controller.instrument(sample, "isolated-close-probe"),
                "daily", controller.daily(sample, null, null, "RAW", null, "isolated-close-probe")));
        System.out.printf("Tushare close isolation: %d refreshed in %.3f s; 1 retained and no duplicate publication%n",
                incoming.size(), seconds);
    }

    private HikariDataSource isolatedDataSource(String password, String database) {
        var config = new HikariConfig();
        config.setJdbcUrl(URL.replace(DATABASE, database));
        config.setUsername("root");
        config.setPassword(password);
        config.setMaximumPoolSize(3);
        return new HikariDataSource(config);
    }

    private MarketCandidate historyCandidate(String op, String stock, Instant seenAt, String digest,
            List<RawBar> bars, List<TradingDay> calendar) {
        String name = "SH600021".equals(stock) ? "上海电力" : stock;
        return new MarketCandidate(op, stock, stock, name, "SH600021".equals(stock),
                "UNKNOWN", "tushare", "RAW", seenAt, digest, digest, bars, calendar, null);
    }

    private RawBar historyBar(com.fasterxml.jackson.databind.JsonNode row) {
        return new RawBar(LocalDate.parse(row.get(0).asText()), decimal(row, 1), decimal(row, 2),
                decimal(row, 3), decimal(row, 4), decimal(row, 5), decimal(row, 6), 1, null);
    }

    private BigDecimal decimal(com.fasterxml.jackson.databind.JsonNode row, int index) {
        return new BigDecimal(row.get(index).asText());
    }
}
