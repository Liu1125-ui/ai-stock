package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.PersonalStorage.AccountUpdate;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
class SimulationOrderCutoffMysqlTest {
 AuthDatabaseFixture fixture;
 JdbcTemplate db;
 PersonalStorage store;
 TransactionTemplate tx;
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
  fixture=new AuthDatabaseFixture();db=fixture.jdbc();store=new PersonalStorage(db);
  tx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
  calendar=mock(SimulationTradingCalendar.class);market=mock(SimulationOrderMarket.class);
  clock=new TestClock(Instant.parse("2025-05-07T02:00:00Z"));
  orders=new SimulationOrders(db,store,calendar,market,clock,true,true);
 }

 UUID id(int value){return UUID.fromString(String.format("00000000-0000-4000-8000-%012d",value));}
 void user(UUID owner){new WatchlistMysqlTest().user(fixture,owner);}
 UsernamePasswordAuthenticationToken auth(UUID owner){return new UsernamePasswordAuthenticationToken(new Identity(owner,"USER",false,1),null);}
 void setCash(UUID owner,long fen){tx.executeWithoutResult(s->store.setAccount(auth(owner),new AccountUpdate(fen,store.account(auth(owner)).revision())));}
 SimulationOrders.Order submit(UUID owner,UUID orderId,String instrument,int side,int qty,int limit){
  return orders.submit(auth(owner),new SimulationOrders.OrderInput(orderId,instrument,side,qty,limit));
 }
 void market(SimulationOrderMarket.Kind kind,Integer open){when(market.check(anyString(),any(),any())).thenReturn(new SimulationOrderMarket.Check(kind,open,null,"v-1"));}
 String code(org.junit.jupiter.api.function.Executable action){return assertThrows(BusinessException.class,action).code();}
 void resolved(LocalDate submitted,LocalDate today,LocalDate target){when(calendar.resolveNextTradingDay(submitted,today)).thenReturn(Optional.of(target));}

 @Test void cancelBeforeAtAndAfterOpenCutoffBuyAndSell(){
  UUID a=id(1),b=id(2);user(a);user(b);setCash(a,2_000_000L);setCash(b,2_000_000L);
  // 卖出需要持仓；买入/卖出各测一笔，截止前可撤、截止瞬间与后一秒拒绝且冻结不变。
  tx.executeWithoutResult(s->store.append(auth(a),new PersonalStorage.Batch(UUID.randomUUID(),0,List.of(new Trade("SH600030",LocalDate.of(2025,5,6),300,1000,0)))));
  resolved(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8),LocalDate.of(2025,5,8));
  // 四笔都在 05-07 提交，目标日 05-08；不能到 05-08 才提交（那会变成下一交易日）。
  var buy=submit(a,id(11),"SH600030",1,100,1050);
  var sell=submit(a,id(12),"SH600030",-1,100,1050);
  var atBuy=submit(a,id(13),"SH600030",1,100,1050);
  var atSell=submit(a,id(14),"SH600030",-1,100,1000);
  // 截前一秒 09:29:59（上海）= 01:29:59Z：买入、卖出都可撤，只释放一次。
  clock.set("2025-05-08T01:29:59Z");
  assertEquals("CANCELLED",orders.cancel(auth(a),UUID.fromString(buy.orderId())).status());
  assertEquals("CANCELLED",orders.cancel(auth(a),UUID.fromString(sell.orderId())).status());
  // 已撤的买入释放；仍在待处理的 atBuy 冻结 100*10.50+费用上限=105501，atSell 冻结股份。
  assertEquals(105501L,store.account(auth(a)).frozenCashFen());
  var second=orders.cancel(auth(a),UUID.fromString(buy.orderId()));
  assertEquals("CANCELLED",second.status());
  assertEquals(105501L,store.account(auth(a)).frozenCashFen());
  // 截止瞬间 09:30:00 = 01:30:00Z：不可撤；订单保持待处理，冻结保留。
  clock.set("2025-05-08T01:30:00Z");
  long frozen=store.account(auth(a)).frozenCashFen();
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(a),UUID.fromString(atBuy.orderId()))));
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(a),UUID.fromString(atSell.orderId()))));
  assertEquals(frozen,store.account(auth(a)).frozenCashFen());
  assertEquals("PENDING",orders.list(auth(a)).stream().filter(o->o.orderId().equals(atBuy.orderId())).findFirst().orElseThrow().status());
  // 后一秒 09:30:01 = 01:30:01Z：仍拒绝。
  clock.set("2025-05-08T01:30:01Z");
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(a),UUID.fromString(atBuy.orderId()))));
  // 迟到撤销不改变流水；结算后成交且只有一笔。
  market(SimulationOrderMarket.Kind.READY,1020);
  var after=orders.settleMine(auth(a));
  assertEquals("FILLED",after.stream().filter(o->o.orderId().equals(atBuy.orderId())).findFirst().orElseThrow().status());
  assertEquals("FILLED",after.stream().filter(o->o.orderId().equals(atSell.orderId())).findFirst().orElseThrow().status());
  assertEquals(3,store.trades(auth(a)).size());
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(a),UUID.fromString(atBuy.orderId()))));
  assertEquals(3,store.trades(auth(a)).size());
  assertEquals(0L,store.account(auth(a)).frozenCashFen());
 }

 @Test void weekendHolidayAndMissingCalendarUseTradingDayNotSimplePlusOne(){
  UUID a=id(21);user(a);setCash(a,2_000_000L);
  // 周五 05-09 提交，周一 05-12 为下一交易日（周末不算）；周一截前可撤。
  clock.set("2025-05-09T02:00:00Z");
  var order=submit(a,id(211),"SH600030",1,100,1050);
  resolved(LocalDate.of(2025,5,9),LocalDate.of(2025,5,12),LocalDate.of(2025,5,12));
  clock.set("2025-05-12T01:29:59Z");
  assertEquals("CANCELLED",orders.cancel(auth(a),UUID.fromString(order.orderId())).status());
  // 节假日后移：日历给出 05-13，则 05-12 09:30 不是截止，仍可撤。
  clock.set("2025-05-12T02:00:00Z");
  var holiday=submit(a,id(212),"SH600030",1,100,1050);
  resolved(LocalDate.of(2025,5,12),LocalDate.of(2025,5,12),LocalDate.of(2025,5,13));
  // 当日提交（submittedDate=05-12）且日历已解析 05-13；09:30 之前/之后都不是 05-13 截止。
  assertEquals("CANCELLED",orders.cancel(auth(a),UUID.fromString(holiday.orderId())).status());
  // 日历缺失：无法判定截止，转待核对、保留冻结、不撤销、不猜日期。
  clock.set("2025-05-13T02:00:00Z");
  var unknown=submit(a,id(213),"SH600030",1,100,1050);
  clock.set("2025-05-14T02:00:00Z");
  when(calendar.resolveNextTradingDay(LocalDate.of(2025,5,13),LocalDate.of(2025,5,14))).thenReturn(Optional.empty());
  var review=orders.cancel(auth(a),UUID.fromString(unknown.orderId()));
  assertEquals("NEEDS_REVIEW",review.status());
  assertEquals("CUTOFF_UNCONFIRMED",review.reasonCode());
  assertTrue(review.reason().contains("日历"));
  assertTrue(store.account(auth(a)).frozenCashFen()>0);
  assertTrue(store.trades(auth(a)).isEmpty());
  // 日历恢复后可撤；释放冻结。
  resolved(LocalDate.of(2025,5,13),LocalDate.of(2025,5,14),LocalDate.of(2025,5,14));
  clock.set("2025-05-14T01:29:59Z");
  assertEquals("CANCELLED",orders.cancel(auth(a),UUID.fromString(unknown.orderId())).status());
  assertEquals(0L,store.account(auth(a)).frozenCashFen());
 }

 @Test void suspensionAndServiceUnavailablePreserveCutoffRuleAndRecovery(){
  UUID a=id(31),b=id(32);user(a);user(b);setCash(a,500_000L);setCash(b,500_000L);
  resolved(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8),LocalDate.of(2025,5,8));
  var order=submit(a,id(311),"SH600030",1,100,1100);
  var bOrder=submit(b,id(312),"SH600030",1,100,1050);
  clock.set("2025-05-08T01:30:00Z");
  market(SimulationOrderMarket.Kind.SUSPENDED,null);
  var expired=orders.settleMine(auth(a)).get(0);
  assertEquals("EXPIRED",expired.status());
  assertEquals("SUSPENDED",expired.reasonCode());
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(a),UUID.fromString(order.orderId()))));
  // 行情服务中断：转待核对、保留冻结；截后不可撤；恢复后只成交一次。
  clock.set("2025-05-08T02:00:00Z");
  market(SimulationOrderMarket.Kind.UNAVAILABLE,null);
  assertEquals("NEEDS_REVIEW",orders.settleMine(auth(b)).get(0).status());
  assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",code(()->orders.cancel(auth(b),UUID.fromString(bOrder.orderId()))));
  market(SimulationOrderMarket.Kind.READY,1010);
  var recovered=orders.settleMine(auth(b)).get(0);
  assertEquals("FILLED",recovered.status());
  assertEquals(1010,recovered.filledPriceFen());
  assertEquals(1,store.trades(auth(b)).size());
  orders.settleMine(auth(b));
  assertEquals(1,store.trades(auth(b)).size());
 }

 @Test void marketDelayDoesNotHoldUserLockAndConcurrentCancelSettle20Rounds()throws Exception{
  // 行情外部调用阻塞时，同一用户的新委托仍可完成（证明外部证据在事务外获取）。
  UUID a=id(41);user(a);setCash(a,2_000_000L);
  clock.set("2025-05-07T02:00:00Z");
  resolved(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8),LocalDate.of(2025,5,8));
  var first=submit(a,id(411),"SH600030",1,100,1050);
  clock.set("2025-05-08T02:00:00Z");
  var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
  when(market.check(anyString(),any(),any())).thenAnswer(inv->{
   entered.countDown();release.await(10,TimeUnit.SECONDS);
   return new SimulationOrderMarket.Check(SimulationOrderMarket.Kind.READY,1020,null,"v-slow");
  });
  ExecutorService pool=Executors.newSingleThreadExecutor();
  try{
   Future<?> settling=pool.submit(()->orders.settleUser(a.toString()));
   assertTrue(entered.await(5,TimeUnit.SECONDS),"settlement should reach market evidence");
   long started=System.nanoTime();
   var second=submit(a,id(412),"SH600030",1,100,1050);
   long elapsedMs=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
   assertEquals("PENDING",second.status());
   assertTrue(elapsedMs<3000,"new order must not wait for market evidence; elapsed="+elapsedMs);
   release.countDown();
   settling.get(15,TimeUnit.SECONDS);
  }finally{release.countDown();pool.shutdownNow();}
  assertEquals("FILLED",orders.list(auth(a)).stream().filter(o->o.orderId().equals(first.orderId())).findFirst().orElseThrow().status());
  orders.cancel(auth(a),id(412)); // 新委托在提交日（目标日未到）可撤，冻结归零。
  assertEquals(0L,store.account(auth(a)).frozenCashFen());

  // 截后：撤单必拒、两个结算并发只成交一次；重复 20 轮。
  ExecutorService race=Executors.newFixedThreadPool(3);
  try{
   for(int round=0;round<20;round++){
    UUID owner=id(1000+round);user(owner);setCash(owner,500_000L);
    clock.set("2025-05-07T02:00:00Z");
    var order=submit(owner,id(2000+round),"SH600030",1,100,1050);
    clock.set("2025-05-08T02:00:00Z");
    resolved(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8),LocalDate.of(2025,5,8));
    market(SimulationOrderMarket.Kind.READY,1020);
    var barrier=new CyclicBarrier(2);
    Future<?> s1=race.submit(()->{barrier.await();orders.settleUser(owner.toString());return null;});
    Future<?> s2=race.submit(()->{barrier.await();orders.settleUser(owner.toString());return null;});
    Future<String> cancelling=race.submit(()->{try{orders.cancel(auth(owner),UUID.fromString(order.orderId()));return "OK";}catch(BusinessException e){return e.code();}});
    s1.get(20,TimeUnit.SECONDS);
    s2.get(20,TimeUnit.SECONDS);
    assertEquals("SIMULATION_ORDER_NOT_CANCELLABLE",cancelling.get(20,TimeUnit.SECONDS));
    var finalOrder=orders.list(auth(owner)).get(0);
    assertEquals("FILLED",finalOrder.status());
    assertEquals(1,store.trades(auth(owner)).size());
    assertEquals(0L,store.account(auth(owner)).frozenCashFen());
   }
   // 截前：结算等待开盘、撤单成功、不产生成交；重复 20 轮。
   for(int round=0;round<20;round++){
    UUID owner=id(3000+round);user(owner);setCash(owner,500_000L);
    clock.set("2025-05-07T02:00:00Z");
    var order=submit(owner,id(4000+round),"SH600030",1,100,1050);
    clock.set("2025-05-08T01:29:59Z");
    resolved(LocalDate.of(2025,5,7),LocalDate.of(2025,5,8),LocalDate.of(2025,5,8));
    market(SimulationOrderMarket.Kind.READY,1020);
    orders.settleUser(owner.toString());
    var waiting=orders.list(auth(owner)).get(0);
    assertEquals("PENDING",waiting.status());
    assertEquals("WAITING_TARGET",waiting.reasonCode());
    assertEquals("CANCELLED",orders.cancel(auth(owner),UUID.fromString(order.orderId())).status());
    assertTrue(store.trades(auth(owner)).isEmpty());
    assertEquals(0L,store.account(auth(owner)).frozenCashFen());
   }
  }finally{race.shutdownNow();}
 }
 @Test void isolatedSettlementLoad() throws Exception {
  var start=LocalDate.of(2025,5,7);
  resolved(start,start.plusDays(1),start.plusDays(1));
  int seq=5000;
  for(int users:new int[]{1,5,20}) {
   for(int delay:new int[]{0,150,500}) {
    var owners=new java.util.ArrayList<UUID>();
    clock.set("2025-05-07T02:00:00Z");
    for(int i=0;i<users;i++){
     var owner=id(seq++);owners.add(owner);user(owner);setCash(owner,500_000L);
     submit(owner,id(seq++),"SH600030",1,100,1050);
    }
    clock.set("2025-05-08T02:00:00Z");
    var unavailable=delay==500;
    org.mockito.Mockito.doAnswer(inv->{
     Thread.sleep(delay);
     return new SimulationOrderMarket.Check(unavailable?SimulationOrderMarket.Kind.UNAVAILABLE:SimulationOrderMarket.Kind.READY,unavailable?null:1020,null,"fixture");
    }).when(market).check(anyString(),any(),any());
    var pool=Executors.newFixedThreadPool(users);
    var barrier=new CyclicBarrier(users);
    var times=new java.util.ArrayList<Future<Long>>();
    try{
     for(var owner:owners)times.add(pool.submit(()->{
      barrier.await(15,TimeUnit.SECONDS);
      long t=System.nanoTime();
      orders.settleUser(owner.toString());
      return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-t);
     }));
     var ms=new java.util.ArrayList<Long>();
     for(var time:times)ms.add(time.get(30,TimeUnit.SECONDS));
     ms.sort(Long::compare);
     System.out.printf("SETTLEMENT users=%d delay=%d unavailable=%s p95ms=%d%n",users,delay,unavailable,ms.get((int)Math.ceil(users*.95)-1));
    }finally{pool.shutdownNow();}
    market(SimulationOrderMarket.Kind.READY,1020);
    for(var owner:owners){
     assertEquals(unavailable?0:1,store.trades(auth(owner)).size());
     if(unavailable)assertTrue(store.account(auth(owner)).frozenCashFen()>0);
     orders.settleUser(owner.toString());
     assertEquals(1,store.trades(auth(owner)).size());
     assertEquals(0L,store.account(auth(owner)).frozenCashFen());
    }
   }
  }
 }
}
