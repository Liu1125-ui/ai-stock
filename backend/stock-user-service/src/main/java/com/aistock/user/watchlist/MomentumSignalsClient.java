package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/** 行情服务内部批量客观动量/转弱信号接口（服务令牌，不传用户持仓或成本）。 */
@FeignClient(name = "stock-market-service", contextId = "momentumSignalsClient", url = "${aistock.market.url:}")
public interface MomentumSignalsClient {
    record BatchRequest(List<String> instrumentIds) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StockSignal(
            String instrumentId,
            String name,
            String board,
            boolean stCurrentName,
            String tradeDate,
            boolean participated,
            String excludeReason,
            String close,
            String ret1d,
            String ret5d,
            String ret10d,
            String ret20d,
            String ret60d,
            String avgAmount5Yuan,
            String volRatio5v20,
            String ma5,
            String ma10,
            String ma20,
            String ma60,
            String dif,
            String dea,
            String macd,
            String rsi14,
            String highClose20,
            String highClose60,
            String drawdown20Pct,
            String drawdown60Pct,
            boolean abnormalJump,
            String recentJumpDate,
            Integer momentumScore,
            String tier,
            List<String> positiveTags,
            List<String> riskTags,
            List<String> weakTags
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BatchResponse(
            String state,
            String tradeDate,
            String basisNote,
            Map<String, StockSignal> items
    ) {}

    @PostMapping("/internal/v1/market/momentum-signals/batch")
    ApiResponse<BatchResponse> batch(
            @RequestBody BatchRequest body,
            @RequestHeader("X-Service-Token") String token);
}
