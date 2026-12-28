package com.aistock.prediction.aiusage;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/** The audit surface is whitelist-only: no question/answer/key/email/password columns or values exist. */
class AiUsageEventPrivacyTest {
    private static final List<String> COLUMNS = List.of("event_id", "occurred_at", "kind", "outcome", "external_request",
            "cache_hit", "duration_ms", "prompt_tokens", "completion_tokens", "total_tokens", "model", "error_code");
    private static final List<String> EVENT_COMPONENTS = List.of("eventId", "occurredAt", "kind", "outcome", "externalRequest",
            "cacheHit", "durationMs", "promptTokens", "completionTokens", "totalTokens", "model", "errorCode");
    private static final List<String> FORBIDDEN = List.of("api_key", "apikey", "email", "password", "secret", "user_id",
            "owner_id", "prompt_text", "answer_text", "request_body", "response_body", "passwd", "question_body", "answer_body");

    private static String migration() throws Exception {
        try (var in = new ClassPathResource("db/migration/V26__ai_usage.sql").getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        }
    }

    @Test void migrationDeclaresOnlyWhitelistedColumns() throws Exception {
        String sql = migration();
        String marker = "create table ai_usage_event (";
        int start = sql.indexOf(marker);
        int primary = sql.indexOf("primary key", start);
        assertTrue(start >= 0 && primary > start, "ai_usage_event table definition missing");
        var columns = Arrays.stream(sql.substring(start + marker.length(), primary).split(","))
                .map(part -> part.trim().split("\\s+")[0]).filter(name -> !name.isEmpty()).toList();
        assertEquals(COLUMNS, columns);
        String constraints = sql.substring(primary);
        for (String forbidden : FORBIDDEN) {
            assertFalse(constraints.contains(forbidden), "forbidden token in ai_usage_event: " + forbidden);
        }
        assertTrue(sql.contains("outcome in ('success','failed','cache_hit')"));
        assertTrue(sql.contains("cache_hit") && sql.contains("external_request"));
    }

    @Test void eventShapeContainsOnlyWhitelistedMetadata() {
        var names = Arrays.stream(AiUsageRecords.Event.class.getRecordComponents()).map(c -> c.getName()).toList();
        assertEquals(EVENT_COMPONENTS, names);
        assertEquals(List.of("STOCK_ANALYSIS", "PREDICTION_EXPLANATION", "COMPARISON_EXPLANATION", "STOCK_QUESTION",
                "PORTFOLIO_QUESTION", "QUICK_COMPARISON", "STRATEGY_EXPLANATION"), AiUsageRecords.KINDS);
    }

    @Test void repositoryInsertBindsOnlyWhitelistedMetadata() {
        var jdbc = new CapturingJdbc();
        var repository = new AiUsageRepository(jdbc);
        var event = new AiUsageRecords.Event("11111111-1111-4111-8111-111111111111", Instant.parse("2026-12-16T04:00:00Z"),
                AiUsageRecords.STOCK_QUESTION, AiUsageRecords.FAILED, true, false, 1200L, 11, 7, 18, "model-safe", "AI_UNAVAILABLE");
        repository.insert(event);
        assertNotNull(jdbc.sql);
        String sql = jdbc.sql.toLowerCase(Locale.ROOT);
        assertTrue(sql.startsWith("insert into ai_usage_event("));
        String columns = sql.substring(sql.indexOf('(') + 1, sql.indexOf(')'));
        assertEquals(COLUMNS, Arrays.stream(columns.split(",")).map(String::trim).toList());
        assertEquals(12, jdbc.args.length);
        String bound = Arrays.toString(jdbc.args);
        for (String forbidden : FORBIDDEN) {
            assertFalse(bound.contains(forbidden));
        }
        assertFalse(bound.contains("SENTINEL"));
        assertEquals("model-safe", jdbc.args[10]);
        assertEquals("AI_UNAVAILABLE", jdbc.args[11]);
    }

    static final class CapturingJdbc extends JdbcTemplate {
        String sql;
        Object[] args;

        @Override public int update(String sql, Object... args) {
            this.sql = sql;
            this.args = args;
            return 1;
        }
    }
}
