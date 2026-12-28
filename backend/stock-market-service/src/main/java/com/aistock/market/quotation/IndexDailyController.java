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
public class IndexDailyController {
 private final IndexDailyService service;
 public IndexDailyController(IndexDailyService service){this.service=service;}
 @GetMapping("/internal/v1/market/index-daily")
 public ApiResponse<IndexDailyService.IndexDaily> raw(@RequestParam(required=false)String indexId,@RequestParam(required=false)String from,@RequestParam(required=false)String to,
      HttpServletRequest request,@RequestHeader(value="X-Trace-Id",required=false)String trace){
  if(!request.getParameterMap().keySet().equals(Set.of("indexId","from","to"))
      ||request.getParameterMap().values().stream().anyMatch(values->values.length!=1))
   throw new BusinessException("VALIDATION_FAILED","index-daily 查询参数必须为 indexId、from、to",HttpStatus.BAD_REQUEST);
  LocalDate start,end;
  try{start=LocalDate.parse(from);end=LocalDate.parse(to);}catch(RuntimeException error){
   throw new BusinessException("VALIDATION_FAILED","请输入有效的起止日期",HttpStatus.BAD_REQUEST);
  }
  return ApiResponse.success(service.indexDaily(indexId,start,end),TraceIds.normalize(trace));
 }
}
