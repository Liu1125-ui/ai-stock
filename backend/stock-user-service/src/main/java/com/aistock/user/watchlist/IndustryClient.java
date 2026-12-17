package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

/** 行情服务内部只读“当前行业分类映射”客户端：服务令牌鉴权，不推断归属、不重算历史成分。 */
@FeignClient(name="stock-market-service",contextId="portfolioIndustryClient",url="${aistock.market.url:}")
public interface IndustryClient {
 record Item(String instrumentId,String industry){}
 record Snapshot(String snapshotDate,String standard,List<Item> items){}
 @GetMapping("/internal/v1/market/industry")
 ApiResponse<Snapshot> industry(@RequestParam("ids")String ids,@RequestHeader("X-Service-Token")String token);
}
