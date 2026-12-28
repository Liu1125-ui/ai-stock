package com.aistock.user.strategy;

import com.aistock.common.ApiResponse;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/** 调用预测服务最新五日预测查询与 AI 解释接口（共享同一服务令牌鉴权）。 */
@FeignClient(name = "stock-prediction-service", contextId = "strategyPredictionClient", url = "${aistock.prediction.url:}")
public interface StrategyPredictionClient {
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Point(int step, String targetDate, String referencePrice) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record LatestPrediction(
            UUID predictionId,
            String instrumentId,
            String state,
            String createdAt,
            String modelId,
            String modelArtifactId,
            String originDate,
            String originRawClose,
            List<Point> points,
            int verifiedDays,
            int totalDays,
            String modelMae,
            String baselineMae,
            Boolean modelBeatBaseline,
            String priceBasis
    ) {}

    record ExplainRequest(boolean consent, String targetType, String targetId, Map<String, String> facts) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExplainParagraph(String kind, String text, List<String> refs) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExplainResponse(
            boolean enabled,
            String status,
            String model,
            List<ExplainParagraph> paragraphs,
            String message
    ) {}

    @GetMapping("/internal/v1/predictions/latest")
    ApiResponse<LatestPrediction> latest(
            @RequestParam("userId") String userId,
            @RequestParam("instrumentId") String instrumentId,
            @RequestParam(value = "asOfDate", required = false) String asOfDate,
            @RequestHeader("X-Service-Token") String token);

    default ApiResponse<LatestPrediction> latest(String userId, String instrumentId, String token) {
        return latest(userId, instrumentId, null, token);
    }

    @PostMapping("/internal/v1/strategy-explanations/generate")
    ApiResponse<ExplainResponse> generateExplanation(
            @RequestBody ExplainRequest body,
            @RequestHeader("X-Service-Token") String token);
}
