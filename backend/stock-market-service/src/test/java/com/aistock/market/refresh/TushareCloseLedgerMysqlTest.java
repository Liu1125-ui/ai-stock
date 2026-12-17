package com.aistock.market.refresh;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("mysql")
class TushareCloseLedgerMysqlTest {
    @Test
    void keepsSingleClaimRecoversExpiredWorkAndStagesRealClosingBatch() throws Exception {
        var password = System.getenv("AISTOCK_TUSHARE_PROBE_DB_PASSWORD");
        var fixture = System.getenv("AISTOCK_TUSHARE_CLOSE_NORMALIZE_FIXTURE");
        assertNotNull(password);
        assertNotNull(fixture);
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://127.0.0.1:13326/stock_market_tushare_probe?serverTimezone=UTC");
        config.setUsername("root");
        config.setPassword(password);
        config.setMaximumPoolSize(3);
        try (var ds = new HikariDataSource(config)) {
            var jdbc = new JdbcTemplate(ds);
            assertEquals("stock_market_tushare_probe", jdbc.queryForObject("SELECT DATABASE()", String.class));
            Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
            var ledger = new TushareCloseLedger(jdbc);
            var day = LocalDate.parse("2026-12-04");
            var now = Instant.parse("2026-12-04T12:00:00Z");
            var first = CompletableFuture.supplyAsync(() -> ledger.claim(day, now));
            var concurrent = CompletableFuture.supplyAsync(() -> ledger.claim(day, now));
            assertNotEquals(first.join().isPresent(), concurrent.join().isPresent());
            var expired = first.join().isPresent() ? first.join().get() : concurrent.join().get();
            assertTrue(ledger.claim(day, now.plusSeconds(91)).isEmpty());
            assertTrue(ledger.claim(day, now.plusSeconds(990)).isEmpty());
            var second = ledger.claim(day, now.plusSeconds(991)).orElseThrow();
            assertEquals(2, second.ordinal());
            ledger.fail(second, now.plusSeconds(992), "TUSHARE_SOURCE_UNAVAILABLE", true);
            assertTrue(ledger.claim(day, now.plusSeconds(1891)).isEmpty());
            var third = ledger.claim(day, now.plusSeconds(1892)).orElseThrow();
            assertEquals(3, third.ordinal());

            var input = new ObjectMapper().readTree(Path.of(fixture).toFile());
            var directory = new java.util.HashSet<String>();
            input.path("directory").forEach(code -> directory.add(code.asText()));
            var batch = TushareDailyBatchClient.normalize(input.path("payload"), day, Set.copyOf(directory));
            assertEquals(5219, batch.rows());
            assertFalse(ledger.stage(expired, now.plusSeconds(1893), batch));
            assertTrue(ledger.stage(third, now.plusSeconds(1893), batch));
            assertTrue(ledger.claim(day, now.plusSeconds(2000)).isEmpty());
            assertEquals(5219, jdbc.queryForObject("""
                    SELECT JSON_LENGTH(candidate_json,'$.rows') FROM tushare_close_stage
                    WHERE trade_date=? AND state='STAGED' AND attempts=3
                    """, Integer.class, day));

            var other = day.plusDays(1);
            var denied = ledger.claim(other, now).orElseThrow();
            ledger.fail(denied, now.plusSeconds(1), "TUSHARE_AUTH_REJECTED", false);
            assertTrue(ledger.claim(other, now.plusSeconds(9000)).isEmpty());
            assertEquals("FAILED", jdbc.queryForObject(
                    "SELECT state FROM tushare_close_stage WHERE trade_date=?", String.class, other));
            System.out.printf("Tushare ledger: %d real rows staged; concurrent claims, lease rescue, retry and auth hold verified%n", batch.rows());
        }
    }
}
