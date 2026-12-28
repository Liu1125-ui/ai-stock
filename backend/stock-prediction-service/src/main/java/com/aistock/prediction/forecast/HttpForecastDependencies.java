package com.aistock.prediction.forecast;
import com.aistock.common.BusinessException;import com.aistock.prediction.modelcatalog.ModelRecords.Version;import com.fasterxml.jackson.databind.*;
import java.time.LocalDate;import java.util.*;
public final class HttpForecastDependencies implements ForecastDependencies {
 private final String market,algorithm;private final BoundedForecastHttp http;private final java.util.function.Consumer<UUID> beforePreparationRequest;
 public HttpForecastDependencies(String market,String algorithm,String token,ObjectMapper mapper){this(market,algorithm,token,mapper,operation->{});}
 public HttpForecastDependencies(String market,String algorithm,String token,ObjectMapper mapper,java.util.function.Consumer<UUID> beforePreparationRequest){this.market=market;this.algorithm=algorithm;this.http=new BoundedForecastHttp(token,mapper);this.beforePreparationRequest=Objects.requireNonNull(beforePreparationRequest);}
 private JsonNode prepareCall(UUID operation,String base,String path,Object body,int seconds){
  beforePreparationRequest.accept(operation);
  return http.call(base,path,body,seconds);
 }
 private JsonNode data(JsonNode envelope){if(!"OK".equals(envelope.path("code").asText())||!envelope.path("data").isObject())throw BoundedForecastHttp.error("PREDICTION_DEPENDENCY_UNAVAILABLE");return envelope.get("data");}
 public JsonNode prepare(String stock,UUID operation){
 if(stock.matches("HK[0-9]{5}"))return data(http.call(market,"/internal/v1/market/hk-forecast-window?instrumentId="+stock,null,10));
 JsonNode window;try{window=data(prepareCall(operation,market,"/internal/v1/market/forecast-window?instrumentId="+stock,null,10));}catch(BusinessException e){if(!"FORECAST_INPUT_NOT_AVAILABLE".equals(e.code()))throw e;var raw=data(prepareCall(operation,market,"/internal/v1/market/forecast-raw-window?instrumentId="+stock,null,10));var bars=raw.path("bars");if(!"AVAILABLE".equals(raw.path("state").asText())||!"baostock".equals(raw.path("provider").asText())||!"RAW".equals(raw.path("priceBasis").asText())||!bars.isArray()||bars.isEmpty()||!ForecastService.uuid(raw.path("versionId").asText()))throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");var end=LocalDate.parse(bars.get(bars.size()-1).path("date").asText());var collect=prepareCall(operation,algorithm,"/internal/v1/market/forecast-collect",Map.of("operationId",operation.toString(),"instrumentId",stock,"rawVersionId",raw.path("versionId").asText(),"start",bars.get(0).path("date").asText(),"end",end.toString(),"calendarThrough",end.plusDays(40).toString()),35);if(!"AVAILABLE".equals(collect.path("state").asText())||!collect.path("candidate").isObject())throw BoundedForecastHttp.error(safeState(collect));var published=data(prepareCall(operation,market,"/internal/v1/market/forecast-inputs",collect.get("candidate"),10));var input=published.path("inputVersionId").asText();if(!ForecastService.uuid(input))throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");window=data(prepareCall(operation,market,"/internal/v1/market/forecast-window?instrumentId="+stock+"&inputVersionId="+input,null,10));}
  if(!stock.equals(window.path("instrumentId").asText())||!"FRESH".equals(window.path("freshness").asText())||!ForecastService.uuid(window.path("inputVersionId").asText()))throw BoundedForecastHttp.error("MODEL_INPUT_NOT_CURRENT");var current=data(prepareCall(operation,market,"/internal/v1/market/forecast-window?instrumentId="+stock,null,10));if(!current.path("rawVersionId").equals(window.path("rawVersionId"))||!current.path("inputVersionId").equals(window.path("inputVersionId"))||!current.path("inputHash").equals(window.path("inputHash"))||!"FRESH".equals(current.path("freshness").asText()))throw BoundedForecastHttp.error("MODEL_INPUT_NOT_CURRENT");return window;
 }
 @Override
 public JsonNode prepare(Version model, String stock, UUID operation) {
  if (!"akshare-sina-backward-close-over-raw-v1".equals(model.manifest().path("sourceDefinition").asText())
      || stock == null || !stock.matches("(SH|SZ)[0-9]{6}")) {
   throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
  }
  var reference = data(prepareCall(operation, market,
      "/internal/v1/market/akshare-forecast-candidates/current?instrumentId=" + stock, null, 10));
  var candidate = reference.path("window");
  var bars = candidate.path("bars");
  var version = reference.path("versionId").asText();
  var hash = reference.path("sourcePayloadHash").asText();
  if (!ForecastService.uuid(version) || !hash.matches("[a-f0-9]{64}")
      || !stock.equals(reference.path("instrumentId").asText()) || !stock.equals(candidate.path("instrumentId").asText())
      || !"akshare-sina".equals(candidate.path("provider").asText())
      || !model.manifest().path("sourceDefinition").equals(candidate.path("definition"))
      || !"RAW".equals(candidate.path("priceBasis").asText()) || !hash.equals(candidate.path("sourcePayloadHash").asText())
      || !bars.isArray() || bars.size() != 60 || !candidate.path("targetDates").isArray()
      || candidate.path("targetDates").size() != 5 || !bars.path(59).path("raw").path("date").isTextual()) {
   throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
  }
  var prepared = ((com.fasterxml.jackson.databind.node.ObjectNode)candidate).deepCopy();
  return prepared.put("state", "CANDIDATE_READY").put("akshareCandidateVersionId", version)
      .put("originDate", bars.path(59).path("raw").path("date").asText())
      .put("originRawClose", bars.path(59).path("raw").path("close").asText());
 }
 @Override
 public String registerAkshare(String instrument, UUID operation, ForecastRecords.AkshareInputReference reference) {
  var registration = data(prepareCall(operation, market, "/internal/v1/market/akshare-forecast-candidates/inputs",
      Map.of("instrumentId", instrument, "candidateVersionId", reference.versionId(),
          "sourcePayloadHash", reference.sourcePayloadHash()), 10));
  var inputId = registration.path("inputVersionId").asText();
  var candidate = registration.path("candidate");
  if (!ForecastService.uuid(inputId) || inputId.equals(reference.versionId())
      || !instrument.equals(candidate.path("instrumentId").asText())
      || !reference.versionId().equals(candidate.path("versionId").asText())
      || !reference.sourcePayloadHash().equals(candidate.path("sourcePayloadHash").asText())) {
   throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
  }
  return inputId;
 }

 private void confirmAkshareCandidate(JsonNode window) {
  var instrument = window.path("instrumentId").asText();
  var version = window.path("akshareCandidateVersionId").asText();
  var hash = window.path("sourcePayloadHash").asText();
  if (!instrument.matches("(SH|SZ)[0-9]{6}") || !ForecastService.uuid(version) || !hash.matches("[a-f0-9]{64}")) {
   throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
  }
  var reference = data(http.call(market, "/internal/v1/market/akshare-forecast-candidates/" + version
      + "?instrumentId=" + instrument, null, 10));
  var candidate = reference.path("window");
  var bars = candidate.path("bars");
  if (!version.equals(reference.path("versionId").asText()) || !instrument.equals(reference.path("instrumentId").asText())
      || !instrument.equals(candidate.path("instrumentId").asText()) || !hash.equals(reference.path("sourcePayloadHash").asText())
      || !hash.equals(candidate.path("sourcePayloadHash").asText()) || !window.path("provider").equals(candidate.path("provider"))
      || !window.path("definition").equals(candidate.path("definition")) || !"RAW".equals(candidate.path("priceBasis").asText())
      || !window.path("targetDates").equals(candidate.path("targetDates")) || !bars.isArray() || bars.size() != 60
      || !window.path("originDate").equals(bars.path(59).path("raw").path("date"))) {
   throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
  }
 }
 public JsonNode infer(Version model,JsonNode window){
  var request = new LinkedHashMap<>(Map.of(
      "modelId",model.modelId().toString(),"artifactId",model.artifactId(),"manifestHash",model.manifestHash(),
      "instrumentId",window.path("instrumentId").asText(),"inputVersionId",window.path("inputVersionId").asText()));
  boolean akshare = "akshare-sina".equals(window.path("provider").asText());
  if (akshare) {
   confirmAkshareCandidate(window);
   request.put("akshareCandidateVersionId",window.path("akshareCandidateVersionId").asText());
   request.put("sourcePayloadHash",window.path("sourcePayloadHash").asText());
  }
  var reply=http.call(algorithm,akshare?"/internal/v1/akshare-infer":"/internal/v1/infer",request,50);if(!"AVAILABLE".equals(reply.path("state").asText())||!reply.path("result").isObject())throw BoundedForecastHttp.error(safeState(reply));return reply.get("result");}
 private String safeState(JsonNode reply){var code=reply.path("state").asText();return Set.of("MODEL_MARKET_USE_INVALID","SOURCE_BUSY","SOURCE_UNAVAILABLE","SOURCE_TIMEOUT","SOURCE_INVALID","MODEL_NOT_PUBLISHED","MODEL_INPUT_NOT_CURRENT","MODEL_INPUT_INCOMPATIBLE","MODEL_INPUT_UNAVAILABLE","MODEL_PUBLICATION_UNAVAILABLE","MODEL_PUBLICATION_MISMATCH","MODEL_VALIDATION_BUSY","MODEL_VALIDATION_TIMEOUT","MODEL_WORKER_INVALID","MODEL_OUTPUT_INVALID","MODEL_ARTIFACT_INVALID").contains(code)?code:"PREDICTION_DEPENDENCY_UNAVAILABLE";}
}
