package com.aistock.prediction.aiusage;

import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;

/** Append-only writer for ai_usage_event. It deliberately has no column for request/answer content or secrets. */
public class AiUsageRepository {
    private final JdbcTemplate jdbc;

    public AiUsageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(AiUsageRecords.Event event) {
        jdbc.update("insert into ai_usage_event(event_id,occurred_at,kind,outcome,external_request,cache_hit,duration_ms,"
                        + "prompt_tokens,completion_tokens,total_tokens,model,error_code) values(?,?,?,?,?,?,?,?,?,?,?,?)",
                event.eventId(), Timestamp.from(event.occurredAt()), event.kind(), event.outcome(),
                event.externalRequest() ? 1 : 0, event.cacheHit() ? 1 : 0, event.durationMs(),
                event.promptTokens(), event.completionTokens(), event.totalTokens(), event.model(), event.errorCode());
    }
}
