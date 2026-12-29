package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationPredictionLinkTest {
 private static final String TOKEN="service-token";
 private static final String USER="11111111-1111-1111-1111-111111111111";
 private static final String PRED=UUID.fromString("33333333-3333-3333-3333-333333333333").toString();
 private static final String MODEL="44444444-4444-4444-4444-444444444444";
 private final PredictionReferenceClient client=mock(PredictionReferenceClient.class);
 private final Instant now=Instant.parse("2026-12-20T04:00:00Z");
 private final SimulationPredictionGate gate=new SimulationPredictionGate(client,TOKEN,Clock.fixed(now,ZoneOffset.UTC));

 private static List<PredictionReferenceClient.Point> points(){
  return List.of(
    new PredictionReferenceClient.Point(1,"2026-12-16","10.10"),
    new PredictionReferenceClient.Point(2,"2026-12-17","10.20"),
    new PredictionReferenceClient.Point(3,"2026-12-18","10.30"),
    new PredictionReferenceClient.Point(4,"2026-12-19","10.40"),
    new PredictionReferenceClient.Point(5,"2026-12-22","10.50"));
 }

 private static PredictionReferenceClient.Reference ref(String state,boolean hidden,String instrument,String createdAt,String originDate){
  return new PredictionReferenceClient.Reference(PRED,instrument,5,state,hidden,createdAt,MODEL,"transformer-s3-test",originDate,"10.00",points());
 }

 @Test void classifiesLinkKindForOrderAndManualTrades(){
  // 委托交易：预测早于下单时间 -> BASIS；晚于下单时间 -> POST_HOC
  Instant orderAt=Instant.parse("2026-12-16T02:00:00Z");
  assertEquals(SimulationPredictionGate.LINK_BASIS,
    SimulationPredictionGate.classifyLinkKind(Instant.parse("2026-12-16T01:00:00Z"),LocalDate.of(2026,12,15),LocalDate.of(2026,12,16),orderAt));
  assertEquals(SimulationPredictionGate.LINK_POST_HOC,
    SimulationPredictionGate.classifyLinkKind(Instant.parse("2026-12-16T03:00:00Z"),LocalDate.of(2026,12,15),LocalDate.of(2026,12,16),orderAt));

  // 手工流水（仅日期）：早于成交日 -> BASIS；同日 -> UNCERTAIN；晚于成交日 -> POST_HOC
  assertEquals(SimulationPredictionGate.LINK_BASIS,
    SimulationPredictionGate.classifyLinkKind(Instant.parse("2026-12-15T12:00:00Z"),LocalDate.of(2026,12,15),LocalDate.of(2026,12,16),null));
  assertEquals(SimulationPredictionGate.LINK_UNCERTAIN,
    SimulationPredictionGate.classifyLinkKind(Instant.parse("2026-12-16T01:00:00Z"),LocalDate.of(2026,12,15),LocalDate.of(2026,12,16),null));
  assertEquals(SimulationPredictionGate.LINK_POST_HOC,
    SimulationPredictionGate.classifyLinkKind(Instant.parse("2026-12-18T01:00:00Z"),LocalDate.of(2026,12,17),LocalDate.of(2026,12,16),null));
 }

 @Test void reviewLinkAllowsPostHocButMarksItAndRejectsInvalidOrHidden(){
  doReturn(ApiResponse.success(ref("SUCCEEDED",false,"SH600030","2026-12-19T01:00:00Z","2026-12-18"),"t"))
    .when(client).reference(PRED,USER,TOKEN);
  var postHoc=gate.resolveForReviewLink(USER,"SH600030",LocalDate.of(2026,12,16),null,PRED);
  assertEquals(SimulationPredictionGate.LINK_POST_HOC,postHoc.linkKind());
  assertEquals(Instant.parse("2026-12-19T01:00:00Z"),postHoc.predictionCreatedAt());

  doReturn(ApiResponse.success(ref("SUCCEEDED",true,"SH600030","2026-12-15T01:00:00Z","2026-12-14"),"t"))
    .when(client).reference(PRED,USER,TOKEN);
  assertEquals("SIMULATION_PREDICTION_HIDDEN",
    assertThrows(BusinessException.class,()->gate.resolveForReviewLink(USER,"SH600030",LocalDate.of(2026,12,16),null,PRED)).code());

  doReturn(ApiResponse.success(ref("SUCCEEDED",false,"SZ000001","2026-12-15T01:00:00Z","2026-12-14"),"t"))
    .when(client).reference(PRED,USER,TOKEN);
  assertEquals("SIMULATION_PREDICTION_INSTRUMENT_MISMATCH",
    assertThrows(BusinessException.class,()->gate.resolveForReviewLink(USER,"SH600030",LocalDate.of(2026,12,16),null,PRED)).code());
 }

 @Test void orderLinkRejectsFuturePredictionAndAcceptsPreOrderPrediction(){
  doReturn(ApiResponse.success(ref("SUCCEEDED",false,"SH600030","2026-12-20T05:00:00Z","2026-12-19"),"t"))
    .when(client).reference(PRED,USER,TOKEN);
  assertEquals("SIMULATION_PREDICTION_TIME_VIOLATION",
    assertThrows(BusinessException.class,()->gate.resolveForOrder(USER,"SH600030",PRED,now)).code());

  doReturn(ApiResponse.success(ref("SUCCEEDED",false,"SH600030","2026-12-20T03:00:00Z","2026-12-19"),"t"))
    .when(client).reference(PRED,USER,TOKEN);
  var basis=gate.resolveForOrder(USER,"SH600030",PRED,now);
  assertEquals(SimulationPredictionGate.LINK_BASIS,basis.linkKind());
 }
}
