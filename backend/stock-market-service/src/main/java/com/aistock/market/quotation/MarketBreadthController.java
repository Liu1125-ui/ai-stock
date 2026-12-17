package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/instruments")
public class MarketBreadthController {
    private final MarketBreadthService service;

    public MarketBreadthController(MarketBreadthService service) {
        this.service = service;
    }

    @GetMapping("/market-sentiment")
    public ApiResponse<?> sentiment(@RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(service.sentiment(), TraceIds.normalize(trace));
    }

    @GetMapping("/market-ranking")
    public ApiResponse<?> ranking(@RequestParam(defaultValue = "GAIN") String type,
                                  @RequestParam(defaultValue = "1") int page,
                                  @RequestParam(defaultValue = "20") int size,
                                  @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(service.ranking(type, page, size), TraceIds.normalize(trace));
    }
}
