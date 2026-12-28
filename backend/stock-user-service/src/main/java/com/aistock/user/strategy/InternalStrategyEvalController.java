package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.EvalBatchView;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 内部策略批处理入口（供调度服务在每日 21:00 行情核对后调用，服务令牌鉴权、不经网关）。 */
@RestController
public class InternalStrategyEvalController {
    private final StrategyEvaluationService evaluation;
    private final String internalToken;

    public InternalStrategyEvalController(
            StrategyEvaluationService evaluation,
            @Value("${aistock.internal.token:}") String internalToken) {
        this.evaluation = evaluation;
        this.internalToken = internalToken == null ? "" : internalToken;
    }

    @PostMapping("/internal/v1/strategies/eval-batch")
    public ApiResponse<EvalBatchView> evalBatch(
            @RequestHeader(value = "X-Service-Token", required = false) String supplied,
            @RequestParam(required = false) String date,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (internalToken.isBlank() || supplied == null
                || !MessageDigest.isEqual(
                        internalToken.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException("INTERNAL_AUTH_REQUIRED", "缺少有效服务身份", HttpStatus.UNAUTHORIZED);
        }
        LocalDate tradeDate = (date == null || date.isBlank()) ? null : LocalDate.parse(date.trim());
        return ApiResponse.success(evaluation.runBatch("SCHEDULER_2100", tradeDate, null), TraceIds.normalize(trace));
    }
}
