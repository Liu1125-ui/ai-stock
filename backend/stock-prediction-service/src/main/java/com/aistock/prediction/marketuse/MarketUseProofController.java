package com.aistock.prediction.marketuse;
import com.aistock.common.*;import jakarta.servlet.http.HttpServletRequest;import java.util.*;import org.springframework.util.MultiValueMap;import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/internal/v1/market-version-use-proofs")
public final class MarketUseProofController {
 private final MarketUseOwnerService owner;public MarketUseProofController(MarketUseOwnerService owner){this.owner=owner;}
 @GetMapping("/{purpose}/{operation}") public ApiResponse<?> proof(@PathVariable String purpose,@PathVariable UUID operation,@RequestParam MultiValueMap<String,String> query,HttpServletRequest request){if(!query.keySet().equals(Set.of("generation"))||query.get("generation").size()!=1)throw com.aistock.common.marketlifecycle.MarketLifecycleContract.invalid();return ApiResponse.success(owner.proof(purpose,operation,query.getFirst("generation")),TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
