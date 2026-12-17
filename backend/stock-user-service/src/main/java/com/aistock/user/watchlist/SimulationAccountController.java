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
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me/simulation-account")
public class SimulationAccountController {
 private static final int MAX_BODY_BYTES=4096;
 private static final Set<String> FIELDS=Set.of("initialCashFen","expectedRevision");
 private final PersonalStorage store;
 private final ObjectMapper json;
 public SimulationAccountController(PersonalStorage store,ObjectMapper mapper){
  this.store=store;
  this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
 }
 @GetMapping
 public ApiResponse<?> account(Authentication auth,HttpServletRequest request){
  owner(auth);
  return ok(store.account(auth),request);
 }
 @PutMapping
 public ApiResponse<?> set(Authentication auth,HttpServletRequest request){
  owner(auth);
  if(!request.getParameterMap().isEmpty())throw malformed();
  var node=body(request);
  var cashNode=node.get("initialCashFen");
  Long initialCashFen=null;
  if(cashNode!=null&&!cashNode.isNull()){
   if(!cashNode.isIntegralNumber()||!cashNode.canConvertToLong())throw malformed();
   initialCashFen=cashNode.longValue();
   if(initialCashFen<=0||initialCashFen>PersonalStorage.MAX_INITIAL_CASH_FEN)
    throw new BusinessException("VALIDATION_FAILED","初始资金必须为不超过 "+yuan(PersonalStorage.MAX_INITIAL_CASH_FEN)+" 元的正数",HttpStatus.BAD_REQUEST);
  }
  var revisionNode=node.get("expectedRevision");
  if(revisionNode==null||!revisionNode.isIntegralNumber()||!revisionNode.canConvertToLong())throw malformed();
  long expectedRevision=revisionNode.longValue();
  if(expectedRevision<0)throw new BusinessException("VALIDATION_FAILED","账户版本不能为负数",HttpStatus.BAD_REQUEST);
  return ok(store.setAccount(auth,new PersonalStorage.AccountUpdate(initialCashFen,expectedRevision)),request);
 }
 private JsonNode body(HttpServletRequest request){
  try{
   var bytes=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
   if(bytes.length>MAX_BODY_BYTES)throw new BusinessException("PAYLOAD_TOO_LARGE","初始资金请求超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
   var node=json.readTree(bytes);
   if(node==null||!node.isObject())throw malformed();
   var names=new HashSet<String>();
   node.fieldNames().forEachRemaining(names::add);
   if(!names.equals(FIELDS))throw malformed();
   return node;
  }catch(BusinessException error){throw error;}
  catch(Exception error){throw malformed();}
 }
 private Identity owner(Authentication auth){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  return identity;
 }
 private static String yuan(long fen){return java.math.BigDecimal.valueOf(fen,2).toPlainString();}
 private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","初始资金请求格式不正确",HttpStatus.BAD_REQUEST);}
 private ApiResponse<?> ok(Object data,HttpServletRequest request){
  return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));
 }
}
