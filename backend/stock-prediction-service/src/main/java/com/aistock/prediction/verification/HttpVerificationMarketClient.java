package com.aistock.prediction.verification;
import com.fasterxml.jackson.databind.*;import java.util.*;import java.time.*;
public final class HttpVerificationMarketClient implements VerificationMarketClient {
 private final String base;private final VerificationDependencyHttp http;private final int prepareSeconds,readSeconds;
 public HttpVerificationMarketClient(String base,String token,ObjectMapper mapper){this(base,token,mapper,50,10);}
 HttpVerificationMarketClient(String base,String token,ObjectMapper mapper,int prepareSeconds,int readSeconds){this.base=base;this.http=new VerificationDependencyHttp(token,mapper);this.prepareSeconds=prepareSeconds;this.readSeconds=readSeconds;}
 public JsonNode prepare(VerificationRequest r,JsonNode snapshot){return prepare(r,snapshot,Instant.now().plusSeconds(90));}
 public JsonNode prepare(VerificationRequest r,JsonNode snapshot,Instant deadline){var i=snapshot.path("input");var body=new LinkedHashMap<String,Object>();body.put("operationId",r.operationId());body.put("instrumentId",i.path("instrumentId").asText());body.put("originDate",i.path("originDate").asText());body.put("targetDates",i.path("targetDates"));body.put("dueThrough",r.dueThrough());body.put("leaseUntil",r.leaseUntil().isBefore(deadline)?r.leaseUntil():deadline);
  var receipt=data(http.call(base,"/internal/v1/market/realizations/prepare",body,remaining(deadline,prepareSeconds)));if(!r.operationId().toString().equals(receipt.path("operationId").asText())||!"AVAILABLE".equals(receipt.path("state").asText()))throw VerificationDependencyHttp.error("VERIFICATION_SOURCE_UNAVAILABLE");
  String id=receipt.path("versionId").asText();if(!id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))throw VerificationDependencyHttp.error("VERIFICATION_SOURCE_INVALID");
  var evidence=data(http.call(base,"/internal/v1/market/realizations/"+id,null,remaining(deadline,readSeconds)));if(!id.equals(evidence.path("realizationVersionId").asText()))throw VerificationDependencyHttp.error("VERIFICATION_SOURCE_INVALID");return evidence;
 }
 private Duration remaining(Instant deadline,int seconds){var remaining=Duration.between(Instant.now(),deadline);if(remaining.isNegative()||remaining.isZero())throw VerificationDependencyHttp.error("VERIFICATION_BUDGET_EXCEEDED");return remaining.compareTo(Duration.ofSeconds(seconds))<0?remaining:Duration.ofSeconds(seconds);}
 private JsonNode data(JsonNode n){if(!"OK".equals(n.path("code").asText())||!n.path("data").isObject())throw VerificationDependencyHttp.error("VERIFICATION_SOURCE_INVALID");return n.path("data");}
}
