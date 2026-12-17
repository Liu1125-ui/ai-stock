package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name="stock-market-service",contextId="simulationIndexDailyClient",url="${aistock.market.url:}")
public interface IndexDailyClient {
 record Point(String date,String close){}
 record IndexDaily(String indexId,String state,String source,List<Point> points){}
 @GetMapping("/internal/v1/market/index-daily")
 ApiResponse<IndexDaily> indexDaily(@RequestParam("indexId")String indexId,@RequestParam("from")String from,@RequestParam("to")String to,@RequestHeader("X-Service-Token")String token);
}
