package com.aistock.prediction.statistics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aistock.prediction.aiusage.*;
import com.aistock.prediction.explanation.MaasClient;
import com.aistock.prediction.modelcatalog.StatisticsPredictionFixture;
import com.aistock.common.statistics.*;
import com.fasterxml.jackson.databind.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;

/** Runs against the isolated prediction test DB (auth-integration profile); summary is reconciled with independent SQL. */
@Tag("mysql") class AiUsageStatisticsMysqlTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-22T04:00:00Z"), ZoneOffset.UTC);
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    static StatisticsWindow window() {
        var q = new LinkedMultiValueMap<String, String>();
        q.add("from", "2026-10-20");
        q.add("to", "2026-10-22");
        return StatisticsWindow.parse(q, CLOCK);
    }

    static void clean(JdbcTemplate jdbc) {
        jdbc.update("delete from ai_usage_event");
    }

    static void insert(JdbcTemplate jdbc, String kind, String outcome, int external, int cache, long duration, Integer prompt,
            Integer completion, Integer total, String model, String error, String occurredAt) {
        jdbc.update("insert into ai_usage_event(event_id,occurred_at,kind,outcome,external_request,cache_hit,duration_ms,"
                        + "prompt_tokens,completion_tokens,total_tokens,model,error_code) values(?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), Timestamp.from(Instant.parse(occurredAt)), kind, outcome, external, cache, duration,
                prompt, completion, total, model, error);
    }

    static void seed(JdbcTemplate jdbc) {
        insert(jdbc, "STOCK_ANALYSIS", "SUCCESS", 1, 0, 120, 10, 5, 15, "model-safe", null, "2026-10-20T01:00:00Z");
        insert(jdbc, "PREDICTION_EXPLANATION", "SUCCESS", 1, 0, 130, 20, 10, 30, "model-safe", null, "2026-10-21T01:00:00Z");
        insert(jdbc, "STOCK_QUESTION", "FAILED", 1, 0, 140, 7, 3, 10, "model-safe", "AI_OUTPUT_INVALID", "2026-10-21T02:00:00Z");
        insert(jdbc, "STOCK_ANALYSIS", "FAILED", 0, 0, 5, null, null, null, "model-safe", "AI_BUSY", "2026-10-21T03:00:00Z");
        insert(jdbc, "QUICK_COMPARISON", "CACHE_HIT", 0, 1, 2, null, null, null, "model-safe", null, "2026-10-22T01:00:00Z");
        insert(jdbc, "COMPARISON_EXPLANATION", "FAILED", 0, 0, 1, null, null, null, null, "AI_NOT_CONFIGURED", "2026-10-22T02:00:00Z");
        // Outside the [2026-10-20, 2026-10-23) Shanghai window.
        insert(jdbc, "STOCK_ANALYSIS", "SUCCESS", 1, 0, 999, 99, 99, 198, "model-safe", null, "2026-10-19T15:59:59Z");
        insert(jdbc, "STOCK_ANALYSIS", "SUCCESS", 1, 0, 999, 99, 99, 198, "model-safe", null, "2026-10-22T16:00:00Z");
    }

    @Test void summaryReconcilesWithIndependentSqlAndExcludesOutsideWindow() {
        var jdbc = StatisticsPredictionFixture.fresh();
        clean(jdbc);
        seed(jdbc);
        var repo = new AiUsageStatisticsRepository(jdbc);
        var summary = repo.summary(window(), CLOCK.instant());
        var from = Timestamp.from(Instant.parse("2026-10-19T16:00:00Z"));
        var to = Timestamp.from(Instant.parse("2026-10-22T16:00:00Z"));
        long events = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<?", Long.class, from, to);
        long success = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<? and outcome='SUCCESS'", Long.class, from, to);
        long failed = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<? and outcome='FAILED'", Long.class, from, to);
        long cacheHits = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<? and outcome='CACHE_HIT'", Long.class, from, to);
        long external = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<? and external_request=1", Long.class, from, to);
        long unknown = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<? and prompt_tokens is null and completion_tokens is null and total_tokens is null", Long.class, from, to);
        long busy = jdbc.queryForObject("select count(*) from ai_usage_event where occurred_at>=? and occurred_at<? and error_code='AI_BUSY'", Long.class, from, to);
        assertEquals(6, events);
        assertEquals(String.valueOf(events), summary.events());
        assertEquals(String.valueOf(success), summary.success());
        assertEquals(String.valueOf(failed), summary.failed());
        assertEquals(String.valueOf(cacheHits), summary.cacheHits());
        assertEquals(String.valueOf(external), summary.externalRequests());
        assertEquals(expectedRate(cacheHits, events), summary.cacheHitRate());
        assertEquals(String.valueOf(unknown), summary.unknownTokenUsageEvents());
        assertEquals(Long.parseLong(summary.success()) + Long.parseLong(summary.failed()) + Long.parseLong(summary.cacheHits()), Long.parseLong(summary.events()));
        assertEquals(37L, jdbc.queryForObject("select sum(prompt_tokens) from ai_usage_event where occurred_at>=? and occurred_at<?", Long.class, from, to));
        assertEquals(18L, jdbc.queryForObject("select sum(completion_tokens) from ai_usage_event where occurred_at>=? and occurred_at<?", Long.class, from, to));
        assertEquals(55L, jdbc.queryForObject("select sum(total_tokens) from ai_usage_event where occurred_at>=? and occurred_at<?", Long.class, from, to));
        assertEquals("37", summary.tokenUsage().promptTokens());
        assertEquals("18", summary.tokenUsage().completionTokens());
        assertEquals("55", summary.tokenUsage().totalTokens());
        assertEquals("3", summary.tokenUsage().knownEvents());
        assertEquals("3", summary.tokenUsage().unknownEvents());
        assertTrue(summary.tokenUsage().partial());
        assertEquals(6, summary.kinds().size());
        long kindSum = summary.kinds().stream().mapToLong(k -> Long.parseLong(k.count())).sum();
        assertEquals(events, kindSum);
        assertEquals("2", summary.kinds().stream().filter(k -> k.key().equals("STOCK_ANALYSIS")).findFirst().orElseThrow().count());
        assertEquals("0", summary.kinds().stream().filter(k -> k.key().equals("PORTFOLIO_QUESTION")).findFirst().orElseThrow().count());
        long errorSum = summary.errorCodes().stream().mapToLong(k -> Long.parseLong(k.count())).sum();
        assertEquals(failed, errorSum);
        assertEquals(List.of("AI_BUSY", "AI_NOT_CONFIGURED", "AI_OUTPUT_INVALID"), summary.errorCodes().stream().map(k -> k.key()).toList());
        assertEquals("1", summary.concurrency().limit());
        assertEquals(String.valueOf(busy), summary.concurrency().busyRejects());
        assertEquals("AI_BUSY", summary.concurrency().busyErrorCode());
        assertEquals("Asia/Shanghai", summary.meta().window().timeZone());
        assertEquals(LocalDate.parse("2026-10-20"), summary.meta().window().from());
        assertEquals(LocalDate.parse("2026-10-22"), summary.meta().window().to());
        assertEquals(CLOCK.instant(), summary.meta().queriedAt());
        assertEquals(summary, repo.summary(window(), CLOCK.instant()));
        assertTrue(summary.unknown().privacy().contains("不记录"));
    }

    static String expectedRate(long numerator, long denominator) {
        if (denominator == 0) return null;
        return java.math.BigDecimal.valueOf(numerator).multiply(java.math.BigDecimal.valueOf(100))
                .divide(java.math.BigDecimal.valueOf(denominator), 2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    @Test void emptyWindowUsesZeroCountsNullSumsAndNoFakeRate() {
        var jdbc = StatisticsPredictionFixture.fresh();
        clean(jdbc);
        var summary = new AiUsageStatisticsRepository(jdbc).summary(window(), CLOCK.instant());
        assertEquals("0", summary.events());
        assertEquals("0", summary.success());
        assertEquals("0", summary.failed());
        assertEquals("0", summary.cacheHits());
        assertEquals("0", summary.externalRequests());
        assertNull(summary.cacheHitRate());
        assertEquals("0", summary.unknownTokenUsageEvents());
        assertNull(summary.tokenUsage().promptTokens());
        assertNull(summary.tokenUsage().completionTokens());
        assertNull(summary.tokenUsage().totalTokens());
        assertEquals("0", summary.tokenUsage().knownEvents());
        assertEquals("0", summary.tokenUsage().unknownEvents());
        assertFalse(summary.tokenUsage().partial());
        assertTrue(summary.errorCodes().isEmpty());
        assertEquals(6, summary.kinds().size());
        assertTrue(summary.kinds().stream().allMatch(k -> k.count().equals("0")));
        assertEquals("0", summary.concurrency().busyRejects());
        assertEquals("1", summary.concurrency().limit());
    }

    @Test void schemaRejectsInconsistentOutcomeFlags() {
        var jdbc = StatisticsPredictionFixture.fresh();
        clean(jdbc);
        // MySQL 8 reports CHECK (error 3819) with SQLState HY000; Spring 6.2 maps it to UncategorizedSQLException.
        assertThrows(DataAccessException.class, () ->
                insert(jdbc, "STOCK_ANALYSIS", "CACHE_HIT", 1, 1, 1, null, null, null, "model-safe", null, "2026-10-21T01:00:00Z"));
        assertThrows(DataAccessException.class, () ->
                insert(jdbc, "STOCK_ANALYSIS", "SUCCESS", 0, 0, 1, 1, 1, 2, "model-safe", null, "2026-10-21T01:00:00Z"));
        assertThrows(DataAccessException.class, () ->
                insert(jdbc, "STOCK_ANALYSIS", "FAILED", 0, 0, 1, null, null, null, "model-safe", null, "2026-10-21T01:00:00Z"));
        assertThrows(DataAccessException.class, () ->
                insert(jdbc, "UNKNOWN_KIND", "FAILED", 0, 0, 1, null, null, null, "model-safe", "AI_BUSY", "2026-10-21T01:00:00Z"));
        assertThrows(DataAccessException.class, () ->
                insert(jdbc, "STOCK_ANALYSIS", "FAILED", 0, 0, -1, null, null, null, "model-safe", "AI_BUSY", "2026-10-21T01:00:00Z"));
        assertEquals(0L, jdbc.queryForObject("select count(*) from ai_usage_event", Long.class));
    }

    @Test void sentinelQuestionAnswerKeyAndEmailNeverReachTableOrSummary() throws Exception {
        var jdbc = StatisticsPredictionFixture.fresh();
        clean(jdbc);
        var columns = jdbc.queryForList("select column_name from information_schema.columns where table_schema=database() and table_name='ai_usage_event'", String.class);
        assertEquals(Set.of("event_id", "occurred_at", "kind", "outcome", "external_request", "cache_hit", "duration_ms", "prompt_tokens",
                "completion_tokens", "total_tokens", "model", "error_code"), Set.copyOf(columns));
        var recorder = new AiUsageRecorder(new AiUsageRepository(jdbc), CLOCK);
        var fake = mock(MaasClient.class);
        when(fake.enabled()).thenReturn(true);
        when(fake.model()).thenReturn("model-safe");
        when(fake.lastTokenUsage()).thenReturn(new MaasClient.TokenUsage(3, 2, 5));
        when(fake.generateQuestion(anyString(), anyMap())).thenReturn(JSON.createObjectNode());
        var client = new AiUsageMaasClient(fake, recorder);
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            client.generateQuestion("SENTINEL-QUESTION-BODY", Map.of("STOCK", "SH600030", "ANSWER", "SENTINEL-ANSWER-BODY",
                    "EMAIL", "SENTINEL-EMAIL", "API_KEY", "SENTINEL-API-KEY"));
        }
        String rows = jdbc.queryForList("select * from ai_usage_event").toString();
        String summaryJson = JSON.writeValueAsString(new AiUsageStatisticsRepository(jdbc).summary(window(), CLOCK.instant()));
        for (String sentinel : List.of("SENTINEL-QUESTION-BODY", "SENTINEL-ANSWER-BODY", "SENTINEL-EMAIL", "SENTINEL-API-KEY", "SH600030")) {
            assertFalse(rows.contains(sentinel), "table leaked " + sentinel);
            assertFalse(summaryJson.contains(sentinel), "summary leaked " + sentinel);
        }
        assertEquals("1", new AiUsageStatisticsRepository(jdbc).summary(window(), CLOCK.instant()).events());
        assertEquals(5L, jdbc.queryForObject("select total_tokens from ai_usage_event", Long.class));
    }
}
