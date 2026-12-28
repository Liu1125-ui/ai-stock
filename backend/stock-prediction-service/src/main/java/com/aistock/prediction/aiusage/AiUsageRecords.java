package com.aistock.prediction.aiusage;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Metadata-only AI usage vocabulary. No question, answer, key, email or password ever enters an event. */
public final class AiUsageRecords {
    private AiUsageRecords() {}

    public static final String STOCK_ANALYSIS = "STOCK_ANALYSIS";
    public static final String PREDICTION_EXPLANATION = "PREDICTION_EXPLANATION";
    public static final String COMPARISON_EXPLANATION = "COMPARISON_EXPLANATION";
    public static final String STOCK_QUESTION = "STOCK_QUESTION";
    public static final String PORTFOLIO_QUESTION = "PORTFOLIO_QUESTION";
    public static final String QUICK_COMPARISON = "QUICK_COMPARISON";
    public static final String STRATEGY_EXPLANATION = "STRATEGY_EXPLANATION";
    public static final List<String> KINDS = List.of(STOCK_ANALYSIS, PREDICTION_EXPLANATION, COMPARISON_EXPLANATION,
            STOCK_QUESTION, PORTFOLIO_QUESTION, QUICK_COMPARISON, STRATEGY_EXPLANATION);
    public static final Set<String> KIND_SET = Set.copyOf(KINDS);

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";
    public static final String CACHE_HIT = "CACHE_HIT";

    /** Existing error code thrown by MaasOperationGate when the single paid-MaaS slot is busy. */
    public static final String AI_BUSY = "AI_BUSY";
    public static final String AI_NOT_CONFIGURED = "AI_NOT_CONFIGURED";
    public static final String AI_UNAVAILABLE = "AI_UNAVAILABLE";

    /** One recorded AI attempt. Token fields stay null when the provider did not report usage. */
    public record Event(String eventId, Instant occurredAt, String kind, String outcome, boolean externalRequest,
                        boolean cacheHit, long durationMs, Integer promptTokens, Integer completionTokens,
                        Integer totalTokens, String model, String errorCode) {}
}
