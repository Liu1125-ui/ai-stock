package com.aistock.market.refresh;
import com.aistock.common.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/internal/v1/market")
public class RefreshController {
    private final RefreshService service;
    public RefreshController(RefreshService service){this.service=service;}
    @PostMapping("/refresh") public ApiResponse<RefreshResult> refresh(@RequestBody RefreshRequest body,HttpServletRequest request){return ApiResponse.success(service.refresh(body),TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
