package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/** 行情服务内部交易日历只读接口（服务令牌，不经网关）；日期/时间保持字符串，由调用方严格解析。 */
@FeignClient(name="stock-market-service",contextId="simulationMarketCalendarClient",url="${aistock.market.url:}")
public interface MarketCalendarClient {
 record Day(String date,Boolean open){}
 record Candidate(String provider,String start,String end,String fetchedAt,String sourcePayloadHash,List<Day> days){}
 record Snapshot(String versionId,Candidate candidate){}

 @GetMapping("/internal/v1/market/calendar")
 ApiResponse<Snapshot> calendar(@RequestParam("start")String start,@RequestParam("end")String end,@RequestHeader("X-Service-Token")String token);
}
