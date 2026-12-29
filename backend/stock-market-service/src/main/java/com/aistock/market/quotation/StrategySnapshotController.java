package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 内部只读策略快照接口：由 CandidateRequestFilter 统一进行 X-Service-Token 鉴权。 */
@RestController
public class StrategySnapshotController {
    public record BatchRequest(List<String> instrumentIds, String asOfDate) {}
    public record BatchResponse(String asOfDate, Map<String, StrategySnapshotService.Snapshot> items) {}

    private final StrategySnapshotService service;

    public StrategySnapshotController(StrategySnapshotService service) {
        this.service = service;
    }

    @PostMapping("/internal/v1/market/strategy-snapshots/batch")
    public ApiResponse<BatchResponse> batch(
            @RequestBody BatchRequest body,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (body == null || body.instrumentIds() == null || body.instrumentIds().isEmpty() || body.instrumentIds().size() > 100) {
            throw new BusinessException("VALIDATION_FAILED", "instrumentIds 需为 1 至 100 只沪深 A 股", HttpStatus.BAD_REQUEST);
        }
        var clean = body.instrumentIds().stream()
                .filter(id -> id != null && id.matches("(SH|SZ)[0-9]{6}"))
                .distinct()
                .toList();
        LocalDate asOf = (body.asOfDate() == null || body.asOfDate().isBlank()) ? null : LocalDate.parse(body.asOfDate().trim());
        var items = service.batchSnapshots(clean, asOf);
        return ApiResponse.success(new BatchResponse(asOf == null ? null : asOf.toString(), items), TraceIds.normalize(trace));
    }

    @GetMapping("/internal/v1/market/strategy-snapshots/series")
    public ApiResponse<StrategySnapshotService.SeriesResult> series(
            @RequestParam String instrumentId,
            @RequestParam String from,
            @RequestParam String to,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        String id = instrumentId == null ? "" : instrumentId.trim().toUpperCase();
        if (!id.matches("(SH|SZ)[0-9]{6}")) {
            throw new BusinessException("VALIDATION_FAILED", "仅支持沪深 A 股代码", HttpStatus.BAD_REQUEST);
        }
        LocalDate fromDate = LocalDate.parse(from.trim());
        LocalDate toDate = LocalDate.parse(to.trim());
        if (fromDate.isAfter(toDate) || fromDate.isBefore(LocalDate.of(1990, 1, 1))) {
            throw new BusinessException("VALIDATION_FAILED", "日期区间无效", HttpStatus.BAD_REQUEST);
        }
        return ApiResponse.success(service.loadSeries(id, fromDate, toDate), TraceIds.normalize(trace));
    }

    @GetMapping("/internal/v1/market/effective-quote")
    public ApiResponse<StrategySnapshotService.EffectiveQuote> effectiveQuote(
            @RequestParam String instrumentId,
            @RequestParam(required = false) String asOfDate,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        String id = instrumentId == null ? "" : instrumentId.trim().toUpperCase();
        if (!id.matches("(SH|SZ)[0-9]{6}")) {
            throw new BusinessException("VALIDATION_FAILED", "仅支持沪深 A 股代码", HttpStatus.BAD_REQUEST);
        }
        LocalDate asOf = (asOfDate == null || asOfDate.isBlank()) ? null : LocalDate.parse(asOfDate.trim());
        return ApiResponse.success(service.effectiveQuote(id, asOf), TraceIds.normalize(trace));
    }
}
