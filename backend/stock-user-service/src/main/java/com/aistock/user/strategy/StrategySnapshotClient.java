package com.aistock.user.strategy;

import com.aistock.common.ApiResponse;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/** 调用行情服务策略快照接口（含前一日指标、不含当日 20 日高低价与带成交量日线序列）。 */
@FeignClient(name = "stock-market-service", contextId = "strategySnapshotClient", url = "${aistock.market.url:}")
public interface StrategySnapshotClient {
    record BatchRequest(List<String> instrumentIds, String asOfDate) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Snapshot(
            String instrumentId,
            String tradeDate,
            String dataVersionId,
            boolean suspended,
            boolean staleDate,
            boolean abnormalJump,
            String close,
            String prevClose,
            String ma5,
            String prevMa5,
            String ma20,
            String prevMa20,
            String ma60,
            String dif,
            String prevDif,
            String dea,
            String prevDea,
            String macd,
            String rsi14,
            String prevRsi14,
            String volRatio5v20,
            String ret1dPct,
            String drawdown20Pct,
            String highClose20ExclToday,
            String lowClose20ExclToday,
            Integer consecutiveDownDays
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BatchResponse(String asOfDate, Map<String, Snapshot> items) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SeriesBar(
            String date,
            String open,
            String high,
            String low,
            String close,
            String volumeShares,
            String amountYuan,
            int tradeStatus
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SeriesResult(String instrumentId, String state, String versionId, List<SeriesBar> bars) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EffectiveQuote(
            String instrumentId,
            String state,
            String tradeDate,
            String close,
            String open,
            String high,
            String low,
            String prevClose,
            String provider,
            String versionId,
            boolean suspended,
            boolean staleDate,
            String lastTradableDate,
            String lastTradableClose
    ) {}

    @PostMapping("/internal/v1/market/strategy-snapshots/batch")
    ApiResponse<BatchResponse> batch(
            @RequestBody BatchRequest body,
            @RequestHeader("X-Service-Token") String token);

    @GetMapping("/internal/v1/market/strategy-snapshots/series")
    ApiResponse<SeriesResult> series(
            @RequestParam("instrumentId") String instrumentId,
            @RequestParam("from") String from,
            @RequestParam("to") String to,
            @RequestHeader("X-Service-Token") String token);

    @GetMapping("/internal/v1/market/effective-quote")
    ApiResponse<EffectiveQuote> effectiveQuote(
            @RequestParam("instrumentId") String instrumentId,
            @RequestParam(value = "asOfDate", required = false) String asOfDate,
            @RequestHeader("X-Service-Token") String token);
}
