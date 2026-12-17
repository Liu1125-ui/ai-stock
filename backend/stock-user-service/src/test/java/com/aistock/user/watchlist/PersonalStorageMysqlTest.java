package com.aistock.user.watchlist;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.session.Identity;
import com.aistock.common.BusinessException;
import java.util.*;
import java.time.LocalDate;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.*;
import static com.aistock.user.watchlist.PersonalStorage.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@Tag("mysql")
class PersonalStorageMysqlTest {
 @Test void labelsAndLedgerArePrivateAndAtomic(){
  var f=new AuthDatabaseFixture();
  var db=f.jdbc();
  var store=new PersonalStorage(db);
  var tx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
  var a=UUID.randomUUID(); var b=UUID.randomUUID();
  var first=new UsernamePasswordAuthenticationToken(new Identity(a,"USER",false,1),null);
  var second=new UsernamePasswordAuthenticationToken(new Identity(b,"USER",false,1),null);
  var repo=new WatchlistRepository(db);
  for(var user:List.of(a,b)){
   new WatchlistMysqlTest().user(f,user);
   repo.add(user,"SH600030",f.clock().instant());
  }
  var tag=new Label("SH600030","银行观察",true);
  tx.executeWithoutResult(s->store.update(first,List.of(tag)));
  assertEquals(List.of(tag),new PersonalStorage(db).labels(first));
  assertTrue(store.labels(second).isEmpty());
  assertThrows(BusinessException.class,()->tx.executeWithoutResult(s->store.update(first,List.of(
   new Label("SH600030",null,false),new Label("SH600004","测试",null)))));
  assertEquals(List.of(tag),store.labels(first));
  var trade=new Trade("SH600030",LocalDate.of(2025,5,7),100,3100,500);
  var batch=new Batch(UUID.randomUUID(),0,List.of(trade));
  for(int i=0;i<2;i++)assertEquals(List.of(trade),plain(tx.execute(s->store.append(first,batch))));
  assertThrows(BusinessException.class,()->tx.executeWithoutResult(s->store.append(first,new Batch(UUID.randomUUID(),0,List.of(trade)))));
  assertTrue(store.trades(second).isEmpty());
  repo.delete(a,"SH600030");
  assertTrue(store.labels(first).isEmpty());
  assertEquals(List.of(trade),plain(new PersonalStorage(db).trades(first)));
 }
 private UsernamePasswordAuthenticationToken auth(UUID id){return new UsernamePasswordAuthenticationToken(new Identity(id,"USER",false,1),null);}
 private void user(AuthDatabaseFixture f,UUID id){new WatchlistMysqlTest().user(f,id);}
 private static List<Trade> plain(List<Trade> rows){return rows.stream().map(t->new Trade(t.id(),t.date(),t.qty(),t.price(),t.fee(),t.note())).toList();}
 private TransactionTemplate tx(javax.sql.DataSource source){return new TransactionTemplate(new DataSourceTransactionManager(source));}
 @Test void accountIsScopedVersionedAndEditableOnlyWhileEmpty(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); var b=UUID.randomUUID(); user(f,a); user(f,b);
  var first=auth(a); var second=auth(b);
  var empty=store.account(first);
  assertNull(empty.initialCashFen()); assertEquals(0,empty.revision()); assertEquals(0,empty.tradeCount());
  assertTrue(empty.initialCashEditable()); assertEquals(MAX_INITIAL_CASH_FEN,empty.maxInitialCashFen());
  var set=transaction.execute(s->store.setAccount(first,new AccountUpdate(1_000_000L,0)));
  assertEquals(1_000_000L,set.initialCashFen()); assertEquals(1,set.revision()); assertTrue(set.initialCashEditable());
  var stale=assertThrows(BusinessException.class,()->transaction.execute(s->store.setAccount(first,new AccountUpdate(2_000_000L,0))));
  assertEquals("REVISION_CONFLICT",stale.code());
  var updated=transaction.execute(s->store.setAccount(first,new AccountUpdate(2_000_000L,1)));
  assertEquals(2_000_000L,updated.initialCashFen()); assertEquals(2,updated.revision());
  var cleared=transaction.execute(s->store.setAccount(first,new AccountUpdate(null,2)));
  assertNull(cleared.initialCashFen()); assertEquals(3,cleared.revision());
  assertThrows(BusinessException.class,()->transaction.execute(s->store.setAccount(first,new AccountUpdate(0L,3))));
  assertThrows(BusinessException.class,()->transaction.execute(s->store.setAccount(first,new AccountUpdate(MAX_INITIAL_CASH_FEN+1,3))));
  assertThrows(BusinessException.class,()->transaction.execute(s->store.setAccount(first,new AccountUpdate(1L,-1))));
  var untouched=transaction.execute(s->store.setAccount(second,new AccountUpdate(null,0)));
  assertNull(untouched.initialCashFen()); assertEquals(0,untouched.revision());
  assertNull(store.account(second).initialCashFen());
 }
 @Test void cashIsEnforcedOnAppendAndInitialCashLocksAfterFirstTrade(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); user(f,a); var first=auth(a);
  transaction.executeWithoutResult(s->store.setAccount(first,new AccountUpdate(100_500L,0)));
  var buy=new Trade("SH600030",LocalDate.of(2025,5,7),100,1000,500);
  var firstBatch=new Batch(UUID.randomUUID(),0,List.of(buy));
  assertEquals(List.of(buy),plain(transaction.execute(s->store.append(first,firstBatch))));
  assertEquals(List.of(buy),plain(transaction.execute(s->store.append(first,firstBatch))));
  var locked=assertThrows(BusinessException.class,()->transaction.execute(s->store.setAccount(first,new AccountUpdate(200_000L,1))));
  assertEquals("SIMULATION_ACCOUNT_LOCKED",locked.code());
  var account=store.account(first);
  assertEquals(1,account.tradeCount()); assertFalse(account.initialCashEditable()); assertEquals(100_500L,account.initialCashFen());
  var tooBig=new Trade("SH600004",LocalDate.of(2025,5,8),100,1000,0);
  var insufficient=assertThrows(BusinessException.class,()->transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),1,List.of(tooBig)))));
  assertEquals("SIMULATION_CASH_INSUFFICIENT",insufficient.code());
  assertEquals(List.of(buy),plain(store.trades(first)));
  var sell=new Trade("SH600030",LocalDate.of(2025,5,8),-100,1100,600);
  assertEquals(2,transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),1,List.of(sell)))).size());
  var nextBuy=new Trade("SH600004",LocalDate.of(2025,5,9),100,1000,0);
  assertEquals(3,transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),2,List.of(nextBuy)))).size());
 }
 @Test void existingLedgerWithoutInitialCashKeepsOldBehaviorAndCannotSetLater(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); user(f,a); var first=auth(a);
  var buy=new Trade("SH600030",LocalDate.of(2025,5,7),100,3100,500);
  assertEquals(List.of(buy),plain(transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),0,List.of(buy))))));
  var account=store.account(first);
  assertNull(account.initialCashFen()); assertEquals(0,account.revision()); assertEquals(1,account.tradeCount()); assertFalse(account.initialCashEditable());
  var locked=assertThrows(BusinessException.class,()->transaction.execute(s->store.setAccount(first,new AccountUpdate(100_000L,0))));
  assertEquals("SIMULATION_ACCOUNT_LOCKED",locked.code());
  assertNull(store.account(first).initialCashFen());
 }
 @Test void firstCashSettingAndFirstTradeSerializeOnTheSameOwnerLock()throws Exception{
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var a=UUID.randomUUID(); user(f,a); var first=auth(a);
  var buy=new Trade("SH600030",LocalDate.of(2025,5,7),100,900,0);
  var pool=Executors.newFixedThreadPool(2);
  var barrier=new CyclicBarrier(2);
  try{
   var set=pool.submit(()->{
    barrier.await();
    try{return (Object)tx(db.getDataSource()).execute(s->store.setAccount(first,new AccountUpdate(100_000L,0)));}
    catch(BusinessException error){return error;}
   });
   var append=pool.submit(()->{
    barrier.await();
    try{return (Object)tx(db.getDataSource()).execute(s->store.append(first,new Batch(UUID.randomUUID(),0,List.of(buy))));}
    catch(BusinessException error){return error;}
   });
   var setResult=set.get(15,TimeUnit.SECONDS);
   var appendResult=append.get(15,TimeUnit.SECONDS);
   assertInstanceOf(List.class,appendResult);
   assertEquals(1,((List<?>)appendResult).size());
   boolean setSucceeded=setResult instanceof Account;
   if(setSucceeded){assertEquals(100_000L,((Account)setResult).initialCashFen());}
   else{assertEquals("SIMULATION_ACCOUNT_LOCKED",((BusinessException)setResult).code());}
   var account=store.account(first);
   assertEquals(1,account.tradeCount()); assertFalse(account.initialCashEditable());
   if(setSucceeded)assertEquals(Long.valueOf(100_000L),account.initialCashFen());
   else assertNull(account.initialCashFen());
  }finally{pool.shutdownNow();}
 }
 @Test void notesAndVoidOnlyLastEffectiveKeepLedgerHistory(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); user(f,a); var first=auth(a);
  transaction.executeWithoutResult(s->store.setAccount(first,new AccountUpdate(500_000L,0)));
  var buy1=new Trade(0,"SH600030",LocalDate.of(2025,5,7),100,1000,500,"第一笔",false);
  var buy2=new Trade(0,"SH600004",LocalDate.of(2025,5,8),100,2000,0,"第二笔",false);
  var rows1=transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),0,List.of(buy1))));
  assertEquals("第一笔",rows1.get(0).note()); assertEquals(1,rows1.get(0).seq()); assertFalse(rows1.get(0).voided());
  var rows2=transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),1,List.of(buy2))));
  assertEquals(2,rows2.size());
  var notLast=assertThrows(BusinessException.class,()->transaction.execute(s->store.voidTrade(first,UUID.randomUUID(),1)));
  assertEquals("REVISION_CONFLICT",notLast.code());
  var void2=UUID.randomUUID();
  var afterVoid2=transaction.execute(s->store.voidTrade(first,void2,2));
  assertEquals(2,afterVoid2.size()); assertFalse(afterVoid2.get(0).voided()); assertTrue(afterVoid2.get(1).voided());
  assertEquals(afterVoid2,transaction.execute(s->store.voidTrade(first,void2,2)));
  assertEquals("REQUEST_CONFLICT",assertThrows(BusinessException.class,()->transaction.execute(s->store.voidTrade(first,void2,1))).code());
  var afterVoid1=transaction.execute(s->store.voidTrade(first,UUID.randomUUID(),1));
  assertTrue(afterVoid1.get(0).voided()); assertTrue(afterVoid1.get(1).voided());
  var account=store.account(first);
  assertEquals(2,account.tradeCount()); assertFalse(account.initialCashEditable());
  var buy3=new Trade(0,"SH600004",LocalDate.of(2025,5,9),100,3000,0,"第三笔",false);
  var rows3=transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),2,List.of(buy3))));
  assertEquals(3,rows3.size()); assertFalse(rows3.get(2).voided()); assertEquals("第三笔",rows3.get(2).note());
  assertEquals(1,store.trades(first).stream().filter(t->!t.voided()).count());
 }
 @Test void resetArchivesSnapshotClearsActiveAndIsIdempotent(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); var b=UUID.randomUUID(); user(f,a); user(f,b);
  var first=auth(a); var second=auth(b);
  transaction.executeWithoutResult(s->store.setAccount(first,new AccountUpdate(200_000L,0)));
  var buy1=new Trade(0,"SH600030",LocalDate.of(2025,5,7),100,1000,500,"保留备注",false);
  var buy2=new Trade(0,"SH600004",LocalDate.of(2025,5,8),100,500,0,"将被作废",false);
  transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),0,List.of(buy1))));
  transaction.execute(s->store.append(first,new Batch(UUID.randomUUID(),1,List.of(buy2))));
  transaction.execute(s->store.voidTrade(first,UUID.randomUUID(),2));
  var resetId=UUID.randomUUID();
  var summary=transaction.execute(s->store.reset(first,new ResetInput(resetId,2,1)));
  assertEquals(2,summary.tradeCount()); assertEquals(1,summary.effectiveTradeCount()); assertEquals(200_000L,summary.initialCashFen());
  var after=store.account(first); assertNull(after.initialCashFen()); assertEquals(2,after.revision()); assertEquals(0,after.tradeCount()); assertTrue(after.initialCashEditable());
  assertTrue(store.trades(first).isEmpty());
  assertEquals(List.of(summary),store.archives(first));
  var detail=store.archive(first,summary.archiveId());
  assertEquals(200_000L,detail.initialCashFen()); assertEquals(2,detail.trades().size());
  assertEquals("保留备注",detail.trades().get(0).note()); assertTrue(detail.trades().get(1).voided());
  assertThrows(BusinessException.class,()->store.archive(second,summary.archiveId()));
  assertEquals(summary,transaction.execute(s->store.reset(first,new ResetInput(resetId,2,1))));
  assertEquals("REQUEST_CONFLICT",assertThrows(BusinessException.class,()->transaction.execute(s->store.reset(first,new ResetInput(resetId,1,1)))).code());
  var newCash=transaction.execute(s->store.setAccount(first,new AccountUpdate(300_000L,2)));
  assertEquals(300_000L,newCash.initialCashFen()); assertEquals(3,newCash.revision());
  assertEquals(summary,transaction.execute(s->store.reset(first,new ResetInput(resetId,2,1))));
  assertEquals(300_000L,store.account(first).initialCashFen());
  assertEquals("SIMULATION_LEDGER_EMPTY",assertThrows(BusinessException.class,()->transaction.execute(s->store.reset(first,new ResetInput(UUID.randomUUID(),0,3)))).code());
  assertEquals("REVISION_CONFLICT",assertThrows(BusinessException.class,()->transaction.execute(s->store.reset(first,new ResetInput(UUID.randomUUID(),1,3)))).code());
 }
 @Test void csvImportPreflightsAppliesIdempotentlyAndRejectsInvalidRows(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); var b=UUID.randomUUID(); user(f,a); user(f,b);
  var first=auth(a); var second=auth(b);
  transaction.executeWithoutResult(s->store.setAccount(first,new AccountUpdate(200_000L,0)));
  String csv=String.join("\n",
   "日期,股票,股数(负数为卖出),成交价(元),费用(元),备注",
   "2025-05-07,SH600030,100,10.00,5.00,\"突破,买入 \"\"A\"\"\"",
   "2025-05-08,SH600004,100,5.00,0,回调");
  var preview=store.previewImport(first,csv);
  assertTrue(preview.valid()); assertEquals(2,preview.rowCount()); assertEquals(0,preview.expectedRows()); assertEquals(1,preview.expectedAccountRevision());
  assertEquals("突破,买入 \"A\"",preview.rows().get(0).note());
  var req=UUID.randomUUID();
  var receipt=transaction.execute(s->store.importTrades(first,new ImportInput(req,0,1,csv)));
  assertEquals("IMPORTED",receipt.state()); assertEquals(2,receipt.createdCount()); assertEquals(2,receipt.rowsAfter()); assertEquals(200_000L,receipt.initialCashFen());
  assertEquals(receipt,transaction.execute(s->store.importTrades(first,new ImportInput(req,0,1,csv))));
  assertEquals(receipt,store.importOperation(first,req));
  var rows=store.trades(first); assertEquals(2,rows.size());
  assertEquals("突破,买入 \"A\"",rows.get(0).note()); assertEquals("回调",rows.get(1).note()); assertFalse(rows.get(0).voided());
  assertEquals(2,store.account(first).tradeCount()); assertFalse(store.account(first).initialCashEditable());
  assertEquals("REQUEST_CONFLICT",assertThrows(BusinessException.class,()->transaction.execute(s->store.importTrades(first,new ImportInput(req,0,1,csv.replace("回调","另一笔"))))).code());
  assertEquals("SIMULATION_LEDGER_NOT_EMPTY",assertThrows(BusinessException.class,()->transaction.execute(s->store.importTrades(first,new ImportInput(UUID.randomUUID(),0,1,csv)))).code());
  assertFalse(store.previewImport(first,csv).valid());
  assertThrows(BusinessException.class,()->store.importOperation(second,req));
  var oldHeader="日期,股票,股数(负数为卖出),成交价(元),费用(元)\n2025-05-09,SH600030,100,10.00,5.00";
  var oldPreview=store.previewImport(second,oldHeader);
  assertTrue(oldPreview.valid()); assertEquals("",oldPreview.rows().get(0).note());
 }
 @Test void csvImportRejectsCashOverdraftAndBadRowsWithoutWriting(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc(); var store=new PersonalStorage(db);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); user(f,a); var first=auth(a);
  transaction.executeWithoutResult(s->store.setAccount(first,new AccountUpdate(50_000L,0)));
  String overdraft="日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n2025-05-07,SH600030,100,10.00,5.00,超额";
  var preview=store.previewImport(first,overdraft);
  assertFalse(preview.valid()); assertTrue(preview.errors().stream().anyMatch(e->e.message().contains("现金不足")));
  var invalid=assertThrows(BusinessException.class,()->transaction.execute(s->store.importTrades(first,new ImportInput(UUID.randomUUID(),0,1,overdraft))));
  assertEquals("SIMULATION_IMPORT_INVALID",invalid.code());
  assertTrue(store.trades(first).isEmpty()); assertEquals(0,store.account(first).tradeCount());
  String oversell="日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n2025-05-07,SH600030,100,10.00,5.00,买入\n2025-05-08,SH600030,-200,11.00,5.00,超卖";
  assertFalse(store.previewImport(first,oversell).valid());
  String badRows="日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n2025-13-40,SH600030,0,-1.234,0,坏行";
  var badPreview=store.previewImport(first,badRows);
  assertFalse(badPreview.valid()); assertTrue(badPreview.errors().size()>=1);
  assertThrows(BusinessException.class,()->transaction.execute(s->store.importTrades(first,new ImportInput(UUID.randomUUID(),0,1,badRows))));
  assertTrue(store.trades(first).isEmpty());
 }
 @Test void marketGateRunsOnlyForNewRowsAndFailurePreventsInsert(){
  var f=new AuthDatabaseFixture(); var db=f.jdbc();
  var gate=mock(SimulationMarketGate.class);
  var store=new PersonalStorage(db,gate);
  var transaction=tx(db.getDataSource());
  var a=UUID.randomUUID(); user(f,a); var first=auth(a);
  transaction.executeWithoutResult(s->store.setAccount(first,new AccountUpdate(500_000L,0)));
  var buy=new Trade(0,"SH600030",LocalDate.of(2025,5,7),100,1000,0,"",false);
  var batch=new Batch(UUID.randomUUID(),0,List.of(buy));
  assertEquals(1,transaction.execute(s->store.append(first,batch)).size());
  verify(gate,times(1)).validate(anyList());
  assertEquals(1,transaction.execute(s->store.append(first,batch)).size());
  verify(gate,times(1)).validate(anyList());
  doThrow(new BusinessException("SIMULATION_MARKET_RULE_VIOLATION","成交价不在当日区间",HttpStatus.UNPROCESSABLE_ENTITY)).when(gate).validate(anyList());
  var next=new Batch(UUID.randomUUID(),1,List.of(new Trade(0,"SH600004",LocalDate.of(2025,5,8),100,1000,0,"",false)));
  var error=assertThrows(BusinessException.class,()->transaction.execute(s->store.append(first,next)));
  assertEquals("SIMULATION_MARKET_RULE_VIOLATION",error.code());
  assertEquals(1,store.trades(first).size());
 }
}
