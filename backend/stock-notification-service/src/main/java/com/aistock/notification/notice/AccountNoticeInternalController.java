package com.aistock.notification.notice;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/v1/account-notices")
public class AccountNoticeInternalController {
 private final AccountNoticeService service;
 public AccountNoticeInternalController(AccountNoticeService service){this.service=service;}
 @PostMapping public ResponseEntity<ApiResponse<AccountNoticeRecords.CreateResult>> create(@RequestBody JsonNode body,@RequestHeader(value="X-Trace-Id",required=false)String trace){
  var result=service.create(body);
  return ResponseEntity.status(result.created()?HttpStatus.CREATED:HttpStatus.OK)
      .body(ApiResponse.success(result,TraceIds.normalize(trace)));
 }
}
