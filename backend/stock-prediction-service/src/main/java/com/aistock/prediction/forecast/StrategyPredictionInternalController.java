package com.aistock.prediction.forecast;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.prediction.explanation.ExplanationTemplate;
import com.aistock.prediction.explanation.MaasClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 面向策略模块的内部接口（由 ModelRequestFilter 校验 X-Service-Token）：
 * 1. 只读查询用户在某只股票上最新一次已成功的五日预测与核验汇总；
 * 2. 复用既有 MaaS 客户端与 ExplanationTemplate 数字落地校验，生成策略触发/复盘 AI 解释。
 */
@RestController
public class StrategyPredictionInternalController {
    private static final Logger log = LoggerFactory.getLogger(StrategyPredictionInternalController.class);

    public record LatestPredictionView(
            UUID predictionId,
            String instrumentId,
            String state,
            String createdAt,
            String modelId,
            String modelArtifactId,
            String originDate,
            String originRawClose,
            List<InternalPredictionReferenceController.ReferencePoint> points,
            int verifiedDays,
            int totalDays,
            String modelMae,
            String baselineMae,
            Boolean modelBeatBaseline,
            String priceBasis
    ) {}

    public record ExplainRequest(
            boolean consent,
            String targetType,
            String targetId,
            Map<String, String> facts
    ) {}

    public record ExplainParagraph(String kind, String text, List<String> refs) {}

    public record ExplainResponse(
            boolean enabled,
            String status, // "SUCCEEDED" | "UNAVAILABLE" | "INVALID_OUTPUT" | "NOT_CONFIGURED"
            String model,
            List<ExplainParagraph> paragraphs,
            String message
    ) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final MaasClient maas;

    public StrategyPredictionInternalController(JdbcTemplate jdbc, ObjectMapper mapper, MaasClient maas) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.maas = maas;
    }

    @GetMapping("/internal/v1/predictions/latest")
    public ApiResponse<LatestPredictionView> latest(
            @RequestParam String userId,
            @RequestParam String instrumentId,
            @RequestParam(required = false) String asOfDate,
            HttpServletRequest request) {
        if (!ForecastService.uuid(userId) || instrumentId == null || !instrumentId.matches("(SH|SZ)[0-9]{6}")) {
            throw new BusinessException("PREDICTION_REQUEST_INVALID", "查询最新预测参数格式不正确", HttpStatus.BAD_REQUEST);
        }
        LocalDate cutoffDate = null;
        java.sql.Timestamp cutoffTs = null;
        if (asOfDate != null && !asOfDate.isBlank()) {
            try {
                cutoffDate = LocalDate.parse(asOfDate.trim());
                cutoffTs = java.sql.Timestamp.from(cutoffDate.plusDays(1)
                        .atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant().minusMillis(1));
            } catch (RuntimeException ignored) {
                throw new BusinessException("PREDICTION_REQUEST_INVALID", "预测截止日期格式不正确", HttpStatus.BAD_REQUEST);
            }
        }
        String sql = """
                SELECT r.prediction_id, r.instrument_id, r.state, r.created_at, r.model_id,
                       r.model_json, r.snapshot_json, v.evaluation_json
                FROM forecast_request r
                LEFT JOIN forecast_verification_head h ON h.prediction_id = r.prediction_id
                LEFT JOIN forecast_verification_version v ON v.version_id = h.current_version_id AND v.prediction_id = r.prediction_id
                WHERE r.user_id = ? AND r.instrument_id = ? AND r.horizon = 5 AND r.hidden = 0 AND r.state = 'SUCCEEDED'
                """ + (cutoffTs != null ? " AND r.created_at <= ? " : "") + """
                ORDER BY r.created_at DESC, r.prediction_id DESC
                LIMIT 5
                """;
        Object[] args = cutoffTs != null
                ? new Object[]{userId, instrumentId.trim().toUpperCase(), cutoffTs}
                : new Object[]{userId, instrumentId.trim().toUpperCase()};
        final LocalDate finalCutoff = cutoffDate;
        var rows = jdbc.query(sql, (rs, n) -> {
            try {
                JsonNode modelJson = rs.getString(6) == null ? null : mapper.readTree(rs.getString(6));
                JsonNode snapshotJson = rs.getString(7) == null ? null : mapper.readTree(rs.getString(7));
                JsonNode evalJson = rs.getString(8) == null ? null : mapper.readTree(rs.getString(8));
                String originDate = null;
                String originClose = null;
                var pts = new ArrayList<InternalPredictionReferenceController.ReferencePoint>();
                if (snapshotJson != null && snapshotJson.isObject()) {
                    var input = snapshotJson.path("input");
                    if (input.path("originDate").isTextual()) originDate = input.path("originDate").asText();
                    if (input.path("originRawClose").isTextual() || input.path("originRawClose").isNumber()) {
                        originClose = input.path("originRawClose").asText();
                    }
                    var rawPts = snapshotJson.path("prediction").path("points");
                    if (rawPts.isArray()) {
                        for (JsonNode p : rawPts) {
                            if (p.path("step").isIntegralNumber() && p.path("targetDate").isTextual()
                                    && p.path("referencePrice").isTextual()) {
                                pts.add(new InternalPredictionReferenceController.ReferencePoint(
                                        p.path("step").asInt(), p.path("targetDate").asText(), p.path("referencePrice").asText()));
                            }
                        }
                        pts.sort(java.util.Comparator.comparingInt(InternalPredictionReferenceController.ReferencePoint::step));
                    }
                }
                int verified = 0;
                BigDecimal modelErrSum = BigDecimal.ZERO;
                BigDecimal baseErrSum = BigDecimal.ZERO;
                BigDecimal originDec = parseDec(originClose);
                if (evalJson != null && evalJson.path("points").isArray()) {
                    for (JsonNode ep : evalJson.path("points")) {
                        if ("VERIFIED".equals(ep.path("state").asText())) {
                            BigDecimal actual = parseDec(ep.path("actualPrice").asText(null));
                            BigDecimal ref = parseDec(ep.path("referencePrice").asText(null));
                            if (actual != null && ref != null && originDec != null) {
                                verified++;
                                modelErrSum = modelErrSum.add(ref.subtract(actual).abs());
                                baseErrSum = baseErrSum.add(originDec.subtract(actual).abs());
                            }
                        }
                    }
                }
                if (finalCutoff != null && originDate != null) {
                    try {
                        if (LocalDate.parse(originDate).isAfter(finalCutoff)) {
                            return null;
                        }
                    } catch (RuntimeException ignored) {}
                }
                String modelMae = verified > 0
                        ? modelErrSum.divide(BigDecimal.valueOf(verified), 4, RoundingMode.HALF_UP).toPlainString() : null;
                String baseMae = verified > 0
                        ? baseErrSum.divide(BigDecimal.valueOf(verified), 4, RoundingMode.HALF_UP).toPlainString() : null;
                Boolean beatBaseline = verified > 0 ? modelErrSum.compareTo(baseErrSum) < 0 : null;
                String artifact = modelJson != null && modelJson.path("artifactId").isTextual()
                        ? modelJson.path("artifactId").asText() : null;
                var created = rs.getTimestamp(4);
                return new LatestPredictionView(
                        UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3),
                        created == null ? null : created.toInstant().toString(),
                        rs.getString(5), artifact, originDate, originClose, List.copyOf(pts),
                        verified, pts.size(), modelMae, baseMae, beatBaseline, "RAW"
                );
            } catch (Exception e) {
                log.warn("Latest prediction parse failed: {}", e.getClass().getSimpleName());
                return null;
            }
        }, args);
        LatestPredictionView found = rows.stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return ApiResponse.success(found, TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }

    @PostMapping("/internal/v1/strategy-explanations/generate")
    public ApiResponse<ExplainResponse> generate(
            @RequestBody ExplainRequest body,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (body == null || !body.consent()) {
            throw new BusinessException("AI_DISCLOSURE_REQUIRED", "请先核对事实摘要并确认后再发起 AI 解释", HttpStatus.FORBIDDEN);
        }
        if (body.facts() == null || body.facts().isEmpty() || body.facts().size() > 24) {
            throw new BusinessException("VALIDATION_FAILED", "解释事实依据不能为空", HttpStatus.BAD_REQUEST);
        }
        var cleanFacts = new LinkedHashMap<String, String>();
        for (var e : body.facts().entrySet()) {
            if (e.getKey() != null && e.getKey().matches("[A-Z][A-Z0-9_]{0,31}") && e.getValue() != null) {
                String val = e.getValue().trim();
                cleanFacts.put(e.getKey(), val.length() > 300 ? val.substring(0, 300) : val);
            }
        }
        if (cleanFacts.isEmpty()) {
            throw new BusinessException("VALIDATION_FAILED", "解释事实键格式无效", HttpStatus.BAD_REQUEST);
        }
        if (!maas.enabled()) {
            return ApiResponse.success(new ExplainResponse(
                    false, "NOT_CONFIGURED", null, List.of(),
                    "当前环境未启用外部 AI 模型（MaaS），请直接参考上方确定性规则事实摘要。"
            ), TraceIds.normalize(trace));
        }
        try {
            JsonNode raw = maas.generateStrategyExplanation(cleanFacts);
            var rendered = ExplanationTemplate.render(raw, cleanFacts, mapper);
            var paragraphs = new ArrayList<ExplainParagraph>();
            for (JsonNode item : rendered) {
                var refs = new ArrayList<String>();
                if (item.path("refs").isArray()) {
                    for (JsonNode r : item.path("refs")) refs.add(r.asText());
                }
                paragraphs.add(new ExplainParagraph(item.path("kind").asText(), item.path("text").asText(), List.copyOf(refs)));
            }
            return ApiResponse.success(new ExplainResponse(
                    true, "SUCCEEDED", maas.model(), List.copyOf(paragraphs),
                    "已基于确认后的规则事实生成 AI 解读（仅解释已有数据，不构成投资建议）。"
            ), TraceIds.normalize(trace));
        } catch (BusinessException biz) {
            String st = switch (biz.code()) {
                case "AI_OUTPUT_INVALID" -> "INVALID_OUTPUT";
                case "AI_RATE_LIMITED" -> "RATE_LIMITED";
                case "AI_AUTH_DENIED", "AI_SERVICE_FROZEN" -> "AUTH_DENIED";
                case "AI_TIMEOUT" -> "TIMEOUT";
                default -> "UNAVAILABLE";
            };
            String msg = switch (st) {
                case "INVALID_OUTPUT" -> "AI 解读未通过数字一致性校验，已保留上方确定性规则事实摘要。";
                case "RATE_LIMITED" -> "AI 模型调用过于频繁，请稍后重试；已保留上方确定性规则事实摘要。";
                case "AUTH_DENIED" -> "外部 AI 鉴权或额度受限，请联系管理员核对配置；已保留上方确定性规则事实摘要。";
                case "TIMEOUT" -> "外部 AI 响应超时，已保留上方确定性规则事实摘要。";
                default -> "AI 服务暂不可用，已保留上方确定性规则事实摘要。";
            };
            log.warn("Strategy AI explanation fallback code={}", biz.code());
            return ApiResponse.success(new ExplainResponse(true, st, maas.model(), List.of(), msg), TraceIds.normalize(trace));
        } catch (RuntimeException err) {
            log.warn("Strategy AI explanation error: {}", err.getClass().getSimpleName());
            return ApiResponse.success(new ExplainResponse(
                    true, "UNAVAILABLE", maas.model(), List.of(),
                    "AI 服务暂不可用，已保留上方确定性规则事实摘要。"
            ), TraceIds.normalize(trace));
        }
    }

    private static BigDecimal parseDec(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return new BigDecimal(s.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
