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
@RequestMapping("/api/v1/users/me/simulation-orders")
public class SimulationOrderController {
 private static final int MAX_BODY_BYTES=4096;
 private final SimulationOrders orders;
 private final ObjectMapper json;
 public SimulationOrderController(SimulationOrders orders,ObjectMapper mapper){
  this.orders=orders;
  this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
 }
 @GetMapping
 public ApiResponse<?> list(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  return ok(orders.list(auth),request);
 }
 @PostMapping
 public ApiResponse<?> submit(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=body(request,Set.of("orderId","instrumentId","side","qty","limitPriceFen"));
  var side=integral(node.get("side"),"side");
  if(side!=1&&side!=-1)throw malformed();
  var qty=integral(node.get("qty"),"qty");
  if(qty<=0)throw malformed();
  var limit=integral(node.get("limitPriceFen"),"limitPriceFen");
  if(limit<=0)throw malformed();
  return ok(orders.submit(auth,new SimulationOrders.OrderInput(uuid(text(node,"orderId")),text(node,"instrumentId"),side,qty,limit)),request);
 }
 @PostMapping("/cancel")
 public ApiResponse<?> cancel(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=body(request,Set.of("orderId"));
  return ok(orders.cancel(auth,uuid(text(node,"orderId"))),request);
 }
 @PostMapping("/settle")
 public ApiResponse<?> settle(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  return ok(orders.settleMine(auth),request);
 }
 private JsonNode body(HttpServletRequest request,Set<String> fields){
  try{
   var bytes=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
   if(bytes.length>MAX_BODY_BYTES)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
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
 private static int integral(JsonNode node,String field){
  if(node==null||!node.isIntegralNumber()||!node.canConvertToInt())throw malformed();
  return node.intValue();
 }
 private Identity owner(Authentication auth){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  return identity;
 }
 private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
 private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","模拟委托请求格式不正确",HttpStatus.BAD_REQUEST);}
 private ApiResponse<?> ok(Object data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
