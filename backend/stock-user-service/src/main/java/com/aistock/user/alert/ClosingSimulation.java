package com.aistock.user.alert;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内部只读接口（G 批 34）：GET /internal/v1/users/{owner}/closing-simulation?day=YYYY-MM-DD。
 * 仅供通知服务收盘复盘调用；由 AlertAccountTokenFilter 校验内部服务令牌，不加入公网网关，不写库。
 */
@RestController
public class ClosingSimulation {
 private final ClosingSimulationService service;
 public ClosingSimulation(ClosingSimulationService service) { this.service = service; }

 @GetMapping("/internal/v1/users/{owner}/closing-simulation")
 public ResponseEntity<?> snapshot(@PathVariable String owner, HttpServletRequest request) {
  var trace = TraceIds.normalize(request.getHeader("X-Trace-Id"));
  if (owner == null || !owner.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))
   return failure(400, "VALIDATION_FAILED", "模拟账户或日期参数无效", trace);
  var params = request.getParameterMap();
  var day = params.get("day");
  if (params.size() != 1 || day == null || day.length != 1 || !day[0].matches("\\d{4}-\\d{2}-\\d{2}"))
   return failure(400, "VALIDATION_FAILED", "模拟账户或日期参数无效", trace);
  LocalDate date;
  try {
   date = LocalDate.parse(day[0]);
  } catch (RuntimeException invalid) {
   return failure(400, "VALIDATION_FAILED", "模拟账户或日期参数无效", trace);
  }
  try {
   return ResponseEntity.ok().cacheControl(CacheControl.noStore())
       .body(ApiResponse.success(service.snapshot(owner.toLowerCase(Locale.ROOT), date), trace));
  } catch (DataAccessException unavailable) {
   // 数据库不可用时返回 503，避免把读取失败误报成“未开通模拟账户”。
   return failure(503, "CLOSING_SIMULATION_UNAVAILABLE", "模拟账本暂不可用", trace);
  }
 }

 private static ResponseEntity<?> failure(int status, String code, String message, String trace) {
  return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(ApiResponse.failure(code, message, trace));
 }
}
