package com.aistock.prediction.comparison;
import com.aistock.common.*;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class DemandController {
 private final BoundedComparisonHttp http;
 private final String base;
 public DemandController(@Value("${aistock.forecast.market-url:}") String base,
   @Value("${aistock.internal.token:}") String token,ObjectMapper mapper){
  this.base=base;http=new BoundedComparisonHttp(token,mapper);
 }
 public record Input(List<String> ids,String period){}
 @PostMapping("/api/v1/comparisons/prepare")
 public ApiResponse<?> prepare(Authentication auth,@RequestBody Input input,
     @RequestHeader(value="X-Trace-Id",required=false) String trace){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Actor))
    throw new BusinessException("AUTH_REQUIRED","请先登录",org.springframework.http.HttpStatus.UNAUTHORIZED);
  var ids=input.ids();
  if(ids==null||ids.size()<2||ids.size()>3||ids.stream().anyMatch(i->i==null||!i.matches("(SH|SZ)[0-9]{6}"))
    ||new HashSet<>(ids).size()!=ids.size()||input.period()==null||!Set.of("3M","6M","1Y").contains(input.period()))throw ComparisonErrors.invalid();
  var reply=http.call(base,"/internal/v1/market/comparison-prepare",input,5);
  if(!"OK".equals(reply.path("code").asText())||!reply.path("data").isObject())throw ComparisonErrors.unavailable();
  return ApiResponse.success(reply.get("data"),TraceIds.normalize(trace));
 }
}
