package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 本人持仓 / 模拟持仓 / 自选股的客观转弱与止盈止损观察接口。 */
@RestController
public class PositionSignalsController {
    private final PositionSignalsService service;

    public PositionSignalsController(PositionSignalsService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/users/me/position-signals")
    public ApiResponse<PositionSignalsService.Response> list(
            Authentication auth,
            @RequestParam(defaultValue = "REAL") String source,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(service.evaluate(auth, source), TraceIds.normalize(trace));
    }
}
