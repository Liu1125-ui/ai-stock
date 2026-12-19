package com.aistock.user.backtest;

import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/** 只读读取行情服务 CSI_300 指数日线，用作回测基准对比曲线。 */
@FeignClient(name = "stock-market-service", contextId = "backtestIndexClient", url = "${aistock.market.url:}")
public interface BacktestIndexClient {
    record Point(String date, String close) {}
    record IndexDaily(String indexId, String state, String source, List<Point> points) {}

    @GetMapping("/internal/v1/market/index-daily")
    ApiResponse<IndexDaily> indexDaily(
            @RequestParam("indexId") String indexId,
            @RequestParam("from") String from,
            @RequestParam("to") String to,
            @RequestHeader("X-Service-Token") String token);
}
