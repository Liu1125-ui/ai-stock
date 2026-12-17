package com.aistock.notification.notice;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import com.aistock.notification.alert.NotificationSecurityFilter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/messages/notices")
public class AccountNoticeController {
 private final AccountNoticeService service;
 public AccountNoticeController(AccountNoticeService service){this.service=service;}
 @GetMapping public ApiResponse<AccountNoticeRecords.Page> list(@RequestAttribute(NotificationSecurityFilter.OWNER)UUID owner,HttpServletRequest request){
  query(request,Set.of("page","size","unreadOnly"));
  String unread=request.getParameter("unreadOnly");
  if(unread!=null&&!Set.of("true","false").contains(unread))throw AccountNoticeService.invalid();
  return ok(service.list(owner,page(request,"page",1),page(request,"size",20),"true".equals(unread)),request);
 }
 @PatchMapping("/{id}/read") public ApiResponse<AccountNoticeRecords.Notice> read(@RequestAttribute(NotificationSecurityFilter.OWNER)UUID owner,@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest request){
  query(request,Set.of());
  if(body==null||!body.isObject()||!body.isEmpty())throw AccountNoticeService.invalid();
  return ok(service.read(owner,uuid(id)),request);
 }
 static void query(HttpServletRequest request,Set<String> allowed){
  for(var entry:request.getParameterMap().entrySet())if(!allowed.contains(entry.getKey())||entry.getValue().length!=1)throw AccountNoticeService.invalid();
 }
 static int page(HttpServletRequest request,String key,int fallback){
  String value=request.getParameter(key);if(value==null)return fallback;
  if(!value.matches("[1-9][0-9]{0,5}"))throw AccountNoticeService.invalid();
  int number=Integer.parseInt(value);
  AccountNoticeService.validatePage(key.equals("page")?number:1,key.equals("size")?number:1);
  return number;
 }
 static UUID uuid(String value){
  if(value==null||!value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))throw AccountNoticeService.invalid();
  return UUID.fromString(value);
 }
 static <T> ApiResponse<T> ok(T result,HttpServletRequest request){
  return ApiResponse.success(result,TraceIds.normalize(request.getHeader("X-Trace-Id")));
 }
}
