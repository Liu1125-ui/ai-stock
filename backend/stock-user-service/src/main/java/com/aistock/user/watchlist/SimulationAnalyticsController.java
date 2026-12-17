package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
public class SimulationAnalyticsController {
 private final SimulationMarketHistoryService history;
 public SimulationAnalyticsController(SimulationMarketHistoryService history){this.history=history;}
 @GetMapping("/simulation-market-history")
 public ApiResponse<?> marketHistory(Authentication auth,HttpServletRequest request){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity))
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  if(!request.getParameterMap().isEmpty())throw new BusinessException("VALIDATION_FAILED","模拟账本复盘请求格式不正确",HttpStatus.BAD_REQUEST);
  return ApiResponse.success(history.history(auth),TraceIds.normalize(request.getHeader("X-Trace-Id")));
 }
}
