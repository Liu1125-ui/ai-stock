package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
public class RawDailyController {
 private final RawDailyService service;
 public RawDailyController(RawDailyService service){this.service=service;}
 @GetMapping("/internal/v1/market/raw-daily")
 public ApiResponse<RawDailyService.RawDaily> raw(@RequestParam(required=false)String instrumentId,@RequestParam(required=false)String from,@RequestParam(required=false)String to,
      HttpServletRequest request,@RequestHeader(value="X-Trace-Id",required=false)String trace){
  if(!request.getParameterMap().keySet().equals(Set.of("instrumentId","from","to"))
      ||request.getParameterMap().values().stream().anyMatch(values->values.length!=1))
   throw new BusinessException("VALIDATION_FAILED","raw-daily 查询参数必须为 instrumentId、from、to",HttpStatus.BAD_REQUEST);
  LocalDate start,end;
  try{start=LocalDate.parse(from);end=LocalDate.parse(to);}catch(RuntimeException error){
   throw new BusinessException("VALIDATION_FAILED","请输入有效的起止日期",HttpStatus.BAD_REQUEST);
  }
  return ApiResponse.success(service.rawDaily(instrumentId,start,end),TraceIds.normalize(trace));
 }
}
