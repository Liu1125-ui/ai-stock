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
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me/simulation-trades")
public class SimulationPredictionLinkController {
 private static final int MAX_BODY_BYTES=4096;
 private final SimulationPredictionLinkService service;
 private final ObjectMapper json;

 public SimulationPredictionLinkController(SimulationPredictionLinkService service,ObjectMapper mapper){
  this.service=service;
  this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
 }

 @PostMapping("/prediction-link")
 public ApiResponse<?> link(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=readBody(request);
  var fields=new HashSet<String>();
  node.fieldNames().forEachRemaining(fields::add);
  if(!fields.contains("seq")||!fields.contains("predictionId"))throw malformed();
  var allowed=Set.of("seq","predictionId","reason");
  if(!allowed.containsAll(fields))throw malformed();
  int seq=positiveInt(node.get("seq"));
  String predictionId=uuidText(node.get("predictionId"));
  String reason=null;
  if(node.has("reason")&&!node.get("reason").isNull()){
   if(!node.get("reason").isTextual())throw malformed();
   reason=node.get("reason").asText();
  }
  return ok(service.link(auth,seq,predictionId,reason),request);
 }

 @PostMapping("/prediction-unlink")
 public ApiResponse<?> unlink(Authentication auth,HttpServletRequest request){
  owner(auth);noQuery(request);
  var node=readBody(request);
  var fields=new HashSet<String>();
  node.fieldNames().forEachRemaining(fields::add);
  if(!fields.equals(Set.of("seq")))throw malformed();
  return ok(service.unlink(auth,positiveInt(node.get("seq"))),request);
 }

 private JsonNode readBody(HttpServletRequest request){
  try{
   var bytes=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
   if(bytes.length>MAX_BODY_BYTES)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
   var node=json.readTree(bytes);
   if(node==null||!node.isObject())throw malformed();
   return node;
  }catch(BusinessException error){throw error;}
  catch(Exception error){throw malformed();}
 }

 private static int positiveInt(JsonNode node){
  if(node==null||!node.isIntegralNumber()||!node.canConvertToInt())throw malformed();
  int value=node.intValue();
  if(value<=0)throw malformed();
  return value;
 }

 private static String uuidText(JsonNode node){
  if(node==null||!node.isTextual())throw malformed();
  String value=node.asText();
  if(!PersonalStorage.predictionIdValid(value))throw malformed();
  return value;
 }

 private Identity owner(Authentication auth){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity)){
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  }
  return identity;
 }

 private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
 private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","预测关联请求格式不正确",HttpStatus.BAD_REQUEST);}
 private ApiResponse<?> ok(Object data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
