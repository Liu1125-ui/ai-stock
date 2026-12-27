package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 涨幅动量观察池、二期历史复盘与内部批量信号查询接口（均只读客观行情，不接触用户隐私）。 */
@RestController
public class MomentumSignalsController {
    private static final BigDecimal WAN = new BigDecimal("10000");

    public record BatchRequest(List<String> instrumentIds) {}

    public record PublicResponse(
            String state,
            String version,
            String basisNote,
            String stRuleNote,
            String tradeDate,
            String finishedAt,
            int scanned,
            int participated,
            int excluded,
            Map<String, Integer> excludeReasons,
            int minAmountWan,
            boolean excludeSt,
            String sortBy,
            List<MomentumSignals.StockSignal> steady,
            List<MomentumSignals.StockSignal> overheated
    ) {}

    public record BatchResponse(
            String state,
            String tradeDate,
            String basisNote,
            Map<String, MomentumSignals.StockSignal> items
    ) {}

    private final MomentumSnapshotService service;
    private final String internalToken;

    public MomentumSignalsController(
            MomentumSnapshotService service,
            @Value("${aistock.internal.token:}") String internalToken) {
        this.service = service;
        this.internalToken = internalToken == null ? "" : internalToken;
    }

    @GetMapping("/api/v1/instruments/momentum-signals")
    public ApiResponse<PublicResponse> list(
            @RequestParam(required = false) String board,
            @RequestParam(defaultValue = "true") boolean excludeSt,
            @RequestParam(defaultValue = "5000") int minAmountWan,
            @RequestParam(defaultValue = "score") String sortBy,
            @RequestParam(defaultValue = "20") int limit,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        int safeMinWan = Math.max(0, Math.min(minAmountWan, 1_000_000));
        int safeLimit = Math.max(1, Math.min(limit, 50));
        BigDecimal minYuan = BigDecimal.valueOf(safeMinWan).multiply(WAN);
        var state = service.current();
        var report = state.report();
        if (report == null) {
            return ApiResponse.success(new PublicResponse(
                    state.state(), MomentumSignals.VERSION, MomentumSignals.BASIS_NOTE, MomentumSignals.ST_NOTE,
                    null, null, 0, 0, 0, Map.of(), safeMinWan, excludeSt, sortBy, List.of(), List.of()
            ), TraceIds.normalize(trace));
        }
        var steady = MomentumSignals.filterAndSort(
                report, MomentumSignals.TIER_STEADY, board, excludeSt, minYuan, sortBy, safeLimit);
        var overheated = MomentumSignals.filterAndSort(
                report, MomentumSignals.TIER_OVERHEATED, board, excludeSt, minYuan, sortBy, safeLimit);
        return ApiResponse.success(new PublicResponse(
                state.state(), report.version(), report.basisNote(), report.stRuleNote(),
                report.tradeDate(), report.finishedAt(), report.scanned(), report.participated(),
                report.excluded(), report.excludeReasons(), safeMinWan, excludeSt, sortBy, steady, overheated
        ), TraceIds.normalize(trace));
    }

    @GetMapping("/api/v1/instruments/momentum-signals/reviews")
    public ApiResponse<List<MomentumSnapshotService.SnapshotReview>> reviews(
            @RequestParam(defaultValue = "10") int limit,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        service.current();
        return ApiResponse.success(service.listReviews(limit), TraceIds.normalize(trace));
    }

    @PostMapping("/internal/v1/market/momentum-signals/batch")
    public ApiResponse<BatchResponse> batch(
            @RequestBody BatchRequest body,
            @RequestHeader(value = "X-Service-Token", required = false) String token,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (!internalToken.isBlank() && !internalToken.equals(token)) {
            throw new BusinessException("ACCESS_DENIED", "内部服务令牌无效", HttpStatus.FORBIDDEN);
        }
        if (body == null || body.instrumentIds() == null) {
            throw new BusinessException("VALIDATION_FAILED", "instrumentIds 不能为空", HttpStatus.BAD_REQUEST);
        }
        if (body.instrumentIds().size() > 100) {
            throw new BusinessException("VALIDATION_FAILED", "单批最多查询 100 只证券", HttpStatus.BAD_REQUEST);
        }
        var unique = body.instrumentIds().stream()
                .filter(id -> id != null && id.matches("(SH|SZ)[0-9]{6}"))
                .distinct()
                .toList();
        var items = service.batch(unique);
        var state = service.current();
        return ApiResponse.success(new BatchResponse(
                state.state(),
                state.report() == null ? null : state.report().tradeDate(),
                MomentumSignals.BASIS_NOTE,
                items
        ), TraceIds.normalize(trace));
    }
}
