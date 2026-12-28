package com.aistock.prediction.aiusage;

import com.aistock.common.BusinessException;
import com.aistock.prediction.explanation.MaasClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Decorates every MaaS call so that success/failure, duration, kind, model, error code and reported token usage are
 * recorded through {@link AiUsageRecorder}. Prompt facts, answers and the API key are never passed to the recorder.
 */
public final class AiUsageMaasClient implements MaasClient {
    private final MaasClient delegate;
    private final AiUsageRecorder recorder;

    public AiUsageMaasClient(MaasClient delegate, AiUsageRecorder recorder) {
        this.delegate = delegate;
        this.recorder = recorder;
    }

    @Override
    public boolean enabled() {
        return delegate.enabled();
    }

    @Override
    public String model() {
        return delegate.model();
    }

    @Override
    public TokenUsage lastTokenUsage() {
        return delegate.lastTokenUsage();
    }

    @Override
    public JsonNode generate(Map<String, String> facts) {
        return call(AiUsageRecords.PREDICTION_EXPLANATION, () -> delegate.generate(facts));
    }

    @Override
    public JsonNode generateComparison(Map<String, String> facts) {
        return call(AiUsageRecords.COMPARISON_EXPLANATION, () -> delegate.generateComparison(facts));
    }

    @Override
    public JsonNode generateAnalysis(Map<String, String> facts) {
        return call(AiUsageRecords.STOCK_ANALYSIS, () -> delegate.generateAnalysis(facts));
    }

    @Override
    public JsonNode generateQuestion(String question, Map<String, String> facts) {
        return call(AiUsageRecords.STOCK_QUESTION, () -> delegate.generateQuestion(question, facts));
    }

    @Override
    public JsonNode generatePortfolioQuestion(String question, Map<String, String> facts) {
        return call(AiUsageRecords.PORTFOLIO_QUESTION, () -> delegate.generatePortfolioQuestion(question, facts));
    }

    @Override
    public JsonNode generateStrategyExplanation(Map<String, String> facts) {
        return call(AiUsageRecords.STRATEGY_EXPLANATION, () -> delegate.generateStrategyExplanation(facts));
    }

    private JsonNode call(String defaultKind, Supplier<JsonNode> call) {
        long started = System.nanoTime();
        try {
            JsonNode result = call.get();
            long duration = elapsedMillis(started);
            TokenUsage usage = delegate.lastTokenUsage();
            recorder.externalCall(defaultKind, delegate.model(), duration, usage == null ? TokenUsage.UNKNOWN : usage, null);
            return result;
        } catch (RuntimeException e) {
            long duration = elapsedMillis(started);
            TokenUsage usage = delegate.lastTokenUsage();
            String code = e instanceof BusinessException business ? business.code() : AiUsageRecords.AI_UNAVAILABLE;
            recorder.externalCall(defaultKind, delegate.model(), duration, usage == null ? TokenUsage.UNKNOWN : usage, code);
            throw e;
        }
    }

    private static long elapsedMillis(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }
}
