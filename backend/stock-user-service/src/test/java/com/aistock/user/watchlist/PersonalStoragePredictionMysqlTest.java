package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.PersonalStorage.Batch;
import com.aistock.user.watchlist.PersonalStorage.PredictionRef;
import com.aistock.user.watchlist.PersonalStorage.ResetInput;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("mysql")
class PersonalStoragePredictionMysqlTest {
 private static final String TOKEN="service-token";
 private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
 private static final UUID PREDICTION=UUID.fromString("33333333-3333-3333-3333-333333333333");
 private static final String MODEL="44444444-4444-4444-4444-444444444444";

 private UsernamePasswordAuthenticationToken auth(UUID id){return new UsernamePasswordAuthenticationToken(new Identity(id,"USER",false,1),null);}
 private void user(AuthDatabaseFixture f,UUID id){new WatchlistMysqlTest().user(f,id);}

 private static List<PredictionReferenceClient.Point> points(LocalDate start){
  var out=new ArrayList<PredictionReferenceClient.Point>();
  for(int i=1;i<=5;i++)out.add(new PredictionReferenceClient.Point(i,start.plusDays(i).toString(),"10.10"+i));
  return out;
 }
 private static PredictionReferenceClient.Reference reference(String instrument,LocalDate today){
  return new PredictionReferenceClient.Reference(PREDICTION.toString(),instrument,5,"SUCCEEDED",false,today.atTime(1,30).atZone(ZONE).toInstant().toString(),
    MODEL,"transformer-s3-test",today.minusDays(1).toString(),"10.000000",points(today));
 }
 private static Trade linkedTrade(LocalDate today,String reason){
  return new Trade(0,"SH600030",today,100,1010,500,"首笔",false,new PredictionRef(PREDICTION.toString(),null,null,reason,null));
 }

 @Test void linksOwnPredictionOnceAndRejectsForeignOrRuleViolationsWithoutWriting(){
  var f=new AuthDatabaseFixture();var db=f.jdbc();
  var today=LocalDate.now(ZONE);
  var client=mock(PredictionReferenceClient.class);
  var now=today.atTime(2,0).atZone(ZONE).toInstant();
  var gate=new SimulationPredictionGate(client,TOKEN,Clock.fixed(now,ZoneOffset.UTC));
  var store=new PersonalStorage(db,null,gate);
  var a=UUID.randomUUID();var b=UUID.randomUUID();user(f,a);user(f,b);
  var first=auth(a);var second=auth(b);
  doReturn(ApiResponse.success(reference("SH600030",today),"trace")).when(client).reference(PREDICTION.toString(),a.toString(),TOKEN);
  doReturn(new ApiResponse<>("RESOURCE_NOT_FOUND","预测记录不存在",null,"trace")).when(client).reference(PREDICTION.toString(),b.toString(),TOKEN);

  var requestId=UUID.randomUUID();
  var posted=store.append(first,new Batch(requestId,0,List.of(linkedTrade(today,"看好后续走势"))));
  assertEquals(1,posted.size());
  var stored=posted.get(0).prediction();
  assertNotNull(stored);
  assertEquals(PREDICTION.toString(),stored.predictionId());
  assertEquals(today.minusDays(1),stored.originDate());
  assertEquals(MODEL,stored.modelVersionId());
  assertEquals("看好后续走势",stored.reason());
  assertEquals(now,stored.recordedAt());
  // 重复点击：相同请求编号与相同数据返回已保存流水，不再调用预测服务。
  var replay=store.append(first,new Batch(requestId,0,List.of(linkedTrade(today,"看好后续走势"))));
  assertEquals(1,replay.size());
  assertEquals(stored,replay.get(0).prediction());
  verify(client,times(1)).reference(PREDICTION.toString(),a.toString(),TOKEN);
  // 相同请求编号不同数据拒绝（包含理由不同）。
  assertEquals("REVISION_CONFLICT",assertThrows(BusinessException.class,()->store.append(first,new Batch(requestId,0,List.of(linkedTrade(today,"不同理由"))))).code());
  // 过期 expected 拒绝，不重复写入。
  assertEquals("REVISION_CONFLICT",assertThrows(BusinessException.class,()->store.append(first,new Batch(UUID.randomUUID(),0,List.of(linkedTrade(today,"看好后续走势"))))).code());

  // 跨账号关联：B 用 A 的预测编号与理由被拒绝，B 账本保持为空。
  var cross=assertThrows(BusinessException.class,()->store.append(second,new Batch(UUID.randomUUID(),0,List.of(linkedTrade(today,"借用他人预测")))));
  assertEquals("SIMULATION_PREDICTION_INVALID",cross.code());
  assertTrue(store.trades(second).isEmpty());
  verify(client).reference(PREDICTION.toString(),b.toString(),TOKEN);

  // 股票不一致：不写入新流水。
  var wrongStock=new Trade(0,"SH600004",today,100,1010,500,"",false,new PredictionRef(PREDICTION.toString(),null,null,"理由",null));
  assertEquals("SIMULATION_PREDICTION_INSTRUMENT_MISMATCH",assertThrows(BusinessException.class,()->store.append(first,new Batch(UUID.randomUUID(),1,List.of(wrongStock)))).code());
  assertEquals(1,store.trades(first).size());
 }

 @Test void foreignEndpointNotFoundAndUnavailableKeepLedgerUntouched(){
  var f=new AuthDatabaseFixture();var db=f.jdbc();
  var today=LocalDate.now(ZONE);
  var client=mock(PredictionReferenceClient.class);
  var gate=new SimulationPredictionGate(client,TOKEN,Clock.fixed(today.atTime(2,0).atZone(ZONE).toInstant(),ZoneOffset.UTC));
  var store=new PersonalStorage(db,null,gate);
  var a=UUID.randomUUID();user(f,a);var first=auth(a);
  doThrow(new RuntimeException("network")).when(client).reference(PREDICTION.toString(),a.toString(),TOKEN);
  var row=linkedTrade(today,"理由");
  var error=assertThrows(BusinessException.class,()->store.append(first,new Batch(UUID.randomUUID(),0,List.of(row))));
  assertEquals("PREDICTION_SERVICE_UNAVAILABLE",error.code());
  assertTrue(store.trades(first).isEmpty());
  // 无关联旧流水仍可正常保存，不受预测服务影响。
  var plain=store.append(first,new Batch(UUID.randomUUID(),0,List.of(new Trade("SH600030",today,100,1010,500))));
  assertEquals(1,plain.size());
  assertNull(plain.get(0).prediction());
 }

 @Test void archiveKeepsPredictionReferenceAndReadsLegacySnapshotWithoutIt(){
  var f=new AuthDatabaseFixture();var db=f.jdbc();
  var today=LocalDate.now(ZONE);
  var client=mock(PredictionReferenceClient.class);
  var gate=new SimulationPredictionGate(client,TOKEN,Clock.fixed(today.atTime(2,0).atZone(ZONE).toInstant(),ZoneOffset.UTC));
  var store=new PersonalStorage(db,null,gate);
  var a=UUID.randomUUID();user(f,a);var first=auth(a);
  doReturn(ApiResponse.success(reference("SH600030",today),"trace")).when(client).reference(PREDICTION.toString(),a.toString(),TOKEN);
  store.append(first,new Batch(UUID.randomUUID(),0,List.of(linkedTrade(today,"归档前理由"))));
  var acct=store.account(first);
  var tx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
  // Reset now records SIMULATION_LEDGER_RESET in the same transaction as the archive.
  var archive=tx.execute(s->store.reset(first,new ResetInput(UUID.randomUUID(),1,acct.revision())));
  var detail=store.archive(first,archive.archiveId());
  assertEquals(1,detail.trades().size());
  var kept=detail.trades().get(0).prediction();
  assertNotNull(kept);
  assertEquals(PREDICTION.toString(),kept.predictionId());
  assertEquals("归档前理由",kept.reason());
  assertEquals(today.minusDays(1),kept.originDate());
  assertTrue(store.trades(first).isEmpty());
  // 旧格式归档（无 prediction 字段）仍可读取。
  var legacyId=UUID.randomUUID();
  db.update("INSERT INTO simulation_archive(archive_id,user_id,request_id,request_hash,initial_cash_fen,trade_count,effective_trade_count,snapshot_json,created_at) VALUES(?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP(3))",
    legacyId.toString(),a.toString(),UUID.randomUUID().toString(),"0".repeat(64),null,1,1,
    "[{\"seq\":1,\"id\":\"SH600030\",\"date\":\""+today+"\",\"qty\":100,\"price\":1010,\"fee\":500,\"note\":\"旧归档\",\"voided\":false}]");
  var legacy=store.archive(first,legacyId);
  assertEquals(1,legacy.trades().size());
  assertNull(legacy.trades().get(0).prediction());
  assertEquals("旧归档",legacy.trades().get(0).note());
 }
}
