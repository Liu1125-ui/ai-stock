package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.common.ApiResponse;
import com.aistock.user.strategy.StrategyReviewSnapshotService;
import com.aistock.user.strategy.StrategyService;
import com.aistock.user.strategy.StrategySnapshotClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.PersonalStorage.AccountUpdate;
import com.aistock.user.watchlist.PersonalStorage.Batch;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Tag("mysql")
class SimulationOrdersMysqlTest {
 static final String TOKEN="service-token";
 AuthDatabaseFixture fixture;
 JdbcTemplate db;
 PersonalStorage store;
 TransactionTemplate plainTx;
 SimulationTradingCalendar calendar;
 SimulationOrderMarket market;
 TestClock clock;
 SimulationOrders orders;

 static final class TestClock extends Clock {
  private final AtomicReference<Instant> instant;
  private final ZoneId zone;
  TestClock(Instant initial){this(new AtomicReference<>(initial),ZoneOffset.UTC);}
  private TestClock(AtomicReference<Instant> instant,ZoneId zone){this.instant=instant;this.zone=zone;}
  void set(String iso){instant.set(Instant.parse(iso));}
  @Override public ZoneId getZone(){return zone;}
  @Override public Clock withZone(ZoneId zone){return new TestClock(instant,zone);}
  @Override public Instant instant(){return instant.get();}
 }

 @BeforeEach void setup(){
  fixture=new AuthDatabaseFixture();db=fixture.jdbc();
  store=new PersonalStorage(db);
  plainTx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
  calendar=mock(SimulationTradingCalendar.class);
  market=mock(SimulationOrderMarket.class);
  clock=new TestClock(Instant.parse("2025-05-07T02:00:00Z"));
  orders=newOrders(true,true);
 }
 SimulationOrders newOrders(boolean enabled,boolean settleEnabled){return new SimulationOrders(db,store,calendar,market,clock,enabled,settleEnabled);}
 void user(UUID id){new WatchlistMysqlTest().user(fixture,id);}
 UsernamePasswordAuthenticationToken auth(UUID id){return new UsernamePasswordAuthenticationToken(new Identity(id,"USER",false,1),null);}
 UUID id(int value){return UUID.fromString(String.format("00000000-0000-4000-8000-%012d",value));}
 void setCash(UUID owner,long fen){
  plainTx.executeWithoutResult(s->store.setAccount(auth(owner),new AccountUpdate(fen,store.account(auth(owner)).revision())));
 }
 SimulationOrders.Order submit(UUID owner,UUID orderId,String instrument,int side,int qty,int limit){
  return orders.submit(auth(owner),new SimulationOrders.OrderInput(orderId,instrument,side,qty,limit));
 }
 List<Trade> manual(UUID owner,Trade trade){
  int expected=store.trades(auth(owner)).size();
  return plainTx.execute(s->store.append(auth(owner),new Batch(UUID.randomUUID(),expected,List.of(trade))));
 }
 void marketSays(SimulationOrderMarket.Kind kind,Integer open){
  when(market.check(anyString(),any(),any())).thenReturn(new SimulationOrderMarket.Check(kind,open,null));
 }
 String code(org.junit.jupiter.api.function.Executable action){
  return assertThrows(BusinessException.class,action).code();
 }

 @Test void historicalReviewUsesDatedInputsAndRejectsAnotherAccount() {
  UUID owner=id(1), other=id(2);
  user(owner);
  user(other);
  setCash(owner,200_000L);
  String strategy=id(99).toString();
  LocalDate reviewDate=LocalDate.of(2025,5,6);
  var manager=new DataSourceTransactionManager(db.getDataSource());
  var mapper=new ObjectMapper().findAndRegisterModules();
  var quoteClient=mock(StrategySnapshotClient.class);
  var strategies=new StrategyService(db,manager,clock,mapper,store,null,null,null,TOKEN);
  org.springframework.test.util.ReflectionTestUtils.setField(strategies,"snapshotClient",quoteClient);
  var snapshots=new StrategyReviewSnapshotService(db,manager,mapper,clock,null,TOKEN);
  when(quoteClient.effectiveQuote("SH600030","2025-05-06",TOKEN)).thenReturn(ApiResponse.success(
    new StrategySnapshotClient.EffectiveQuote("SH600030","AVAILABLE","2025-05-06","11.00",
      null,null,null,null,"fixture","historical",false,false,null,null),"test"));

  plainTx.executeWithoutResult(status->{
   db.update("""
     INSERT INTO investment_strategy(user_id,strategy_id,name,target_ids_json,current_version,created_at,updated_at)
     VALUES(?,?, 'review fixture', '["SH600030"]', 2, '2025-05-01', '2025-05-07')
     """,owner.toString(),strategy);
   for(int version=1;version<=2;version++){
    String effective=version==1?"2025-05-01 00:00:00":"2025-05-06 16:00:00";
    db.update("""
      INSERT INTO investment_strategy_version(user_id,strategy_id,version_no,entry_plan_json,exit_plan_json,
        risk_limits_json,condition_tree_json,effective_at,created_at)
      VALUES(?,?,?,'{}','{}','{}','{}',?,?)
      """,owner.toString(),strategy,version,effective,effective);
   }
   db.update("""
     INSERT INTO strategy_execution(execution_id,user_id,strategy_id,strategy_version,side,qty,price_fen,
        trade_date,created_at,instrument_id)
     VALUES(?,?,?,1,1,100,1000,'2025-05-06','2025-05-06 08:00:00','SH600030')
     """,id(91).toString(),owner.toString(),strategy);
   db.update("""
     INSERT INTO strategy_execution(execution_id,user_id,strategy_id,strategy_version,side,qty,price_fen,
        trade_date,created_at,instrument_id,corrected_from_id)
     VALUES(?,?,?,1,1,100,2000,'2025-05-06','2025-05-07 01:00:00','SH600030',?)
     """,id(92).toString(),owner.toString(),strategy,id(91).toString());

   db.update("""
     INSERT INTO simulation_order(order_id,user_id,instrument_id,side,qty,limit_price_fen,
       status,submitted_date,target_date,created_at,updated_at,strategy_id)
     VALUES(?,?, 'SH600030',-1,100,1100,'CANCELLED','2025-05-05','2025-05-06',
       '2025-05-05 10:00:00','2025-05-07 01:00:00',?)
     """,id(93).toString(),owner.toString(),strategy);
   var inputs=strategies.prepareSnapshotInputs(owner,strategy,reviewDate);
   assertTrue(inputs.settlementPending());
   assertEquals(1100L,inputs.closePriceFenByStock().get("SH600030"));
   var snapshot=snapshots.generateSnapshot(owner,strategy,reviewDate,inputs.marketVersionId(),
       inputs.closePriceFenByStock(),inputs.settlementPending(),null);
   assertEquals("WAITING_SETTLEMENT",snapshot.state());
   assertEquals(1,snapshot.strategyVersion());
   assertEquals(10_000L,snapshot.summary().floatingPnlFen());
   assertEquals(List.of(id(91).toString()),snapshot.summary().executionIds());
   assertThrows(BusinessException.class,()->strategies.prepareSnapshotInputs(other,strategy,reviewDate));
   assertTrue(snapshots.listSnapshots(other,strategy,reviewDate).isEmpty());
   status.setRollbackOnly();
  });
 }

 @Test void intradaySellChecksFreshBidAndLimitsWithoutUsingDailyOpen() {
  UUID owner=id(1);
  user(owner);
  setCash(owner,500_000L);
  LocalDate today=LocalDate.of(2025,5,7);
  manual(owner,new Trade(0,"SH600030",today.minusDays(1),200,1000,0,"隔离昨仓",false));
  manual(owner,new Trade(0,"SH600030",today,100,1000,0,"隔离今仓",false));
  when(calendar.fetchConfirmedOpenDates(today,today)).thenReturn(Optional.of(List.of(today)));
  var quotes=mock(SimulationIntradayQuote.class);
  when(quotes.enabled()).thenReturn(true);
  orders.setIntradayQuote(quotes);
  when(quotes.bestBid(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",1200,500,clock.instant().minusSeconds(1))));
  assertEquals("SIMULATION_ORDER_SHARES_INSUFFICIENT",
    code(()->submit(owner,id(151),"SH600030",-1,300,1100)));
  var queued=submit(owner,id(152),"SH600030",-1,100,1100);
  assertEquals(today,queued.targetDate());
  assertEquals("INTRADAY_WAITING_QUOTE",queued.reasonCode());
  clock.set("2025-05-07T02:00:03Z");
  when(quotes.bestBid(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",1099,500,clock.instant())));
  assertEquals("INTRADAY_LIMIT_NOT_MET",orders.settleMine(auth(owner)).get(0).reasonCode());
  when(quotes.bestBid(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",1100,99,clock.instant())));
  assertEquals("INTRADAY_INSUFFICIENT_BID",orders.settleMine(auth(owner)).get(0).reasonCode());
  when(quotes.bestBid(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",1100,100,clock.instant())));
  var filled=orders.settleMine(auth(owner)).get(0);
  assertEquals("FILLED",filled.status());
  assertEquals(1100,filled.filledPriceFen());
  var immediate=submit(owner,id(153),"SH600030",-1,100,1100);
  assertEquals("FILLED",immediate.status());
  assertEquals("FILLED",submit(owner,id(153),"SH600030",-1,100,1100).status());
  assertEquals(4,store.trades(auth(owner)).size());
  assertEquals("SIMULATION_ORDER_SHARES_INSUFFICIENT",
    code(()->submit(owner,id(154),"SH600030",-1,100,1100)));
  verifyNoInteractions(market);
 }

 @Test void intradayBuyUsesAskDebitsActualCostAndPreservesTPlusOne() {
  UUID owner=id(1);
  user(owner);
  setCash(owner,500_000L);
  LocalDate today=LocalDate.of(2025,5,7);
  when(calendar.fetchConfirmedOpenDates(today,today)).thenReturn(Optional.of(List.of(today)));
  var quotes=mock(SimulationIntradayQuote.class);
  when(quotes.enabled()).thenReturn(true);
  orders.setIntradayQuote(quotes);
  when(quotes.bestAsk(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",1001,100,clock.instant())));
  var waiting=submit(owner,id(155),"SH600030",1,100,1000);
  assertEquals("INTRADAY_LIMIT_NOT_MET",waiting.reasonCode());
  assertEquals(100_501L,store.account(auth(owner)).frozenCashFen());
  when(quotes.bestAsk(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",990,99,clock.instant())));
  assertEquals("INTRADAY_INSUFFICIENT_BID",orders.settleMine(auth(owner)).get(0).reasonCode());
  when(quotes.bestAsk(eq("SH600030"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SH600030",990,100,clock.instant())));
  var filled=orders.settleMine(auth(owner)).get(0);
  assertEquals("FILLED",filled.status());
  assertEquals(990,filled.filledPriceFen());
  assertEquals(501,filled.filledFeeFen());
  assertEquals(0,store.account(auth(owner)).frozenCashFen());
  var bought=store.trades(auth(owner)).get(0);
  assertEquals(today,bought.date());
  assertEquals(99_501,(long)bought.price()*bought.qty()+bought.fee());
  assertEquals("SIMULATION_ORDER_SHARES_INSUFFICIENT",
    code(()->submit(owner,id(156),"SH600030",-1,100,990)));
  var immediate=submit(owner,id(157),"SH600030",1,100,1000);
  assertEquals("FILLED",immediate.status());
  assertEquals("FILLED",submit(owner,id(157),"SH600030",1,100,1000).status());
  assertEquals(2,store.trades(auth(owner)).size());
  verify(quotes,never()).bestBid(anyString(),any());
  verifyNoInteractions(market);
 }

 @Test void convertsPostCutoffWaitingSellAndPreCutoffBuyToIntradaySafely() {
  UUID owner=id(1);
  UUID other=id(2);
  user(owner);
  user(other);
  setCash(owner,500_000L);
  LocalDate submitDay=LocalDate.of(2025,5,6);
  LocalDate today=LocalDate.of(2025,5,7);
  // Seed yesterday's holding for sell order (SZ300921-style case).
  manual(owner,new Trade(0,"SZ300921",submitDay.minusDays(1),200,1500,0,"隔离昨仓",false));
  clock.set("2025-05-06T14:28:00Z"); // 22:28 CST -> next-open sell
  var sell=submit(owner,id(201),"SZ300921",-1,200,1696);
  assertFalse(sell.intradayOrder());
  var buy=submit(owner,id(202),"SH600030",1,100,1000);
  assertFalse(buy.intradayOrder());

  // Move into 2025-05-07 13:15 CST (continuous afternoon session, past 09:30 cutoff).
  clock.set("2025-05-07T05:15:00Z");
  when(calendar.fetchConfirmedOpenDates(today,today)).thenReturn(Optional.of(List.of(today)));
  when(calendar.resolveNextTradingDay(submitDay,today)).thenReturn(Optional.of(today));
  when(market.check("SZ300921",today,today)).thenReturn(new SimulationOrderMarket.Check(SimulationOrderMarket.Kind.NOT_PUBLISHED,null,"目标日行情尚未发布"));
  when(market.check("SH600030",today,today)).thenReturn(new SimulationOrderMarket.Check(SimulationOrderMarket.Kind.READY,995,null,"v1"));
  var quotes=mock(SimulationIntradayQuote.class);
  when(quotes.enabled()).thenReturn(true);
  // Pre-conversion quote MUST NOT match!
  Instant beforeConvert=clock.instant().minusSeconds(3);
  when(quotes.bestBid(eq("SZ300921"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SZ300921",1750,500,beforeConvert)));
  orders.setIntradayQuote(quotes);

  // Market READY rejects conversion for SH600030.
  assertEquals("SIMULATION_ORDER_NOT_CONVERTIBLE",code(()->orders.convertToIntraday(auth(owner),id(202))));
  // Foreign user cannot convert owner's order.
  assertEquals("RESOURCE_NOT_FOUND",code(()->orders.convertToIntraday(auth(other),id(201))));

  // Convert SZ300921 while daily bar is NOT_PUBLISHED: preserves orderId, qty, limit, freeze; records audit fields.
  var converted=orders.convertToIntraday(auth(owner),id(201));
  assertEquals(id(201).toString(),converted.orderId());
  assertEquals(200,converted.qty());
  assertEquals(1696,converted.limitPriceFen());
  assertTrue(converted.intradayOrder());
  assertEquals("NEXT_OPEN",converted.convertedFromMode());
  assertNotNull(converted.convertedToIntradayAt());
  assertEquals(today,converted.targetDate());
  assertEquals("PENDING",converted.status());
  assertEquals("INTRADAY_WAITING_QUOTE",converted.reasonCode());
  // Repeated conversion click is idempotent.
  var repeated=orders.convertToIntraday(auth(owner),id(201));
  assertEquals(converted.convertedToIntradayAt(),repeated.convertedToIntradayAt());
  assertEquals("INTRADAY_WAITING_QUOTE",repeated.reasonCode());

  // Now simulate a post-conversion valid bid and verify single fill & no double trade.
  clock.set("2025-05-07T05:15:05Z");
  when(quotes.bestBid(eq("SZ300921"),any(Instant.class))).thenReturn(Optional.of(
    new SimulationIntradayQuote.Bid("SZ300921",1710,200,clock.instant())));
  var settledList=orders.settleMine(auth(owner));
  var settled=settledList.stream().filter(o->o.orderId().equals(id(201).toString())).findFirst().orElseThrow();
  var dailyFilled=settledList.stream().filter(o->o.orderId().equals(id(202).toString())).findFirst().orElseThrow();
  assertEquals("FILLED",settled.status());
  assertEquals(1710,settled.filledPriceFen());
  assertEquals("FILLED",dailyFilled.status());
  assertEquals(995,dailyFilled.filledPriceFen());
  assertEquals(3,store.trades(auth(owner)).size()); // 1 seed buy + 1 converted intraday sell + 1 unconverted daily buy
  // Calling convert again on filled converted order returns same order idempotently.
  assertEquals("FILLED",orders.convertToIntraday(auth(owner),id(201)).status());

  // Verify pre-cutoff buy order (submitted today 2025-05-07 morning? -> submit new order outside continuous session or reset target=tomorrow)
  // Submit a buy order targeting 2025-05-08, convert during 2025-05-07 afternoon -> closes out cleanly on 15:00 close!
  clock.set("2025-05-07T05:16:00Z");
  when(quotes.enabled()).thenReturn(false);
  var preCutoffBuy=submit(owner,id(203),"SH600030",1,100,1000);
  assertFalse(preCutoffBuy.intradayOrder());
  when(quotes.enabled()).thenReturn(true);
  when(quotes.bestAsk(eq("SH600030"),any(Instant.class))).thenReturn(Optional.empty());
  var convBuy=orders.convertToIntraday(auth(owner),id(203));
  assertTrue(convBuy.intradayOrder());
  assertEquals("NEXT_OPEN",convBuy.convertedFromMode());
  assertEquals(100_501L,convBuy.reserveCashFen());
  // Advance past 15:00 close -> expires and releases cash freeze.
  clock.set("2025-05-07T07:00:00Z");
  var expiredBuy=orders.settleMine(auth(owner)).stream().filter(o->o.orderId().equals(id(203).toString())).findFirst().orElseThrow();
  assertEquals("EXPIRED",expiredBuy.status());
  assertEquals("INTRADAY_CLOSED",expiredBuy.reasonCode());
  assertEquals(0,store.account(auth(owner)).frozenCashFen());
 }

 @Test void dailySettlementAbortsIfOrderConvertsWhileMarketCheckInFlight() {
  UUID owner=id(1);
  user(owner);
  LocalDate submitDay=LocalDate.of(2025,5,6);
  LocalDate today=LocalDate.of(2025,5,7);
  manual(owner,new Trade(0,"SH600030",submitDay.minusDays(1),100,1000,0,"隔离昨仓",false));
  clock.set("2025-05-06T14:00:00Z");
  submit(owner,id(211),"SH600030",-1,100,1000);

  clock.set("2025-05-07T05:15:00Z");
  when(calendar.fetchConfirmedOpenDates(today,today)).thenReturn(Optional.of(List.of(today)));
  when(calendar.resolveNextTradingDay(submitDay,today)).thenReturn(Optional.of(today));
  var quotes=mock(SimulationIntradayQuote.class);
  when(quotes.enabled()).thenReturn(true);
  when(quotes.bestBid(eq("SH600030"),any(Instant.class))).thenReturn(Optional.empty());
  orders.setIntradayQuote(quotes);

  // Inside daily settle, market.check triggers conversion mid-flight before returning READY; daily settle MUST abort!
  var convBefore=new java.util.concurrent.atomic.AtomicBoolean(true);
  when(market.check("SH600030",today,today)).thenAnswer(inv->{
   if(convBefore.compareAndSet(true,false)){
    when(market.check("SH600030",today,today)).thenReturn(new SimulationOrderMarket.Check(SimulationOrderMarket.Kind.NOT_PUBLISHED,null,"尚未发布"));
    orders.convertToIntraday(auth(owner),id(211));
    return new SimulationOrderMarket.Check(SimulationOrderMarket.Kind.READY,1050,null,"v1");
   }
   return new SimulationOrderMarket.Check(SimulationOrderMarket.Kind.NOT_PUBLISHED,null,"尚未发布");
  });
  orders.settleUser(owner.toString());
  var after=orders.list(auth(owner)).get(0);
  assertTrue(after.intradayOrder());
  assertEquals("PENDING",after.status());
  assertEquals(1,store.trades(auth(owner)).size()); // No daily fill occurred!
 }

 @Test void unmatchedIntradaySellReleasesSharesOnCancelOrClose() {
  UUID owner=id(1);
  user(owner);
  LocalDate today=LocalDate.of(2025,5,7);
  manual(owner,new Trade(0,"SH600030",today.minusDays(1),100,1000,0,"隔离昨仓",false));
  when(calendar.fetchConfirmedOpenDates(today,today)).thenReturn(Optional.of(List.of(today)));
  var quotes=mock(SimulationIntradayQuote.class);
  when(quotes.enabled()).thenReturn(true);
  when(quotes.bestBid(eq("SH600030"),any(Instant.class))).thenReturn(Optional.empty());
  orders.setIntradayQuote(quotes);
  assertEquals("PENDING",submit(owner,id(161),"SH600030",-1,100,1100).status());
  assertEquals("CANCELLED",orders.cancel(auth(owner),id(161)).status());
  assertEquals("PENDING",submit(owner,id(162),"SH600030",-1,100,1100).status());
  clock.set("2025-05-07T07:00:00Z");
  var expired=orders.settleMine(auth(owner)).stream()
    .filter(order->order.orderId().equals(id(162).toString())).findFirst().orElseThrow();
  assertEquals("EXPIRED",expired.status());
  assertEquals("INTRADAY_CLOSED",expired.reasonCode());
  assertEquals(0,store.account(auth(owner)).openOrderCount());
  verifyNoInteractions(market);
 }

 @Test void buyOrderFreezesCashIsIdempotentAndRejectsInvalidOrForeignRequests(){
  UUID a=id(1),b=id(2),c=id(3);user(a);user(b);user(c);
  setCash(a,200_000L);
  var orderId=id(101);
  var placed=submit(a,orderId,"SH600030",1,100,1000);
  assertEquals("PENDING",placed.status());
  assertEquals("WAITING_CALENDAR",placed.reasonCode());
  assertEquals("等待交易日历确认下一交易日",placed.reason());
  assertEquals(501,placed.feeUpperFen());
  assertEquals(100_501L,placed.reserveCashFen());
  assertNull(placed.targetDate());
  assertEquals(LocalDate.of(2025,5,7),placed.submittedDate());
  assertEquals(Instant.parse("2025-05-07T02:00:00Z"),placed.createdAt());
  assertNull(placed.filledTradeSeq());
  verifyNoInteractions(calendar,market);
  var account=store.account(auth(a));
  assertEquals(100_501L,account.frozenCashFen());
  assertEquals(1,account.openOrderCount());
  assertEquals(0,account.tradeCount());
  assertFalse(account.initialCashEditable());
  // 重复点击/断网重试：相同委托号相同数据返回原委托，不重复冻结。
  assertEquals(placed,submit(a,orderId,"SH600030",1,100,1000));
  assertEquals(1,orders.list(auth(a)).size());
  // 相同委托号不同数据拒绝。
  assertEquals("REQUEST_CONFLICT",code(()->submit(a,orderId,"SH600030",1,100,1001)));
  // 可用现金不足（200000 - 100501 = 99499 < 100501）。
  assertEquals("SIMULATION_ORDER_CASH_INSUFFICIENT",code(()->submit(a,id(102),"SH600030",1,100,1000)));
  // 整手与格式。
  assertEquals("VALIDATION_FAILED",code(()->submit(a,id(103),"SH600030",1,150,1000)));
  assertEquals("VALIDATION_FAILED",code(()->submit(a,id(104),"BK000001",1,100,1000)));
  // 无持仓卖出。
  assertEquals("SIMULATION_ORDER_SHARES_INSUFFICIENT",code(()->submit(a,id(105),"SH600030",-1,100,1000)));
  // 跨账号：不可见、不可撤销、不可复用他人委托号，原委托不变。
  assertTrue(orders.list(auth(b)).isEmpty());
  assertEquals("RESOURCE_NOT_FOUND",code(()->orders.cancel(auth(b),orderId)));
  assertEquals("REQUEST_CONFLICT",code(()->submit(b,orderId,"SH600030",1,100,1000)));
  assertEquals("PENDING",orders.list(auth(a)).get(0).status());
  // 未设置初始资金不可提交买入委托。
  assertEquals("SIMULATION_INITIAL_CASH_REQUIRED",code(()->submit(c,id(106),"SH600030",1,100,1000)));
  // 暂停新委托时拒绝新单，但可撤销已有委托、可幂等重放已有委托号。
  var paused=newOrders(false,true);
  assertEquals("SIMULATION_ORDER_DISABLED",code(()->paused.submit(auth(a),new SimulationOrders.OrderInput(id(107),"SH600030",1,100,1000))));
  assertEquals("PENDING",paused.submit(auth(a),new SimulationOrders.OrderInput(orderId,"SH600030",1,100,1000)).status());
  var cancelled=paused.cancel(auth(a),orderId);
  assertEquals("CANCELLED",cancelled.status());
  assertEquals("USER_CANCELLED",cancelled.reasonCode());
  assertEquals(cancelled,paused.cancel(auth(a),orderId));
  var after=store.account(auth(a));
  assertEquals(0L,after.frozenCashFen());
  assertEquals(0,after.openOrderCount());
  assertTrue(after.initialCashEditable());
 }

 @Test void sellOrderFreezesSharesAndManualLedgerCannotBreakReservations(){
  UUID a=id(11);user(a);setCash(a,2_000_000L);
  manual(a,new Trade("SH600030",LocalDate.of(2025,5,6),1000,1000,0));
  var sell=id(201);
  var placed=submit(a,sell,"SH600030",-1,300,1100);
  assertEquals(0,placed.reserveCashFen());assertEquals(0,placed.feeUpperFen());
  assertEquals("PENDING",placed.status());
  assertEquals("SIMULATION_ORDER_SHARES_INSUFFICIENT",code(()->submit(a,id(202),"SH600030",-1,800,1100)));
  // 零股卖出允许，且计入冻结。
  var odd=submit(a,id(203),"SH600030",-1,700,1100);
  assertEquals("PENDING",odd.status());
  assertEquals("SIMULATION_ORDER_SHARES_INSUFFICIENT",code(()->submit(a,id(204),"SH600030",-1,1,1100)));
  orders.cancel(auth(a),UUID.fromString(odd.orderId()));
  // 手工卖出不得侵占冻结股份（1000 持仓，300 冻结，卖 800 后剩 200 < 300）。
  assertEquals("SIMULATION_ORDER_SHARES_FROZEN",code(()->manual(a,new Trade("SH600030",LocalDate.of(2025,5,7),-800,1010,0))));
  // 存在未完成委托时不得登记更晚日期（提交日 05-07，目标日尚未解析）。
  assertEquals("SIMULATION_ORDER_PENDING",code(()->manual(a,new Trade("SH600004",LocalDate.of(2025,5,8),100,1000,0))));
  // 作废最后一笔买入会使冻结股份不足。
  assertEquals("SIMULATION_OPEN_ORDERS",code(()->plainTx.executeWithoutResult(s->store.voidTrade(auth(a),UUID.randomUUID(),1))));
  // 存在未完成委托时不可归档重置。
  var account=store.account(auth(a));
  assertEquals("SIMULATION_OPEN_ORDERS",code(()->plainTx.executeWithoutResult(s->store.reset(auth(a),new PersonalStorage.ResetInput(UUID.randomUUID(),account.tradeCount(),account.revision())))));
  orders.cancel(auth(a),sell);
  // 撤销后手工卖出恢复可用。
  var sold=manual(a,new Trade("SH600030",LocalDate.of(2025,5,7),-800,1010,0));
  assertEquals(2,sold.size());
  assertEquals(200,sold.get(1).qty()+1000);
  // 撤销后更晚日期可登记。
  var later=manual(a,new Trade("SH600004",LocalDate.of(2025,5,8),100,1000,0));
  assertEquals(3,later.size());
 }

 @Test void buyFrozenCashAndInitialCashAndCsvAndResetGuards(){
  UUID a=id(21),b=id(22);user(a);user(b);
  setCash(a,200_000L);
  var orderId=id(301);
  submit(a,orderId,"SH600030",1,100,1000); // reserve 100501, available 99499
  // 手工买入后现金仍 >=0 但低于冻结金额。
  assertEquals("SIMULATION_ORDER_CASH_FROZEN",code(()->manual(a,new Trade("SH600004",LocalDate.of(2025,5,7),100,1000,0))));
  // 初始资金有未完成委托时不可修改/清除。
  var account=store.account(auth(a));
  assertEquals("SIMULATION_OPEN_ORDERS",code(()->plainTx.executeWithoutResult(s->store.setAccount(auth(a),new AccountUpdate(300_000L,account.revision())))));
  assertEquals("SIMULATION_OPEN_ORDERS",code(()->plainTx.executeWithoutResult(s->store.setAccount(auth(a),new AccountUpdate(null,account.revision())))));
  // CSV 预览标记不可导入，确认导入被拒绝。
  var preview=store.previewImport(auth(a),"日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n2025-05-07,SH600004,100,10.00,0,测试");
  assertFalse(preview.valid());
  assertTrue(preview.errors().stream().anyMatch(e->e.message().contains("未完成模拟委托")));
  assertEquals("SIMULATION_OPEN_ORDERS",code(()->plainTx.executeWithoutResult(s->store.importTrades(auth(a),new PersonalStorage.ImportInput(UUID.randomUUID(),0,account.revision(),"csv")))));
  // 手工买入 100 @ 5.00（50000）后现金 150000 >= 100501 可成功。
  var bought=manual(a,new Trade("SH600004",LocalDate.of(2025,5,7),100,500,0));
  assertEquals(1,bought.size());
  // 取消委托释放冻结后手工买入可继续，并可重置归档并清空历史委托。
  orders.cancel(auth(a),orderId);
  setCash(b,100_000L);
  // b 独立账号：购买一笔并提交撤销后的终态委托，重置需清除全部终态委托。
  manual(b,new Trade("SH600030",LocalDate.of(2025,5,6),100,1000,0));
  var bOrder=submit(b,id(302),"SH600030",-1,50,1100);
  orders.cancel(auth(b),UUID.fromString(bOrder.orderId()));
  var bAccount=store.account(auth(b));
  var archive=plainTx.execute(s->store.reset(auth(b),new PersonalStorage.ResetInput(UUID.randomUUID(),bAccount.tradeCount(),bAccount.revision())));
  assertEquals(1,archive.tradeCount());
  assertTrue(orders.list(auth(b)).isEmpty());
  assertEquals(0,store.account(auth(b)).frozenCashFen());
  assertNull(store.account(auth(b)).initialCashFen());
 }

 @Test void settlementFillsAtOpenWithinLimitRefundsReserveAndIsIdempotent(){
  UUID a=id(31),b=id(32),c=id(33),d=id(34),e=id(35);
  for(UUID owner:List.of(a,b,c,d,e))user(owner);
  setCash(a,200_000L);
  var order=submit(a,id(401),"SH600030",1,100,1050); // reserve 105501
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  clock.set("2025-05-08T02:00:00Z");
  marketSays(SimulationOrderMarket.Kind.READY,1020);
  var after=orders.settleMine(auth(a));
  assertEquals(1,after.size());
  var filled=after.get(0);
  assertEquals("FILLED",filled.status());
  assertEquals("FILLED",filled.reasonCode());
  assertEquals(LocalDate.of(2025,5,8),filled.targetDate());
  assertEquals(1020,filled.filledPriceFen());
  assertEquals(501,filled.filledFeeFen());
  assertEquals(1,filled.filledTradeSeq());
  assertEquals(Instant.parse("2025-05-08T02:00:00Z"),filled.filledAt());
  assertTrue(filled.reason().contains("10.20"));
  var trades=store.trades(auth(a));
  assertEquals(1,trades.size());
  var trade=trades.get(0);
  assertEquals(LocalDate.of(2025,5,8),trade.date());
  assertEquals(100,trade.qty());
  assertEquals(1020,trade.price());
  assertEquals(501,trade.fee());
  assertEquals("模拟委托成交（"+order.orderId().substring(0,8)+"）",trade.note());
  assertEquals(order.orderId(),db.queryForObject("SELECT request_id FROM simulation_trade WHERE user_id=? AND seq_no=1",String.class,a.toString()));
  var account=store.account(auth(a));
  assertEquals(0L,account.frozenCashFen());
  assertEquals(0,account.openOrderCount());
  assertEquals(1,account.tradeCount());
  assertEquals(200_000L,store.initialCash(a.toString()));
  // 重复调度/刷新：不重复成交、不重复调用行情。
  clock.set("2025-05-09T02:00:00Z");
  var again=orders.settleMine(auth(a));
  assertEquals("FILLED",again.get(0).status());
  assertEquals(1,store.trades(auth(a)).size());
  verify(market,times(1)).check("SH600030",LocalDate.of(2025,5,8),LocalDate.of(2025,5,8));
  // 成交后相同委托号重放不产生新委托或新流水。
  assertEquals(filled,orders.submit(auth(a),new SimulationOrders.OrderInput(id(401),"SH600030",1,100,1050)));
  assertEquals(1,orders.list(auth(a)).size());

  // 买入限价未满足：当日失效并释放冻结。
  clock.set("2025-05-07T02:00:00Z");
  setCash(b,200_000L);
  submit(b,id(402),"SH600030",1,100,1000);
  clock.set("2025-05-08T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  marketSays(SimulationOrderMarket.Kind.READY,1020);
  var expired=orders.settleMine(auth(b)).get(0);
  assertEquals("EXPIRED",expired.status());
  assertEquals("LIMIT_NOT_MET",expired.reasonCode());
  assertTrue(expired.reason().contains("高于"));
  assertTrue(store.trades(auth(b)).isEmpty());
  assertEquals(0L,store.account(auth(b)).frozenCashFen());
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(b),UUID.fromString(expired.orderId()))));

  // 卖出零股：开盘价满足限价成交，费用按卖出费率计算。
  clock.set("2025-05-07T02:00:00Z");
  setCash(c,500_000L);
  manual(c,new Trade("SH600030",LocalDate.of(2025,5,6),300,1000,0));
  var oddSell=submit(c,id(403),"SH600030",-1,150,1000);
  clock.set("2025-05-08T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  marketSays(SimulationOrderMarket.Kind.READY,1020);
  var sold=orders.settleMine(auth(c)).get(0);
  assertEquals("FILLED",sold.status());
  assertEquals(1020,sold.filledPriceFen());
  assertEquals(579,sold.filledFeeFen());
  var sellTrade=store.trades(auth(c)).stream().filter(t->t.seq()==sold.filledTradeSeq()).findFirst().orElseThrow();
  assertEquals(-150,sellTrade.qty());
  assertEquals(LocalDate.of(2025,5,8),sellTrade.date());
  assertEquals(2,store.trades(auth(c)).size());

  // 卖出限价未满足：失效并释放冻结股份。
  clock.set("2025-05-07T02:00:00Z");
  setCash(d,500_000L);
  manual(d,new Trade("SH600030",LocalDate.of(2025,5,6),200,1000,0));
  var highSell=submit(d,id(404),"SH600030",-1,100,1100);
  clock.set("2025-05-08T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  marketSays(SimulationOrderMarket.Kind.READY,1020);
  var missed=orders.settleMine(auth(d)).get(0);
  assertEquals("EXPIRED",missed.status());
  assertEquals("LIMIT_NOT_MET",missed.reasonCode());
  assertTrue(missed.reason().contains("低于"));
  assertEquals(1,store.trades(auth(d)).size());

  // 停牌：失效，不使用旧价格。
  clock.set("2025-05-07T02:00:00Z");
  setCash(e,200_000L);
  submit(e,id(405),"SH600030",1,100,1100);
  clock.set("2025-05-08T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  marketSays(SimulationOrderMarket.Kind.SUSPENDED,null);
  var suspended=orders.settleMine(auth(e)).get(0);
  assertEquals("EXPIRED",suspended.status());
  assertEquals("SUSPENDED",suspended.reasonCode());
  assertTrue(suspended.reason().contains("停牌"));
  assertTrue(store.trades(auth(e)).isEmpty());
  assertEquals(0L,store.account(auth(e)).frozenCashFen());
 }

 @Test void settlementWaitsForCalendarAndHandlesUnpublishedMissingAndUnavailableBeforeRecovery(){
  UUID a=id(41),b=id(42);user(a);user(b);
  setCash(a,500_000L);
  var orderId=id(501);
  submit(a,orderId,"SH600030",1,100,1050);
  // 提交当日不结算。
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,7))).thenReturn(Optional.empty());
  assertEquals("PENDING",orders.settleMine(auth(a)).get(0).status());
  verify(calendar,never()).resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,7));
  // 次日交易日历尚未覆盖：保持待处理，等待下一交易日确认，不猜日期。
  clock.set("2025-05-08T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.empty());
  var waitingCalendar=orders.settleMine(auth(a)).get(0);
  assertEquals("PENDING",waitingCalendar.status());
  assertEquals("WAITING_CALENDAR",waitingCalendar.reasonCode());
  assertNull(waitingCalendar.targetDate());
  verifyNoInteractions(market);
  // 日历覆盖后：目标日未发布 → 待处理。
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  marketSays(SimulationOrderMarket.Kind.NOT_PUBLISHED,null);
  var waitingData=orders.settleMine(auth(a)).get(0);
  assertEquals("PENDING",waitingData.status());
  assertEquals("WAITING_DATA",waitingData.reasonCode());
  assertEquals(LocalDate.of(2025,5,8),waitingData.targetDate());
  assertEquals(105_501L,store.account(auth(a)).frozenCashFen());
  // 次日仍缺行情 → 待核对，保留冻结。
  clock.set("2025-05-09T02:00:00Z");
  marketSays(SimulationOrderMarket.Kind.DATA_MISSING,null);
  var review=orders.settleMine(auth(a)).get(0);
  assertEquals("NEEDS_REVIEW",review.status());
  assertEquals("DATA_MISSING",review.reasonCode());
  assertEquals(105_501L,store.account(auth(a)).frozenCashFen());
  assertTrue(store.trades(auth(a)).isEmpty());
  // 行情服务中断 → 待核对，仍保留冻结；恢复后按目标日开盘价仅成交一次。
  clock.set("2025-05-12T02:00:00Z");
  marketSays(SimulationOrderMarket.Kind.UNAVAILABLE,null);
  var down=orders.settleMine(auth(a)).get(0);
  assertEquals("NEEDS_REVIEW",down.status());
  assertEquals("MARKET_UNAVAILABLE",down.reasonCode());
  assertEquals(105_501L,store.account(auth(a)).frozenCashFen());
  marketSays(SimulationOrderMarket.Kind.READY,1010);
  var recovered=orders.settleMine(auth(a)).get(0);
  assertEquals("FILLED",recovered.status());
  assertEquals(1010,recovered.filledPriceFen());
  assertEquals(LocalDate.of(2025,5,8),recovered.targetDate());
  var trades=store.trades(auth(a));
  assertEquals(1,trades.size());
  assertEquals(LocalDate.of(2025,5,8),trades.get(0).date());
  assertEquals(0L,store.account(auth(a)).frozenCashFen());
  orders.settleMine(auth(a));
  assertEquals(1,store.trades(auth(a)).size());
  // 待核对在目标日开盘截止后不可撤销（I1）：保留冻结，等待结算核对；不再允许截后撤单。
  clock.set("2025-05-07T02:00:00Z");
  setCash(b,300_000L);
  var bOrder=submit(b,id(502),"SH600030",1,100,1050);
  clock.set("2025-05-08T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8))).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
  marketSays(SimulationOrderMarket.Kind.UNAVAILABLE,null);
  assertEquals("NEEDS_REVIEW",orders.settleMine(auth(b)).get(0).status());
  long frozenB=store.account(auth(b)).frozenCashFen();
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(b),UUID.fromString(bOrder.orderId()))));
  assertEquals(frozenB,store.account(auth(b)).frozenCashFen());
  orders.settleMine(auth(b));
  assertTrue(store.trades(auth(b)).isEmpty());
 }

 @Test void concurrentCancelAndSettlementOnlyOneTakesEffectAndDuplicateSettleIsIdempotent()throws Exception{
  var pool=Executors.newFixedThreadPool(2);
  try{
   for(int round=0;round<5;round++){
    clock.set("2025-05-07T02:00:00Z");
    UUID owner=id(600+round);user(owner);setCash(owner,500_000L);
    var orderId=id(700+round);
    submit(owner,orderId,"SH600030",1,100,1050);
    clock.set("2025-05-08T02:00:00Z");
    when(calendar.resolveNextTradingDay(any(),any())).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
    marketSays(SimulationOrderMarket.Kind.READY,1020);
    var barrier=new CyclicBarrier(2);
    var settle=pool.submit(()->{barrier.await();try{orders.settleUser(owner.toString());}catch(RuntimeException ignored){}return null;});
    var cancel=pool.submit(()->{barrier.await();try{orders.cancel(auth(owner),orderId);}catch(BusinessException error){return error.code();}return "OK";});
    settle.get(20,TimeUnit.SECONDS);cancel.get(20,TimeUnit.SECONDS);
    var finalOrder=orders.list(auth(owner)).get(0);
    var trades=store.trades(auth(owner));
    var account=store.account(auth(owner));
    assertEquals(0L,account.frozenCashFen());
    assertEquals(0,account.openOrderCount());
    if("FILLED".equals(finalOrder.status())){
     assertEquals(1,trades.size());
     assertEquals(1020,finalOrder.filledPriceFen());
    }else{
     assertEquals("CANCELLED",finalOrder.status());
     assertTrue(trades.isEmpty());
    }
   }
   // 两个结算任务并发：只成交一次。
   clock.set("2025-05-07T02:00:00Z");
   UUID owner=id(650);user(owner);setCash(owner,500_000L);
   var orderId=id(750);
   submit(owner,orderId,"SH600030",1,100,1050);
   clock.set("2025-05-08T02:00:00Z");
   when(calendar.resolveNextTradingDay(any(),any())).thenReturn(Optional.of(LocalDate.of(2025,5,8)));
   marketSays(SimulationOrderMarket.Kind.READY,1020);
   var barrier=new CyclicBarrier(2);
   var f1=pool.submit(()->{barrier.await();orders.settleUser(owner.toString());return null;});
   var f2=pool.submit(()->{barrier.await();orders.settleUser(owner.toString());return null;});
   f1.get(20,TimeUnit.SECONDS);f2.get(20,TimeUnit.SECONDS);
   assertEquals(1,store.trades(auth(owner)).size());
   assertEquals("FILLED",orders.list(auth(owner)).get(0).status());
  }finally{pool.shutdownNow();}
 }
}
