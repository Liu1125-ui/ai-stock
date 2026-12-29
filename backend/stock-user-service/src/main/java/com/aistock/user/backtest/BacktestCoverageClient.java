package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;

import com.aistock.common.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/** 回测覆盖披露只读查询：经内部服务令牌读取行情库上市/退市/行业覆盖与数据版本区间。 */
@FeignClient(name="stock-market-service",contextId="backtestCoverageClient",url="${aistock.market.url:}")
public interface BacktestCoverageClient {
    @GetMapping("/internal/v1/market/backtest-coverage")
    ApiResponse<BacktestCoverage> coverage(@RequestParam("instrumentId")String instrumentId,
                                           @RequestParam("from")String from,@RequestParam("to")String to,
                                           @RequestParam("dataVersionId")String dataVersionId,
                                           @RequestHeader("X-Service-Token")String token);
}
