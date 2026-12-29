package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
public class SimulationLedgerController {
 private static final int SMALL_BODY_BYTES=4096;
 private static final int IMPORT_BODY_BYTES=524288;
 private final PersonalStorage store;
 private final ObjectMapper json;
 public SimulationLedgerController(PersonalStorage store,ObjectMapper mapper){
  this.store=store;
  this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
 }
 @PostMapping("/simulation-trades/void")
 public ApiResponse<?> voidTrade(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=body(request,Set.of("requestId","seq"),SMALL_BODY_BYTES);
  return ok(store.voidTrade(auth,uuid(text(node,"requestId")),positiveInt(node.get("seq"),"seq")),request);
 }
 @PostMapping("/simulation-ledger/reset")
 public ApiResponse<?> reset(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=body(request,Set.of("requestId","expectedRows","expectedAccountRevision"),SMALL_BODY_BYTES);
  var requestId=uuid(text(node,"requestId"));
  return ok(store.reset(auth,new PersonalStorage.ResetInput(requestId,nonNegativeInt(node.get("expectedRows"),"expectedRows"),nonNegativeLong(node.get("expectedAccountRevision"),"expectedAccountRevision")),request.getHeader("X-Trace-Id")),request);
 }
 @GetMapping("/simulation-archives")
 public ApiResponse<?> archives(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  return ok(store.archives(auth),request);
 }
 @GetMapping("/simulation-archives/{archiveId}")
 public ApiResponse<?> archive(Authentication auth,@PathVariable String archiveId,HttpServletRequest request){
  owner(auth);noQuery(request);
  return ok(store.archive(auth,uuid(archiveId)),request);
 }
 @PostMapping("/simulation-trades/imports/preflight")
 public ApiResponse<?> preflightImport(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=body(request,Set.of("csv"),IMPORT_BODY_BYTES);
  return ok(store.previewImport(auth,text(node,"csv")),request);
 }
 @PostMapping("/simulation-trades/imports")
 public ApiResponse<?> importTrades(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=body(request,Set.of("requestId","expectedRows","expectedAccountRevision","csv"),IMPORT_BODY_BYTES);
  return ok(store.importTrades(auth,new PersonalStorage.ImportInput(uuid(text(node,"requestId")),nonNegativeInt(node.get("expectedRows"),"expectedRows"),nonNegativeLong(node.get("expectedAccountRevision"),"expectedAccountRevision"),text(node,"csv"))),request);
 }
 @GetMapping("/simulation-trades/imports/operations/{requestId}")
 public ApiResponse<?> importOperation(Authentication auth,@PathVariable String requestId,HttpServletRequest request){
  owner(auth);noQuery(request);
  return ok(store.importOperation(auth,uuid(requestId)),request);
 }
 private JsonNode body(HttpServletRequest request,Set<String> fields,int maxBytes){
  try{
   var bytes=request.getInputStream().readNBytes(maxBytes+1);
   if(bytes.length>maxBytes)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
   var node=json.readTree(bytes);
   if(node==null||!node.isObject())throw malformed();
   var names=new HashSet<String>();
   node.fieldNames().forEachRemaining(names::add);
   if(!names.equals(fields))throw malformed();
   return node;
  }catch(BusinessException error){throw error;}
  catch(Exception error){throw malformed();}
 }
 private static String text(JsonNode node,String field){
  if(node==null||!node.path(field).isTextual())throw malformed();
  return node.get(field).asText();
 }
 private static UUID uuid(String value){
  if(value==null||!value.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))throw malformed();
  return UUID.fromString(value);
 }
 private static int positiveInt(JsonNode node,String field){
  int value=nonNegativeInt(node,field);
  if(value<=0)throw malformed();
  return value;
 }
 private static int nonNegativeInt(JsonNode node,String field){
  if(node==null||!node.isIntegralNumber()||!node.canConvertToInt())throw malformed();
  int value=node.intValue();
  if(value<0)throw malformed();
  return value;
 }
 private static long nonNegativeLong(JsonNode node,String field){
  if(node==null||!node.isIntegralNumber()||!node.canConvertToLong())throw malformed();
  long value=node.longValue();
  if(value<0)throw malformed();
  return value;
 }
 private Identity owner(Authentication auth){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  return identity;
 }
 private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
 private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","模拟账本请求格式不正确",HttpStatus.BAD_REQUEST);}
 private ApiResponse<?> ok(Object data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
