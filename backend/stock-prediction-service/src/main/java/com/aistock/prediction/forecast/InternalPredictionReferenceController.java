package com.aistock.prediction.forecast;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 内部只读接口：用户服务登记模拟交易时核验本人预测引用。不写库、不执行预测、不调用 AI。 */
@RestController
public class InternalPredictionReferenceController {
 public record ReferencePoint(int step,String targetDate,String referencePrice){}
 public record Reference(UUID predictionId,String instrumentId,int horizon,String state,boolean hidden,String createdAt,
   String modelId,String modelArtifactId,String originDate,String originRawClose,List<ReferencePoint> points){}
 private final ForecastRepository records;
 public InternalPredictionReferenceController(ForecastRepository records){this.records=records;}
 @GetMapping("/internal/v1/predictions/{predictionId}")
 public ApiResponse<Reference> reference(@PathVariable String predictionId,@RequestParam(value="userId",required=false) String userId,HttpServletRequest request){
  if(!ForecastService.uuid(predictionId)||!ForecastService.uuid(userId)||request.getParameterMap().size()!=1
    ||request.getParameterValues("userId")==null||request.getParameterValues("userId").length!=1)
   throw new BusinessException("PREDICTION_REQUEST_INVALID","预测引用参数格式不正确",HttpStatus.BAD_REQUEST);
  var record=records.findOwnedForReference(UUID.fromString(userId),UUID.fromString(predictionId))
    .orElseThrow(()->ForecastRepository.error("RESOURCE_NOT_FOUND",HttpStatus.NOT_FOUND));
  String originDate=null,originRawClose=null;
  List<ReferencePoint> points=List.of();
  if("SUCCEEDED".equals(record.state())&&record.snapshot()!=null&&record.snapshot().isObject()){
   var input=record.snapshot().path("input");
   var date=input.path("originDate");
   var close=input.path("originRawClose");
   var rawPoints=record.snapshot().path("prediction").path("points");
   var parsed=points(rawPoints);
   if(date.isTextual()&&validDate(date.asText())&&(close.isTextual()||close.isNumber())&&close.asText().matches("[0-9]+(\\.[0-9]+)?")&&parsed.size()==5){
    originDate=date.asText();originRawClose=close.asText();points=parsed;
   }
  }
  var artifact=record.modelSnapshot()==null?null:record.modelSnapshot().path("artifactId");
  var data=new Reference(record.predictionId(),record.instrumentId(),record.horizon(),record.state(),record.hidden(),
    record.createdAt()==null?null:record.createdAt().toString(),record.modelId()==null?null:record.modelId().toString(),
    artifact!=null&&artifact.isTextual()?artifact.asText():null,originDate,originRawClose,points);
  return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));
 }
 private static List<ReferencePoint> points(JsonNode array){
  if(array==null||!array.isArray())return List.of();
  var out=new ArrayList<ReferencePoint>();
  var steps=new HashSet<Integer>();
  for(var item:array){
   if(item==null||!item.path("step").isIntegralNumber()||!item.path("targetDate").isTextual()||!item.path("referencePrice").isTextual())return List.of();
   int step=item.path("step").asInt();
   String target=item.path("targetDate").asText();
   String price=item.path("referencePrice").asText();
   if(step<1||step>5||!validDate(target)||!price.matches("[0-9]+(\\.[0-9]+)?")||!steps.add(step))return List.of();
  }
  if(steps.size()!=5)return List.of();
  for(var item:array){
   out.add(new ReferencePoint(item.path("step").asInt(),item.path("targetDate").asText(),item.path("referencePrice").asText()));
  }
  out.sort(java.util.Comparator.comparingInt(ReferencePoint::step));
  return List.copyOf(out);
 }
 private static boolean validDate(String value){try{LocalDate.parse(value);return true;}catch(DateTimeParseException|NullPointerException error){return false;}}
}
