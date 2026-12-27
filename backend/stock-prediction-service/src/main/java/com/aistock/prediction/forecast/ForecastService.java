package com.aistock.prediction.forecast;
import com.aistock.common.BusinessException;import com.aistock.prediction.modelcatalog.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;import java.util.*;import java.math.*;import java.security.MessageDigest;import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import static com.aistock.prediction.forecast.ForecastRecords.*;
public final class ForecastService {
 private final ForecastRepository records;private final ModelRepository models;private final ForecastDependencies dependencies;private final ObjectMapper mapper;private final Clock clock;private final com.aistock.prediction.marketuse.PredictionMarketUseOwner uses;
 public ForecastService(ForecastRepository records,ModelRepository models,ForecastDependencies dependencies,ObjectMapper mapper,Clock clock){this(records,models,dependencies,mapper,clock,null);}
 public ForecastService(ForecastRepository records,ModelRepository models,ForecastDependencies dependencies,ObjectMapper mapper,Clock clock,com.aistock.prediction.marketuse.PredictionMarketUseOwner uses){this.uses=uses;this.records=records;this.models=models;this.dependencies=dependencies;this.mapper=mapper;this.clock=clock;}
 public ForecastRecords.Record create(UUID user,Input in){
 if(in!=null&&HkRidge.ID.equals(in.modelId())){
  if(!uuid(in.operationId())||in.instrumentId()==null||!in.instrumentId().matches("HK[0-9]{5}")||!Integer.valueOf(5).equals(in.horizon()))
   throw ForecastRepository.error("PREDICTION_REQUEST_INVALID",HttpStatus.BAD_REQUEST);
  var claim=records.claim(user,in,hash(in),()->HkRidge.version(mapper));
  if(!claim.execute())return claim.record();
  var id=claim.record().predictionId();
  try{
   var input=dependencies.prepare(in.instrumentId(),id);
   records.succeed(user,id,1,HkRidge.predict(mapper,in.instrumentId(),input));
  }catch(BusinessException e){records.fail(user,id,1,safeCode(e.code()));}
  catch(RuntimeException e){records.fail(user,id,1,"PREDICTION_EXECUTION_FAILED");}
  return records.get(user,id);
 }
 validate(in);var claim=records.claim(user,in,hash(in),()->models.locked(head->{var v=models.find(UUID.fromString(in.modelId()),false);if(!"PUBLISHED".equals(v.state()))throw ForecastRepository.error("MODEL_NOT_PUBLISHED",HttpStatus.CONFLICT);if(v.manifest().path("config").path("seq_len").asInt()!=60||v.manifest().path("config").path("pred_len").asInt()!=in.horizon()||(!contains(v.manifest().path("instruments"),in.instrumentId())&&!com.aistock.prediction.modelcatalog.GeneralScope.includes(v,in.instrumentId())))throw ForecastRepository.error("MODEL_INPUT_INCOMPATIBLE",HttpStatus.CONFLICT);return v;}));if(!claim.execute())return claim.record();var id=claim.record().predictionId();try {
 var model=mapper.treeToValue(claim.record().modelSnapshot(),ModelRecords.Version.class);
 if ("akshare-sina-backward-close-over-raw-v1".equals(model.manifest().path("sourceDefinition").asText())) {
  var candidate=dependencies.prepare(model,in.instrumentId(),id);
  requireSourceBinding(model,candidate);
  if (!in.instrumentId().equals(candidate.path("instrumentId").asText())
      || !"CANDIDATE_READY".equals(candidate.path("state").asText())) {
   throw ForecastRepository.error("MODEL_INPUT_INCOMPATIBLE",HttpStatus.CONFLICT);
  }
  var reference = new AkshareInputReference(candidate.path("akshareCandidateVersionId").asText(),
      candidate.path("sourcePayloadHash").asText());
  records.bindAkshareInput(user,id,1,reference);
  records.marketUseInput(id,1);
  var inputId = dependencies.registerAkshare(in.instrumentId(),id,reference);
  if (!uuid(inputId) || inputId.equals(reference.versionId())) {
   throw ForecastRepository.error("MODEL_INPUT_INCOMPATIBLE",HttpStatus.CONFLICT);
  }
  var window = ((com.fasterxml.jackson.databind.node.ObjectNode)candidate).deepCopy()
      .put("inputVersionId",inputId).put("freshness","FRESH");
  saveResult(user,id,in.instrumentId(),model,window);
 } else {
 try(var scope=uses==null?com.aistock.prediction.marketuse.MarketUseContext.empty():uses.acquire("FORECAST",id,1)){
 if(uses!=null&&uses.enabled("FORECAST"))records.marketUseInput(id,1);
 var window=dependencies.prepare(in.instrumentId(),id);requireSourceBinding(model,window);var raw=com.aistock.prediction.marketuse.MarketUseContext.expectedRaw();if(raw!=null&&!raw.equals(window.path("rawVersionId").asText()))throw com.aistock.prediction.marketuse.MarketUseClient.invalid();if(uses!=null&&uses.enabled("FORECAST"))records.marketUseInput(id,1);
 saveResult(user,id,in.instrumentId(),model,window);}}}catch(BusinessException e){records.fail(user,id,1,safeCode(e.code()));}catch(Exception e){records.fail(user,id,1,"PREDICTION_EXECUTION_FAILED");}finally{if(uses!=null)uses.notifyCompleted("FORECAST",id,1);}return records.get(user,id);}
 private void saveResult(UUID user, UUID id, String instrument, ModelRecords.Version model, JsonNode window) {
  var result = dependencies.infer(model,window);
  verify(instrument,model,window,result);
  var snapshot = mapper.createObjectNode();
  snapshot.set("input",window);
  snapshot.set("prediction",result);
  records.succeed(user,id,1,snapshot);
 }
 private static void requireSourceBinding(ModelRecords.Version model, JsonNode window) {
  var definition = model.manifest().path("sourceDefinition").asText();
  var provider = switch (definition) {
   case "baostock-backward-close-over-raw-v1" -> "baostock";
   case "akshare-sina-backward-close-over-raw-v1" -> "akshare-sina";
   default -> "";
  };
  if (provider.isEmpty() || window == null || !window.isObject()
    || !provider.equals(window.path("provider").asText())
    || !definition.equals(window.path("definition").asText())
    || !"RAW".equals(window.path("priceBasis").asText())) {
   throw ForecastRepository.error("MODEL_INPUT_INCOMPATIBLE", HttpStatus.CONFLICT);
  }
 }
 private static boolean contains(JsonNode nodes,String value){if(!nodes.isArray())return false;for(var n:nodes)if(value.equals(n.asText()))return true;return false;}
 private void validate(Input in){if(in==null||!uuid(in.operationId())||!uuid(in.modelId())||in.instrumentId()==null||!in.instrumentId().matches("(SH|SZ)[0-9]{6}")||in.horizon()==null||in.horizon()!=5)throw ForecastRepository.error("PREDICTION_REQUEST_INVALID",HttpStatus.BAD_REQUEST);}
 static boolean uuid(String x){try{return x!=null&&UUID.fromString(x).toString().equals(x);}catch(IllegalArgumentException e){return false;}}
 private String hash(Input in){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((in.modelId()+"|"+in.instrumentId()+"|"+in.horizon()).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
 static String safeCode(String code){return code!=null&&code.matches("[A-Z_]{1,80}")?code:"PREDICTION_EXECUTION_FAILED";}
 static void verify(String requestedStock,ModelRecords.Version model,JsonNode w,JsonNode r){try{
  if(w==null||!w.isObject()||!requestedStock.equals(w.path("instrumentId").asText())||r==null||!r.isObject()||!"FRESH".equals(w.path("freshness").asText())||!"FRESH".equals(r.path("freshness").asText())||!uuid(w.path("inputVersionId").asText())||(!contains(model.manifest().path("instruments"),requestedStock)
      ? (!com.aistock.prediction.modelcatalog.GeneralScope.includes(model,requestedStock)||!Boolean.TRUE.equals(r.path("experimentalGeneral").booleanValue()))
      : r.path("experimentalGeneral").asBoolean())||!r.path("formalInference").isBoolean()||!r.path("formalInference").asBoolean()||!r.path("validationOnly").isBoolean()||r.path("validationOnly").asBoolean()||!model.modelId().toString().equals(r.path("modelId").asText())||!model.artifactId().equals(r.path("artifactId").asText())||!model.manifestHash().equals(r.path("manifestHash").asText())||!model.checkpointHash().equals(r.path("checkpointHash").asText())||!r.path("publicationRevision").isIntegralNumber()||r.path("publicationRevision").asLong()!=model.revision())throw new IllegalArgumentException();
  boolean akshare = "akshare-sina".equals(w.path("provider").asText());
  for(String field : List.of("instrumentId","inputVersionId","originDate","originRawClose")) {
   if(!w.path(field).isTextual() || !w.path(field).equals(r.path(field))) throw new IllegalArgumentException();
  }
  if (akshare) {
   if (!uuid(w.path("akshareCandidateVersionId").asText()) || !w.path("sourcePayloadHash").asText().matches("[a-f0-9]{64}")
       || !w.path("akshareCandidateVersionId").equals(r.path("akshareCandidateVersionId"))
       || !w.path("sourcePayloadHash").equals(r.path("sourcePayloadHash"))) throw new IllegalArgumentException();
  } else {
   if(!uuid(w.path("rawVersionId").asText())) throw new IllegalArgumentException();
   for(String field : List.of("rawVersionId","inputHash","calendarHash")) {
    if(!w.path(field).isTextual() || !w.path(field).equals(r.path(field))) throw new IllegalArgumentException();
   }
   for(String field : List.of("inputHash","rawContentHash","calendarHash")) {
    if(!w.path(field).asText().matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
   }
  }
  var points=r.path("points");var dates=w.path("targetDates");if(!points.isArray()||points.size()!=5||!dates.isArray()||dates.size()!=5)throw new IllegalArgumentException();var previous=LocalDate.parse(w.path("originDate").asText());var origin=number(w.path("originRawClose"));for(int i=0;i<5;i++){var point=points.get(i);var target=LocalDate.parse(point.path("targetDate").asText());if(!point.path("step").isIntegralNumber()||point.path("step").asInt()!=i+1||!target.isAfter(previous)||!dates.get(i).equals(point.path("targetDate")))throw new IllegalArgumentException();var ratio=number(point.path("ratio"));var price=number(point.path("referencePrice"));if(origin.multiply(ratio).setScale(6,RoundingMode.HALF_UP).compareTo(price)!=0)throw new IllegalArgumentException();previous=target;}
 }catch(RuntimeException e){throw ForecastRepository.error("PREDICTION_RESULT_INVALID",HttpStatus.SERVICE_UNAVAILABLE);}}
 static BigDecimal number(JsonNode n){if(!n.isTextual()||n.asText().length()>24||!n.asText().matches("[0-9]+(?:\\.[0-9]{1,12})?"))throw new IllegalArgumentException();var x=new BigDecimal(n.asText());if(x.signum()<=0)throw new IllegalArgumentException();return x;}
}
