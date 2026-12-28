package com.aistock.prediction.notice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class PredictionNoticeOutbox {
 private final JdbcTemplate jdbc;
 private final ObjectMapper mapper;
 private final Clock clock;
 public PredictionNoticeOutbox(JdbcTemplate jdbc,ObjectMapper mapper,Clock clock){this.jdbc=jdbc;this.mapper=mapper;this.clock=clock;}

 public void completed(UUID owner,UUID predictionId,JsonNode snapshot){
  JsonNode input=snapshot==null?null:snapshot.path("input");
  if(input==null||!input.isObject())throw new IllegalStateException("prediction snapshot has no input");
  String instrument=input.path("instrumentId").asText();
  if(!instrument.matches("(SH|SZ)[0-9]{6}"))throw new IllegalStateException("prediction snapshot has invalid instrument");
  LocalDate origin=date(input.path("originDate").asText());
  JsonNode targets=input.path("targetDates");
  if(!targets.isArray()||targets.size()!=5)throw new IllegalStateException("prediction snapshot has invalid target dates");
  LocalDate previous=origin;
  var dates=mapper.createArrayNode();
  for(JsonNode target:targets){
   if(!target.isTextual())throw new IllegalStateException("prediction snapshot has invalid target date");
   LocalDate current=date(target.textValue());
   if(!current.isAfter(previous))throw new IllegalStateException("prediction snapshot has unordered target dates");
   dates.add(current.toString());previous=current;
  }
  var request=mapper.createObjectNode()
      .put("noticeKey","prediction:"+predictionId+":completed")
      .put("ownerId",owner.toString()).put("kind","PREDICTION_COMPLETED")
      .put("predictionId",predictionId.toString()).put("instrumentId",instrument);
  var details=request.putObject("details");
  details.put("originDate",origin.toString());
  details.set("targetDates",dates);
  enqueue("prediction:"+predictionId+":completed",predictionId,owner,"PREDICTION_COMPLETED",json(request));
 }

 public void verificationUpdated(UUID owner,UUID predictionId,String instrumentId,UUID versionId,int verifiedCount,int dueCount){
  if(!instrumentId.matches("(SH|SZ)[0-9]{6}"))throw new IllegalStateException("verification has invalid instrument");
  var request=mapper.createObjectNode()
      .put("noticeKey","verification:"+predictionId+":"+versionId)
      .put("ownerId",owner.toString()).put("kind","VERIFICATION_UPDATED")
      .put("predictionId",predictionId.toString()).put("instrumentId",instrumentId);
  var details=request.putObject("details");
  details.put("verificationVersionId",versionId.toString()).put("verifiedCount",verifiedCount).put("dueCount",dueCount);
  enqueue("verification:"+predictionId+":"+versionId,predictionId,owner,"VERIFICATION_UPDATED",json(request));
 }

 private void enqueue(String key,UUID predictionId,UUID owner,String kind,String request){
  Timestamp now=Timestamp.from(clock.instant());
  jdbc.update("""
      insert ignore into prediction_notice_outbox(notice_key,prediction_id,owner_id,kind,request_json,state,attempts,
        next_attempt_at,created_at,updated_at)
      values(?,?,?,?,?,'PENDING',0,?,?,?)
      """,key,predictionId.toString(),owner.toString(),kind,request,now,now,now);
 }

 private String json(JsonNode value){
  try{return mapper.writeValueAsString(value);}
  catch(java.io.IOException error){throw new IllegalStateException("cannot encode prediction notice",error);}
 }
 private static LocalDate date(String value){
  try{return LocalDate.parse(value);}
  catch(DateTimeParseException error){throw new IllegalStateException("prediction snapshot has invalid date",error);}
 }
}
