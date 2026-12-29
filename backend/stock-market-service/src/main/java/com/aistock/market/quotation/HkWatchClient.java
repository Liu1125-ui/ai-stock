package com.aistock.market.quotation;
import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
@FeignClient(name="stock-user-service",contextId="hkWatchClient",url="${aistock.user.url:}")
public interface HkWatchClient {
 @GetMapping("/internal/v1/users/hk-watch-codes")
 ApiResponse<List<String>> codes(@RequestHeader("X-Service-Token") String token);
}