package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name="stock-market-service",contextId="simulationRawDailyClient",url="${aistock.market.url:}")
public interface RawDailyClient {
 record Bar(String date,String open,String high,String low,String close,int tradeStatus){}
 record RawDaily(String instrumentId,String state,String versionId,List<Bar> bars){}
 @GetMapping("/internal/v1/market/raw-daily")
 ApiResponse<RawDaily> rawDaily(@RequestParam("instrumentId")String instrumentId,@RequestParam("from")String from,@RequestParam("to")String to,@RequestHeader("X-Service-Token")String token);
}
