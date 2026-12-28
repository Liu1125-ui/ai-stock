package com.aistock.prediction.explanation;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

public interface MaasClient {
    /** Token counts reported by the provider for the latest external call; null fields mean unknown. */
    record TokenUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
        public static final TokenUsage UNKNOWN = new TokenUsage(null, null, null);

        public boolean allUnknown() {
            return promptTokens == null && completionTokens == null && totalTokens == null;
        }
    }

    boolean enabled();

    String model();

    /** Latest provider-reported token usage on this thread; UNKNOWN when the provider did not report it. */
    default TokenUsage lastTokenUsage() {
        return TokenUsage.UNKNOWN;
    }

    JsonNode generate(Map<String, String> facts);

    default JsonNode generateComparison(Map<String, String> facts) {
        throw new com.aistock.common.BusinessException("AI_NOT_CONFIGURED", "多股AI解释尚未配置",
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
    }

    default JsonNode generateAnalysis(Map<String, String> facts) {
        throw new com.aistock.common.BusinessException("AI_NOT_CONFIGURED", "AI分析调用尚未配置",
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
    }

    default JsonNode generateQuestion(String question, Map<String, String> facts) {
        throw new com.aistock.common.BusinessException("AI_NOT_CONFIGURED", "问答尚未配置",
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
    }

    default JsonNode generatePortfolioQuestion(String question, Map<String, String> facts) {
        throw new com.aistock.common.BusinessException("AI_NOT_CONFIGURED", "持仓问答尚未配置",
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
    }

    default JsonNode generateStrategyExplanation(Map<String, String> facts) {
        throw new com.aistock.common.BusinessException("AI_NOT_CONFIGURED", "策略AI解释尚未配置",
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
    }
}
