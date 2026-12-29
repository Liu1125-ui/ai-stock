package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.PersonalStorage.PredictionRef;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PersonalStoragePredictionTest {
 private static final String PREDICTION=UUID.randomUUID().toString();
 private static final String MODEL=UUID.randomUUID().toString();
 @Test void reasonIsRequiredTrimmedAndBounded(){
  assertEquals("看好后续走势",PersonalStorage.cleanReason("  看好后续走势  "));
  assertEquals("理由",PersonalStorage.cleanReason("理由"));
  var blank=assertThrows(BusinessException.class,()->PersonalStorage.cleanReason("   "));
  assertEquals("VALIDATION_FAILED",blank.code());
  assertThrows(BusinessException.class,()->PersonalStorage.cleanReason(null));
  assertThrows(BusinessException.class,()->PersonalStorage.cleanReason("看".repeat(201)));
  assertThrows(BusinessException.class,()->PersonalStorage.cleanReason("理由\n第二行"));
 }
 @Test void storedPredictionMustBeCompleteButIncomingMayAwaitServerMetadata(){
  var complete=new PredictionRef(PREDICTION,LocalDate.of(2026,12,15),MODEL,"理由",Instant.parse("2026-12-16T02:00:00Z"));
  assertTrue(PersonalStorage.predictionValid(complete,false));
  var incoming=new PredictionRef(PREDICTION,null,null,"理由",null);
  assertTrue(PersonalStorage.predictionValid(incoming,true));
  assertFalse(PersonalStorage.predictionValid(incoming,false));
  assertFalse(PersonalStorage.predictionValid(new PredictionRef("not-a-uuid",LocalDate.of(2026,12,15),MODEL,"理由",Instant.now()),false));
  assertFalse(PersonalStorage.predictionValid(new PredictionRef(PREDICTION,LocalDate.of(2026,12,15),MODEL,"",Instant.now()),false));
  assertFalse(PersonalStorage.predictionValid(new PredictionRef(PREDICTION,LocalDate.of(2026,12,15),MODEL,"理由",null),true));
 }
 @Test void idempotencyComparesClientSuppliedFieldsOnly(){
  var stored=new PredictionRef(PREDICTION,LocalDate.of(2026,12,15),MODEL,"理由",Instant.parse("2026-12-16T02:00:00Z"));
  var replay=new PredictionRef(PREDICTION,null,null,"理由",null);
  assertTrue(PersonalStorage.samePrediction(stored,replay));
  assertFalse(PersonalStorage.samePrediction(stored,new PredictionRef(PREDICTION,null,null,"其他理由",null)));
  assertFalse(PersonalStorage.samePrediction(stored,null));
  assertTrue(PersonalStorage.samePrediction(null,null));
 }
 @Test void incomingCleansReasonLowercasesIdAndRejectsForgedServerFields(){
  var plain=new com.aistock.user.watchlist.PersonalStorage.Trade("SH600030",LocalDate.of(2026,12,16),100,1010,500);
  var cleaned=PersonalStorage.incoming(java.util.List.of(plain));
  assertNull(cleaned.get(0).prediction());
  var upper=new com.aistock.user.watchlist.PersonalStorage.Trade(0,"SH600030",LocalDate.of(2026,12,16),100,1010,500,"",false,
    new PredictionRef(PREDICTION.toUpperCase(),null,null,"  看好  ",null));
  var linked=PersonalStorage.incoming(java.util.List.of(upper)).get(0).prediction();
  assertEquals(PREDICTION,linked.predictionId());
  assertEquals("看好",linked.reason());
  assertNull(linked.originDate());
  assertNull(linked.recordedAt());
  // 客户端不得伪造预测原点、模型版本或登记时间。
  var forgedOrigin=new com.aistock.user.watchlist.PersonalStorage.Trade(0,"SH600030",LocalDate.of(2026,12,16),100,1010,500,"",false,
    new PredictionRef(PREDICTION,LocalDate.of(2026,12,15),null,"看好",null));
  assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->PersonalStorage.incoming(java.util.List.of(forgedOrigin))).code());
  var forgedRecorded=new com.aistock.user.watchlist.PersonalStorage.Trade(0,"SH600030",LocalDate.of(2026,12,16),100,1010,500,"",false,
    new PredictionRef(PREDICTION,null,null,"看好",Instant.parse("2026-12-16T02:00:00Z")));
  assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->PersonalStorage.incoming(java.util.List.of(forgedRecorded))).code());
  var blankReason=new com.aistock.user.watchlist.PersonalStorage.Trade(0,"SH600030",LocalDate.of(2026,12,16),100,1010,500,"",false,
    new PredictionRef(PREDICTION,null,null,"   ",null));
  assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->PersonalStorage.incoming(java.util.List.of(blankReason))).code());
 }
}
