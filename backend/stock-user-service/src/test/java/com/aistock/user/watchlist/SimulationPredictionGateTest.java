package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.PersonalStorage.PredictionRef;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import feign.FeignException;
import feign.Request;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationPredictionGateTest {
 private static final String TOKEN="service-token";
 private static final String USER="11111111-1111-1111-1111-111111111111";
 private static final String OTHER_USER="22222222-2222-2222-2222-222222222222";
 private final PredictionReferenceClient client=mock(PredictionReferenceClient.class);
 private final Instant now=Instant.parse("2026-12-16T02:00:00Z");
 private final SimulationPredictionGate gate=new SimulationPredictionGate(client,TOKEN,Clock.fixed(now,ZoneOffset.UTC));
 private static final UUID PREDICTION=UUID.fromString("33333333-3333-3333-3333-333333333333");
 private static final String MODEL="44444444-4444-4444-4444-444444444444";

 private void stub(ApiResponse<PredictionReferenceClient.Reference> reply){
  doReturn(reply).when(client).reference(PREDICTION.toString(),USER,TOKEN);
 }
 private void stubThrow(Throwable error){
  doThrow(error).when(client).reference(PREDICTION.toString(),USER,TOKEN);
 }
 private static List<PredictionReferenceClient.Point> points(){
  return List.of(
    new PredictionReferenceClient.Point(1,"2026-12-16","10.100000"),
    new PredictionReferenceClient.Point(2,"2026-12-17","10.200000"),
    new PredictionReferenceClient.Point(3,"2026-12-18","10.300000"),
    new PredictionReferenceClient.Point(4,"2026-12-19","10.400000"),
    new PredictionReferenceClient.Point(5,"2026-12-22","10.500000"));
 }
 private static PredictionReferenceClient.Reference ref(String state,boolean hidden,String instrument,String createdAt){
  return new PredictionReferenceClient.Reference(PREDICTION.toString(),instrument,5,state,hidden,createdAt,MODEL,"transformer-s3-test","2026-12-15","10.000000",points());
 }
 private static Trade trade(String id,LocalDate date){
  return new Trade(0,id,date,100,1000,500,"",false,new PredictionRef(PREDICTION.toString(),null,null,"看好后市",null));
 }
 private static ApiResponse<PredictionReferenceClient.Reference> ok(PredictionReferenceClient.Reference reference){
  return ApiResponse.success(reference,"trace");
 }
 private static FeignException feign(int status){
  var request=Request.create(Request.HttpMethod.GET,"/internal/v1/predictions/x",Map.of(),null,StandardCharsets.UTF_8);
  var response=Response.builder().status(status).reason("error").request(request).headers(Map.of()).build();
  return FeignException.errorStatus("reference",response);
 }
 private String code(Throwable error){return ((BusinessException)error).code();}

 @Test void acceptsOwnedSucceededPredictionAndFillsServerMetadata(){
  stub(ok(ref("SUCCEEDED",false,"SH600030","2026-12-16T01:30:00Z")));
  var out=gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16))));
  assertEquals(1,out.size());
  var p=out.get(0).prediction();
  assertEquals(PREDICTION.toString(),p.predictionId());
  assertEquals(LocalDate.of(2026,12,15),p.originDate());
  assertEquals(MODEL,p.modelVersionId());
  assertEquals("看好后市",p.reason());
  assertEquals(now,p.recordedAt());
  verify(client).reference(PREDICTION.toString(),USER,TOKEN);
 }
 @Test void rejectsOtherUsersPredictionAsInvalidWithoutLeaking(){
  stub(new ApiResponse<>("RESOURCE_NOT_FOUND","预测记录不存在",null,"trace"));
  var error=assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))));
  assertEquals("SIMULATION_PREDICTION_INVALID",error.code());
  assertEquals(422,error.status().value());
  stubThrow(feign(404));
  assertEquals("SIMULATION_PREDICTION_INVALID",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
 }
 @Test void rejectsHiddenIncompleteAndMismatchedInstrument(){
  stub(ok(ref("SUCCEEDED",true,"SH600030","2026-12-16T01:30:00Z")));
  assertEquals("SIMULATION_PREDICTION_HIDDEN",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  stub(ok(ref("RUNNING",false,"SH600030","2026-12-16T01:30:00Z")));
  assertEquals("SIMULATION_PREDICTION_INCOMPLETE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  stub(ok(ref("SUCCEEDED",false,"SH600004","2026-12-16T01:30:00Z")));
  var mismatch=assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))));
  assertEquals("SIMULATION_PREDICTION_INSTRUMENT_MISMATCH",mismatch.code());
  assertTrue(mismatch.getMessage().contains("SH600004"));
  assertTrue(mismatch.getMessage().contains("SH600030"));
 }
 @Test void rejectsPredictionCreatedOrOriginAfterTradeDateButAllowsSameDay(){
  stub(ok(ref("SUCCEEDED",false,"SH600030","2026-12-17T01:00:00Z")));
  var late=assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))));
  assertEquals("SIMULATION_PREDICTION_TIME_VIOLATION",late.code());
  assertTrue(late.getMessage().contains("2026-12-17"));
  // 2026-12-15T16:30:00Z 是上海时间 2026-12-16 00:30，与成交日同日，允许关联。
  stub(ok(ref("SUCCEEDED",false,"SH600030","2026-12-15T16:30:00Z")));
  assertDoesNotThrow(()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))));
  // 原点日晚于成交日时拒绝（创建时间为上海 12-15 23:00，早于成交日）。
  var originLate=new PredictionReferenceClient.Reference(PREDICTION.toString(),"SH600030",5,"SUCCEEDED",false,"2026-12-15T15:00:00Z",MODEL,"artifact","2026-12-16","10.000000",points());
  stub(ok(originLate));
  assertEquals("SIMULATION_PREDICTION_TIME_VIOLATION",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,15)))))));
 }
 @Test void rejectsMissingSnapshotOrPointsAsIncomplete(){
  var noPoints=new PredictionReferenceClient.Reference(PREDICTION.toString(),"SH600030",5,"SUCCEEDED",false,"2026-12-16T01:30:00Z",MODEL,"artifact",null,null,List.of());
  stub(ok(noPoints));
  assertEquals("SIMULATION_PREDICTION_INCOMPLETE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  var partial=new PredictionReferenceClient.Reference(PREDICTION.toString(),"SH600030",5,"SUCCEEDED",false,"2026-12-16T01:30:00Z",MODEL,"artifact","2026-12-15","10.000000",points().subList(0,4));
  stub(ok(partial));
  assertEquals("SIMULATION_PREDICTION_INCOMPLETE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
 }
 @Test void upstreamFailuresAndMissingTokenFailClosedAsUnavailable(){
  stubThrow(new RuntimeException("network"));
  assertEquals("PREDICTION_SERVICE_UNAVAILABLE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  stubThrow(feign(503));
  assertEquals("PREDICTION_SERVICE_UNAVAILABLE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  stub(new ApiResponse<>("INTERNAL_AUTH_REQUIRED","缺少有效服务身份",null,"trace"));
  assertEquals("PREDICTION_SERVICE_UNAVAILABLE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  stub(ok(new PredictionReferenceClient.Reference(UUID.randomUUID().toString(),"SH600030",5,"SUCCEEDED",false,"2026-12-16T01:30:00Z",MODEL,"artifact","2026-12-15","10.000000",points())));
  assertEquals("PREDICTION_SERVICE_UNAVAILABLE",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  var unconfigured=new SimulationPredictionGate(client,"",Clock.fixed(now,ZoneOffset.UTC));
  assertEquals("PREDICTION_SERVICE_UNAVAILABLE",code(assertThrows(BusinessException.class,()->unconfigured.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
  assertDoesNotThrow(()->gate.attach(USER,List.of(new Trade("SH600030",LocalDate.of(2026,12,16),100,1000,500))));
 }
 @Test void fetchesOncePerPredictionForMultipleRowsButValidatesEachRow(){
  stub(ok(ref("SUCCEEDED",false,"SH600030","2026-12-16T01:30:00Z")));
  var out=gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)),trade("SH600030",LocalDate.of(2026,12,17))));
  assertEquals(2,out.size());
  verify(client,times(1)).reference(PREDICTION.toString(),USER,TOKEN);
  assertEquals(LocalDate.of(2026,12,15),out.get(1).prediction().originDate());
  var second=new Trade(0,"SH600004",LocalDate.of(2026,12,17),100,1000,500,"",false,new PredictionRef(PREDICTION.toString(),null,null,"理由",null));
  assertEquals("SIMULATION_PREDICTION_INSTRUMENT_MISMATCH",code(assertThrows(BusinessException.class,()->gate.attach(USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)),second)))));
 }
 @Test void lookupIsScopedByUserId(){
  doReturn(new ApiResponse<>("RESOURCE_NOT_FOUND","预测记录不存在",null,"trace")).when(client).reference(PREDICTION.toString(),OTHER_USER,TOKEN);
  assertEquals("SIMULATION_PREDICTION_INVALID",code(assertThrows(BusinessException.class,()->gate.attach(OTHER_USER,List.of(trade("SH600030",LocalDate.of(2026,12,16)))))));
 }
}
