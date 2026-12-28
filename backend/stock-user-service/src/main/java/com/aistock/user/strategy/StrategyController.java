package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 策略中心公共用户接口（本人会话隔离、严格 JSON、大小上限）。 */
@RestController
@RequestMapping("/api/v1/users/me")
public class StrategyController {
    private static final int MAX_BODY_BYTES = 16384;

    private final StrategyService strategies;
    private final StrategyEvaluationService evaluation;
    private final StrategyReviewSnapshotService reviewSnapshots;
    private final ObjectMapper json;

    public StrategyController(
            StrategyService strategies,
            StrategyEvaluationService evaluation,
            ObjectMapper mapper) {
        this(strategies, evaluation, null, mapper);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public StrategyController(
            StrategyService strategies,
            StrategyEvaluationService evaluation,
            @org.springframework.lang.Nullable StrategyReviewSnapshotService reviewSnapshots,
            ObjectMapper mapper) {
        this.strategies = strategies;
        this.evaluation = evaluation;
        this.reviewSnapshots = reviewSnapshots;
        this.json = mapper.copy()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public record StatusChangeBody(String status, long expectedRevision) {}
    public record ReadStateBody(String readState) {}
    public record ExplainBody(
            String targetType, String targetId, boolean consent,
            String snapshotId, Integer revisionNo, String idempotencyKey) {
        public ExplainBody(String targetType, String targetId, boolean consent) {
            this(targetType, targetId, consent, null, null, null);
        }
    }
    public record GenerateSnapshotBody(String strategyId, LocalDate reviewDate, String revisionReason) {}

    @GetMapping("/strategies")
    public ApiResponse<List<StrategySummary>> list(Authentication auth, HttpServletRequest req) {
        return ok(strategies.listStrategies(owner(auth).userId()), req);
    }

    @GetMapping("/strategies/{strategyId}")
    public ApiResponse<StrategySummary> get(Authentication auth, @PathVariable String strategyId, HttpServletRequest req) {
        requireUuid(strategyId);
        return ok(strategies.getStrategy(owner(auth).userId(), strategyId), req);
    }

    @PostMapping("/strategies")
    public ApiResponse<StrategySummary> create(Authentication auth, HttpServletRequest req) {
        var input = readBody(req, StrategyService.StrategyWriteInput.class);
        return ok(strategies.create(owner(auth).userId(), input), req);
    }

    @PutMapping("/strategies/{strategyId}")
    public ApiResponse<StrategySummary> update(Authentication auth, @PathVariable String strategyId, HttpServletRequest req) {
        requireUuid(strategyId);
        var input = readBody(req, StrategyService.StrategyWriteInput.class);
        return ok(strategies.update(owner(auth).userId(), strategyId, input), req);
    }

    @PostMapping("/strategies/{strategyId}/copy")
    public ApiResponse<StrategySummary> copy(Authentication auth, @PathVariable String strategyId, HttpServletRequest req) {
        requireUuid(strategyId);
        return ok(strategies.copy(owner(auth).userId(), strategyId), req);
    }

    @PostMapping("/strategies/{strategyId}/status")
    public ApiResponse<StrategySummary> status(Authentication auth, @PathVariable String strategyId, HttpServletRequest req) {
        requireUuid(strategyId);
        var body = readBody(req, StatusChangeBody.class);
        return ok(strategies.changeStatus(owner(auth).userId(), strategyId, body.status(), body.expectedRevision()), req);
    }

    @PostMapping("/strategies/evaluate")
    public ApiResponse<EvalBatchView> evaluateNow(Authentication auth, HttpServletRequest req) {
        Identity who = owner(auth);
        return ok(evaluation.runBatch("USER_MANUAL", null, who.userId()), req);
    }

    @GetMapping("/strategy-signals")
    public ApiResponse<List<SignalView>> signals(
            Authentication auth,
            @RequestParam(required = false) String instrumentId,
            @RequestParam(required = false) String strategyId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit,
            HttpServletRequest req) {
        return ok(strategies.listSignals(owner(auth).userId(), instrumentId, strategyId, status, limit), req);
    }

    @PostMapping("/strategy-signals/{signalId}/read-state")
    public ApiResponse<SignalView> markSignal(Authentication auth, @PathVariable String signalId, HttpServletRequest req) {
        requireUuid(signalId);
        var body = readBody(req, ReadStateBody.class);
        return ok(strategies.updateSignalReadState(owner(auth).userId(), signalId, body.readState()), req);
    }

    @PostMapping("/strategy-signals/{signalId}/retry-email")
    public ApiResponse<SignalView> retryEmail(Authentication auth, @PathVariable String signalId, HttpServletRequest req) {
        requireUuid(signalId);
        return ok(strategies.retrySignalEmail(owner(auth).userId(), signalId), req);
    }

    @PostMapping("/strategy-signals/{signalId}/order-draft")
    public ApiResponse<StrategyService.DraftOrderSuggestion> orderDraft(
            Authentication auth, @PathVariable String signalId, HttpServletRequest req) {
        requireUuid(signalId);
        return ok(strategies.buildDraftFromSignal(owner(auth).userId(), signalId), req);
    }

    @GetMapping("/strategy-plans")
    public ApiResponse<List<PlanProgressView>> plans(
            Authentication auth, @RequestParam(required = false) String strategyId, HttpServletRequest req) {
        return ok(strategies.listPlans(owner(auth).userId(), strategyId), req);
    }

    @GetMapping("/strategy-executions")
    public ApiResponse<List<ExecutionView>> executions(
            Authentication auth, @RequestParam(required = false) String strategyId, HttpServletRequest req) {
        return ok(strategies.listExecutions(owner(auth).userId(), strategyId), req);
    }

    @PostMapping("/strategy-executions")
    public ApiResponse<ExecutionView> linkExecution(Authentication auth, HttpServletRequest req) {
        var input = readBody(req, StrategyService.ExecutionLinkInput.class);
        return ok(strategies.linkExecution(owner(auth).userId(), input), req);
    }

    @GetMapping("/strategy-reviews")
    public ApiResponse<List<ThesisReviewView>> reviews(
            Authentication auth, @RequestParam String strategyId, HttpServletRequest req) {
        requireUuid(strategyId);
        return ok(strategies.listThesisReviews(owner(auth).userId(), strategyId), req);
    }

    @PostMapping("/strategy-reviews")
    public ApiResponse<ThesisReviewView> createReview(Authentication auth, HttpServletRequest req) {
        var input = readBody(req, StrategyService.ThesisReviewInput.class);
        return ok(strategies.addThesisReview(owner(auth).userId(), input), req);
    }

    @GetMapping("/strategies/{strategyId}/stats")
    public ApiResponse<StrategyStatsView> stats(Authentication auth, @PathVariable String strategyId, HttpServletRequest req) {
        requireUuid(strategyId);
        return ok(strategies.computeStats(owner(auth).userId(), strategyId), req);
    }

    @PostMapping("/strategy-explanations")
    public ApiResponse<StrategyService.ExplanationPreview> explain(Authentication auth, HttpServletRequest req) {
        var body = readBody(req, ExplainBody.class);
        UUID uid = owner(auth).userId();
        if ("REVIEW_SNAPSHOT".equals(body.targetType())) {
            String snapId = (body.snapshotId() != null && !body.snapshotId().isBlank())
                    ? body.snapshotId().trim() : body.targetId();
            if (snapId == null || snapId.isBlank()) {
                throw new BusinessException("VALIDATION_FAILED", "历史复盘解释必须指定快照编号 snapshotId", HttpStatus.BAD_REQUEST);
            }
            requireUuid(snapId);
            if (reviewSnapshots == null) {
                throw new BusinessException("SERVICE_UNAVAILABLE", "复盘快照解释服务暂不可用", HttpStatus.SERVICE_UNAVAILABLE);
            }
            var bound = reviewSnapshots.explainSnapshot(uid, snapId, body.revisionNo(), body.consent(), body.idempotencyKey());
            return ok(new StrategyService.ExplanationPreview(
                    "REVIEW_SNAPSHOT", bound.snapshotId(), bound.factSummary(),
                    !"NOT_CONFIGURED".equals(bound.status()),
                    "AWAITING_CONSENT".equals(bound.status()),
                    bound.message(), bound.status(), bound.modelVersion(), bound.paragraphs(),
                    bound.explanationId(), bound.snapshotId(), bound.revisionNo(),
                    bound.hasNewerSnapshot(), bound.latestRevisionNo(), bound.promptVersion()), req);
        }
        requireUuid(body.targetId());
        return ok(strategies.buildExplanationPreview(uid, body.targetType(), body.targetId(), body.consent()), req);
    }

    @GetMapping("/strategy-review-snapshots")
    public ApiResponse<List<StrategyReviewSnapshotService.ReviewSnapshotView>> listReviewSnapshots(
            Authentication auth,
            @RequestParam(required = false) String strategyId,
            @RequestParam(required = false) String reviewDate,
            HttpServletRequest req) {
        if (strategyId != null && !strategyId.isBlank()) requireUuid(strategyId);
        LocalDate parsedDate = null;
        if (reviewDate != null && !reviewDate.isBlank()) {
            try { parsedDate = LocalDate.parse(reviewDate.trim()); }
            catch (RuntimeException e) { throw new BusinessException("VALIDATION_FAILED", "复盘日期格式不正确", HttpStatus.BAD_REQUEST); }
        }
        if (reviewSnapshots == null) return ok(List.of(), req);
        return ok(reviewSnapshots.listSnapshots(owner(auth).userId(), strategyId, parsedDate), req);
    }

    @PostMapping("/strategy-review-snapshots/generate")
    public ApiResponse<StrategyReviewSnapshotService.ReviewSnapshotView> generateReviewSnapshot(
            Authentication auth, HttpServletRequest req) {
        UUID uid = owner(auth).userId();
        var body = readBody(req, GenerateSnapshotBody.class);
        requireUuid(body.strategyId());
        if (reviewSnapshots == null) {
            throw new BusinessException("SERVICE_UNAVAILABLE", "复盘快照服务暂不可用", HttpStatus.SERVICE_UNAVAILABLE);
        }
        var inputs = strategies.prepareSnapshotInputs(uid, body.strategyId(), body.reviewDate());
        return ok(reviewSnapshots.generateSnapshot(
                uid, body.strategyId(), body.reviewDate(),
                inputs.marketVersionId(), inputs.closePriceFenByStock(),
                inputs.settlementPending(), body.revisionReason()), req);
    }

    @GetMapping("/strategy-review-snapshots/{snapshotId}")
    public ApiResponse<StrategyReviewSnapshotService.ReviewSnapshotView> getReviewSnapshot(
            Authentication auth, @PathVariable String snapshotId, HttpServletRequest req) {
        requireUuid(snapshotId);
        if (reviewSnapshots == null) {
            throw new BusinessException("RESOURCE_NOT_FOUND", "复盘快照不存在", HttpStatus.NOT_FOUND);
        }
        return ok(reviewSnapshots.getSnapshot(owner(auth).userId(), snapshotId), req);
    }

    @GetMapping("/strategy-review-snapshots/{snapshotId}/explanations")
    public ApiResponse<List<StrategyReviewSnapshotService.BoundExplanationView>> listSnapshotExplanations(
            Authentication auth, @PathVariable String snapshotId, HttpServletRequest req) {
        requireUuid(snapshotId);
        if (reviewSnapshots == null) return ok(List.of(), req);
        return ok(reviewSnapshots.listExplanations(owner(auth).userId(), snapshotId), req);
    }

    @GetMapping("/strategy-capabilities")
    public ApiResponse<ValuationCapabilityView> capabilities(Authentication auth, HttpServletRequest req) {
        owner(auth);
        return ok(strategies.valuationCapability(), req);
    }

    @GetMapping("/strategy-quotes")
    public ApiResponse<StrategyService.EffectiveQuoteView> effectiveQuote(
            Authentication auth, @RequestParam String instrumentId, HttpServletRequest req) {
        owner(auth);
        return ok(strategies.fetchEffectiveQuote(instrumentId), req);
    }

    @GetMapping("/strategy-batches")
    public ApiResponse<List<EvalBatchView>> batches(
            Authentication auth, @RequestParam(defaultValue = "20") int limit, HttpServletRequest req) {
        return ok(evaluation.listBatchesForUser(owner(auth).userId(), limit), req);
    }

    private <T> T readBody(HttpServletRequest req, Class<T> type) {
        try {
            byte[] bytes = req.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new BusinessException("PAYLOAD_TOO_LARGE", "请求体超过大小限制", HttpStatus.PAYLOAD_TOO_LARGE);
            }
            if (bytes.length == 0 || new String(bytes, StandardCharsets.UTF_8).trim().isEmpty()) {
                throw malformed();
            }
            return json.readValue(bytes, type);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw malformed();
        }
    }

    private static void requireUuid(String id) {
        try {
            UUID.fromString(id);
        } catch (Exception e) {
            throw new BusinessException("VALIDATION_FAILED", "编号格式不正确", HttpStatus.BAD_REQUEST);
        }
    }

    private static Identity owner(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Identity id)) {
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        }
        return id;
    }

    private static BusinessException malformed() {
        return new BusinessException("VALIDATION_FAILED", "策略请求格式不正确", HttpStatus.BAD_REQUEST);
    }

    private static <T> ApiResponse<T> ok(T data, HttpServletRequest req) {
        return ApiResponse.success(data, TraceIds.normalize(req.getHeader("X-Trace-Id")));
    }
}
