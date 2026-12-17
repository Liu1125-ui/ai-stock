package com.aistock.market;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/instruments")
public class MarketInstrumentController {
    private final InstrumentRepository repository;
    private final String serviceToken;

    public MarketInstrumentController(InstrumentRepository repository,
            @Value("${aistock.internal.token:}") String serviceToken) {
        this.repository = repository;
        this.serviceToken = serviceToken;
    }

    @GetMapping("/{instrumentId}")
    public ApiResponse<InstrumentView> get(@PathVariable String instrumentId,
            @RequestHeader(value = "X-Service-Token", required = false) String suppliedToken,
            @RequestHeader(value = "X-Trace-Id", required = false) String suppliedTraceId) {
        requireServiceToken(suppliedToken);
        var instrument = repository.findById(instrumentId)
                .orElseThrow(() -> new BusinessException("INSTRUMENT_NOT_FOUND", "证券不存在", HttpStatus.NOT_FOUND));
        return ApiResponse.success(instrument, TraceIds.normalize(suppliedTraceId));
    }

    @GetMapping("/missing-daily")
    public ApiResponse<List<String>> missingDaily(
            @RequestParam(defaultValue = "") String after,
            @RequestParam(defaultValue = "6") int limit,
            @RequestHeader(value = "X-Service-Token", required = false) String suppliedToken,
            @RequestHeader(value = "X-Trace-Id", required = false) String suppliedTraceId) {
        requireServiceToken(suppliedToken);
        validatePage(after, limit);
        return ApiResponse.success(repository.missingDaily(after, limit), TraceIds.normalize(suppliedTraceId));
    }

    @GetMapping("/daily-due")
    public ApiResponse<List<String>> dueDaily(
            @RequestParam(defaultValue = "") String after,
            @RequestParam(defaultValue = "6") int limit,
            @RequestParam LocalDate through,
            @RequestHeader(value = "X-Service-Token", required = false) String suppliedToken,
            @RequestHeader(value = "X-Trace-Id", required = false) String suppliedTraceId) {
        requireServiceToken(suppliedToken);
        validatePage(after, limit);
        if (through == null || through.isBefore(LocalDate.of(1990, 1, 1))
                || through.isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))) {
            throw new BusinessException("VALIDATION_FAILED", "无效的行情截止日期", HttpStatus.BAD_REQUEST);
        }
        return ApiResponse.success(repository.dueDaily(after, limit, through), TraceIds.normalize(suppliedTraceId));
    }

    private void validatePage(String after, int limit) {
        if ((!after.isEmpty() && !after.matches("(SH|SZ)[0-9]{6}")) || limit < 1 || limit > 100) {
            throw new BusinessException("VALIDATION_FAILED", "无效的证券目录分页条件", HttpStatus.BAD_REQUEST);
        }
    }

    private void requireServiceToken(String suppliedToken) {
        if (serviceToken.isBlank()) {
            throw new BusinessException("INTERNAL_AUTH_NOT_CONFIGURED", "内部服务认证未配置", HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (suppliedToken == null || !MessageDigest.isEqual(
                serviceToken.getBytes(StandardCharsets.UTF_8), suppliedToken.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException("INTERNAL_AUTH_REQUIRED", "缺少有效服务身份", HttpStatus.UNAUTHORIZED);
        }
    }
}
