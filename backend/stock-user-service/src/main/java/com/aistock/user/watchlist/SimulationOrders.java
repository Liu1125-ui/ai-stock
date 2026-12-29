package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 模拟委托：下一交易日开盘限价模拟；冻结资金/股份、幂等提交、撤销、结算（同一用户行锁串行化）。 */
@Service
public class SimulationOrders {
 private static final Logger log=LoggerFactory.getLogger(SimulationOrders.class);
 public static final int MAX_OPEN_ORDERS=50;
 public static final int MAX_ORDER_QTY=1_000_000_000;
 public static final int MAX_LIMIT_PRICE_FEN=100_000_000;
 public static final long MAX_ORDER_AMOUNT_FEN=1_000_000_000_000L;
 static final ZoneId SHANGHAI=ZoneId.of("Asia/Shanghai");
 static final LocalTime OPEN_CUTOFF_TIME=LocalTime.of(9,30);
 static final String PENDING="PENDING",FILLED="FILLED",CANCELLED="CANCELLED",EXPIRED="EXPIRED",REVIEW="NEEDS_REVIEW";
 static final String OPEN_STATUS_SQL="('PENDING','NEEDS_REVIEW')";

 public record OrderInput(UUID orderId,String instrumentId,int side,int qty,int limitPriceFen,String predictionId,String predictionReason,String strategyId,String strategySignalId,String budgetSide){
  public OrderInput(UUID orderId,String instrumentId,int side,int qty,int limitPriceFen){this(orderId,instrumentId,side,qty,limitPriceFen,null,null,null,null,null);}
  public OrderInput(UUID orderId,String instrumentId,int side,int qty,int limitPriceFen,String predictionId,String predictionReason){this(orderId,instrumentId,side,qty,limitPriceFen,predictionId,predictionReason,null,null,null);}
  public OrderInput(UUID orderId,String instrumentId,int side,int qty,int limitPriceFen,String predictionId,String predictionReason,String strategyId,String strategySignalId){this(orderId,instrumentId,side,qty,limitPriceFen,predictionId,predictionReason,strategyId,strategySignalId,null);}
 }
 public record Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
  String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
  Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,
  Instant cancelDeadline,String ruleVersion,
  String predictionId,LocalDate predictionOriginDate,String predictionModelVersionId,String predictionReason,Instant predictionCreatedAt,String predictionLinkKind,
  String strategyId,Integer strategyVersion,String strategySignalId,String budgetSide,
  boolean intradayOrder,String convertedFromMode,Instant convertedToIntradayAt){
  public Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
   String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
   Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,
   Instant cancelDeadline,String ruleVersion,
   String predictionId,LocalDate predictionOriginDate,String predictionModelVersionId,String predictionReason,Instant predictionCreatedAt,String predictionLinkKind,
   String strategyId,Integer strategyVersion,String strategySignalId,String budgetSide){
   this(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,
    filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,cancelDeadline,ruleVersion,predictionId,predictionOriginDate,
    predictionModelVersionId,predictionReason,predictionCreatedAt,predictionLinkKind,strategyId,strategyVersion,strategySignalId,budgetSide,
    targetDate!=null&&targetDate.equals(submittedDate),null,null);
  }
  public Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
   String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
   Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,
   Instant cancelDeadline,String ruleVersion,
   String predictionId,LocalDate predictionOriginDate,String predictionModelVersionId,String predictionReason,Instant predictionCreatedAt,String predictionLinkKind,
   String strategyId,Integer strategyVersion,String strategySignalId){
   this(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,
    filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,cancelDeadline,ruleVersion,predictionId,predictionOriginDate,
    predictionModelVersionId,predictionReason,predictionCreatedAt,predictionLinkKind,strategyId,strategyVersion,strategySignalId,null);
  }
  public Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
   String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
   Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,
   Instant cancelDeadline,String ruleVersion,
   String predictionId,LocalDate predictionOriginDate,String predictionModelVersionId,String predictionReason,Instant predictionCreatedAt,String predictionLinkKind){
   this(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,
    filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,cancelDeadline,ruleVersion,predictionId,predictionOriginDate,
    predictionModelVersionId,predictionReason,predictionCreatedAt,predictionLinkKind,null,null,null);
  }
  public Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
   String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
   Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,
   Instant cancelDeadline,String ruleVersion){
   this(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,
    filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,cancelDeadline,ruleVersion,null,null,null,null,null,null);
  }
  public Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
   String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
   Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,
   Instant cancelDeadline){
   this(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,
    filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,cancelDeadline,BoardLotRules.RULE_VERSION_V1,null,null,null,null,null,null);
  }
  public Order(String orderId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
   String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
   Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt){
   this(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,
    filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,null,BoardLotRules.RULE_VERSION_V1,null,null,null,null,null,null);
  }
 }
 private record Row(String orderId,String userId,String instrumentId,int side,int qty,int limitPriceFen,int feeUpperFen,long reserveCashFen,
  String status,String reasonCode,String reason,LocalDate submittedDate,LocalDate targetDate,
  Integer filledTradeSeq,Integer filledPriceFen,Integer filledFeeFen,Instant filledAt,Instant createdAt,Instant updatedAt,String ruleVersion,
  String predictionId,LocalDate predictionOriginDate,String predictionModelVersionId,String predictionReason,Instant predictionCreatedAt,String predictionLinkKind,
  String strategyId,Integer strategyVersion,String strategySignalId,String budgetSide,boolean intradayOrder,
  String convertedFromMode,Instant convertedToIntradayAt){
  Instant intradaySince(){return convertedToIntradayAt!=null?convertedToIntradayAt:createdAt;}
  Order view(){return new Order(orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt,
   targetDate==null?null:(intradayOrder?close(targetDate):cutoff(targetDate)),ruleVersion,predictionId,predictionOriginDate,predictionModelVersionId,predictionReason,predictionCreatedAt,predictionLinkKind,strategyId,strategyVersion,strategySignalId,budgetSide,
   intradayOrder,convertedFromMode,convertedToIntradayAt);}
  boolean samePayload(OrderInput input){
   return instrumentId.equals(input.instrumentId())&&side==input.side()&&qty==input.qty()&&limitPriceFen==input.limitPriceFen()
    &&Objects.equals(predictionId,input.predictionId())&&Objects.equals(strategyId,input.strategyId())&&Objects.equals(strategySignalId,input.strategySignalId())
    &&Objects.equals(budgetSide,input.budgetSide());
  }
 }
 private record OpenSummary(long frozenCashFen,Map<String,Long> frozenSellQty,int count){}

 private final JdbcTemplate db;
 private final PersonalStorage store;
 private final SimulationTradingCalendar calendar;
 private final SimulationOrderMarket market;
 private final SimulationPredictionGate predictions;
 private final com.aistock.user.strategy.StrategyPlanRebuilder strategySync;
 private final Clock clock;
 private final boolean enabled;
 private final boolean settleEnabled;
 private final TransactionTemplate tx;
 private SimulationIntradayQuote intradayQuote;

 @Autowired
 void setIntradayQuote(SimulationIntradayQuote quote) {
  this.intradayQuote=quote;
 }

 public SimulationOrders(JdbcTemplate db,PersonalStorage store,SimulationTradingCalendar calendar,SimulationOrderMarket market,Clock clock,
   boolean enabled,boolean settleEnabled){
  this(db,store,calendar,market,clock,enabled,settleEnabled,null,null);
 }

 public SimulationOrders(JdbcTemplate db,PersonalStorage store,SimulationTradingCalendar calendar,SimulationOrderMarket market,Clock clock,
   boolean enabled,boolean settleEnabled,SimulationPredictionGate predictions){
  this(db,store,calendar,market,clock,enabled,settleEnabled,predictions,null);
 }

 @Autowired
 public SimulationOrders(JdbcTemplate db,PersonalStorage store,SimulationTradingCalendar calendar,SimulationOrderMarket market,Clock clock,
   @Value("${aistock.simulation.orders.enabled:true}")boolean enabled,
   @Value("${aistock.simulation.orders.settle-enabled:true}")boolean settleEnabled,
   SimulationPredictionGate predictions,
   @org.springframework.lang.Nullable com.aistock.user.strategy.StrategyPlanRebuilder strategySync){
  this.db=db;this.store=store;this.calendar=calendar;this.market=market;this.predictions=predictions;this.strategySync=strategySync;this.clock=clock;this.enabled=enabled;this.settleEnabled=settleEnabled;
  var manager=new DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource()));
  this.tx=new TransactionTemplate(manager);this.tx.setTimeout(10);
 }

 public List<Order> list(Authentication auth){
  String userId=requireUser(auth);
  return rows("SELECT * FROM simulation_order WHERE user_id=? ORDER BY created_at DESC,order_id DESC",userId).stream().map(Row::view).toList();
 }

 public Order submit(Authentication auth,OrderInput input){
  String userId=requireUser(auth);
  var normalized=validateInput(input);
  // 幂等重放先短路检查，外部预测核验放在事务锁外，避免延迟占用用户行锁。
  SimulationPredictionGate.Resolved resolvedPrediction=null;
  if(normalized.predictionId()!=null){
   var existing=findByOrderId(normalized.orderId().toString());
   if(existing==null){
    if(predictions==null)throw SimulationPredictionGate.unavailable();
    resolvedPrediction=predictions.resolveForOrder(userId,normalized.instrumentId(),normalized.predictionId(),clock.instant());
   }
  }
  final var predRef=resolvedPrediction;
  // B03: fetch confirmed trading calendar dates outside the DB row lock when validating a strategy signal.
  List<LocalDate> sigOpenDates=List.of();
  boolean sigCalendarCovers=false;
  if(normalized.strategyId()!=null&&normalized.strategySignalId()!=null&&strategySync!=null&&findByOrderId(normalized.orderId().toString())==null){
   LocalDate sigDate=strategySync.loadSignalTradeDate(userId,normalized.strategyId(),normalized.strategySignalId());
   LocalDate today=LocalDate.now(clock.withZone(SHANGHAI));
   if(sigDate!=null&&calendar!=null){
    if(today.isAfter(sigDate)){
     var cal=calendar.fetchConfirmedOpenDates(sigDate,today);
     if(cal.isPresent()){sigOpenDates=cal.get();sigCalendarCovers=true;}
    }else{
     sigOpenDates=List.of();sigCalendarCovers=true;
    }
   }
  }
  final var openDatesRef=sigOpenDates;
  final boolean calendarCoversRef=sigCalendarCovers;
  LocalDate intradayDate=intradayDate(normalized, findByOrderId(normalized.orderId().toString()));
  var result=Objects.requireNonNull(tx.execute(status->submitLocked(
    userId,normalized,predRef,openDatesRef,calendarCoversRef,intradayDate)));
  if(result.intradayOrder()&&open(result)&&settleEnabled){
   settleIntraday(userId,result);
   return Objects.requireNonNull(findByOrderId(result.orderId())).view();
  }
  return result.view();
 }

 public Order cancel(Authentication auth,UUID orderId){
  String userId=requireUser(auth);
  if(orderId==null)throw invalid();
  var result=tx.execute(status->{
   if(!lockUser(userId))throw notFound();
   var row=findByOrderId(orderId.toString());
   if(row==null||!row.userId().equals(userId))throw notFound();
   if(CANCELLED.equals(row.status()))return row;
   if(FILLED.equals(row.status()))throw notCancellable("委托已成交，不能撤销");
   if(EXPIRED.equals(row.status()))throw notCancellable("委托已失效，不能撤销");
   Instant now=clock.instant();
   LocalDate today=LocalDate.now(clock.withZone(SHANGHAI));
   LocalDate target=row.targetDate();
   if(target==null){
    if(today.equals(row.submittedDate())){
     // 提交当日，目标交易日必然晚于今日开盘，撤单截止尚未到来。
    }else{
     var resolved=calendar.resolveNextTradingDay(row.submittedDate(),today);
     if(resolved.isEmpty()){
      updateOpen(userId,row,REVIEW,"CUTOFF_UNCONFIRMED",
       "目标交易日历暂不可用，无法确认撤单截止时间，冻结保留，待日历恢复后核对",null,now);
      return Objects.requireNonNull(findByOrderId(row.orderId()));
     }
     target=resolved.get();
    }
   }
   if(target!=null&&!now.isBefore(row.intradayOrder()?close(target):cutoff(target))){
    throw notCancellable(row.intradayOrder()?"盘中委托已过收盘截止时间，等待释放冻结":"已过目标交易日（"+target+"）开盘截止时间 "+cutoffText(target)+"，不能撤销，等待结算");
   }
   db.update("UPDATE simulation_order SET status=?,reason_code=?,reason=?,target_date=?,updated_at=? WHERE order_id=? AND user_id=? AND status IN "+OPEN_STATUS_SQL,
    CANCELLED,"USER_CANCELLED","用户撤销，冻结金额或股份已释放",target==null?null:java.sql.Date.valueOf(target),Timestamp.from(now),row.orderId(),userId);
   if(strategySync!=null&&row.strategyId()!=null)strategySync.rebuildForInstrument(userId,row.strategyId(),row.instrumentId(),now);
   return Objects.requireNonNull(findByOrderId(row.orderId()));
  });
  return Objects.requireNonNull(result).view();
 }

 public Order convertToIntraday(Authentication auth,UUID orderId){
  String userId=requireUser(auth);
  if(orderId==null)throw invalid();
  var initial=findByOrderId(orderId.toString());
  if(initial==null||!initial.userId().equals(userId))throw notFound();
  if(initial.intradayOrder())return initial.view();
  if(!open(initial))throw notConvertible("委托"+statusLabel(initial.status())+"，不能转为盘中委托");
  if(!enabled||!settleEnabled)throw disabled();
  if(intradayQuote==null||!intradayQuote.enabled()){
   throw new BusinessException("SIMULATION_INTRADAY_UNAVAILABLE","盘中报价服务未启用，暂无法转为盘中委托",HttpStatus.SERVICE_UNAVAILABLE);
  }
  Instant checkNow=clock.instant();
  LocalDate today=LocalDate.ofInstant(checkNow,SHANGHAI);
  if(!continuousSession(checkNow)){
   throw notConvertible("仅在沪深连续竞价时段（09:30–11:30、13:00–14:57，上海时间）可转为盘中委托");
  }
  var openToday=calendar.fetchConfirmedOpenDates(today,today);
  if(openToday.isEmpty()){
   throw new BusinessException("SIMULATION_CALENDAR_UNAVAILABLE","暂无法确认今天是否开市，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
  }
  if(!openToday.get().contains(today)){
   throw notConvertible("今日非开市交易日，不能转为盘中委托");
  }
  LocalDate origTarget=initial.targetDate();
  if(origTarget==null&&initial.submittedDate()!=null&&today.isAfter(initial.submittedDate())){
   var resolved=calendar.resolveNextTradingDay(initial.submittedDate(),today);
   if(resolved.isEmpty()){
    throw new BusinessException("SIMULATION_CALENDAR_UNAVAILABLE","暂无法确认原目标交易日，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
   }
   origTarget=resolved.get();
  }
  if(origTarget!=null&&origTarget.isBefore(today)){
   throw notConvertible("目标交易日（"+origTarget+"）已过去，请按原规则结算核对");
  }
  boolean afterCutoffToday=origTarget!=null&&origTarget.equals(today)&&!checkNow.isBefore(cutoff(today));
  if(afterCutoffToday){
   var marketCheck=market.check(initial.instrumentId(),today,today);
   switch(marketCheck.kind()){
    case NOT_PUBLISHED -> {}
    case READY -> throw notConvertible("目标日（"+today+"）已有可用日线开盘价，请按原规则结算，不能再转为盘中委托");
    case SUSPENDED -> throw notConvertible("目标日（"+today+"）停牌或无正常交易，请按原规则核对");
    case DATA_MISSING -> throw notConvertible("目标日（"+today+"）缺少已发布 RAW 行情，请按原规则待核对");
    case PRICE_INVALID -> throw notConvertible("目标日（"+today+"）行情价格异常，请按原规则待核对");
    case UNAVAILABLE -> throw new BusinessException("SIMULATION_MARKET_UNAVAILABLE","暂无法确认目标日行情是否已发布，为避免冲突已拒绝转换，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
   }
  }
  final LocalDate verifiedOrigTarget=origTarget;
  final LocalDate initialTarget=initial.targetDate();
  Row converted=Objects.requireNonNull(tx.execute(status->{
   if(!lockUser(userId))throw notFound();
   var current=findByOrderId(orderId.toString());
   if(current==null||!current.userId().equals(userId))throw notFound();
   if(current.intradayOrder())return current;
   if(!open(current))throw notConvertible("委托"+statusLabel(current.status())+"，不能转为盘中委托");
   if(current.targetDate()!=null&&current.targetDate().isBefore(today)){
    throw notConvertible("目标交易日（"+current.targetDate()+"）已过去，请按原规则结算核对");
   }
   if(current.targetDate()!=null&&!Objects.equals(current.targetDate(),initialTarget)&&!Objects.equals(current.targetDate(),verifiedOrigTarget)){
    throw notConvertible("委托目标日期刚发生变更，请刷新后重试");
   }
   Instant now=clock.instant();
   if(!today.equals(LocalDate.ofInstant(now,SHANGHAI))||!continuousSession(now)){
    throw notConvertible("盘中交易时段已变化，未执行转换，原委托保持不变");
   }
   verifyFreezeForConversion(userId,current,today);
   String reason=current.side()==1
     ?"已由次日开盘委托转为盘中买入，等待转换后的有效卖一报价"
     :"已由次日开盘委托转为盘中卖出，等待转换后的有效买一报价";
   int updated=db.update("UPDATE simulation_order SET intraday_sell=?,intraday_buy=?,target_date=?,converted_from_mode=?,converted_to_intraday_at=?,status=?,reason_code=?,reason=?,updated_at=? "
     +"WHERE order_id=? AND user_id=? AND status IN "+OPEN_STATUS_SQL+" AND intraday_sell=FALSE AND intraday_buy=FALSE",
     current.side()==-1,current.side()==1,java.sql.Date.valueOf(today),"NEXT_OPEN",Timestamp.from(now),
     PENDING,"INTRADAY_WAITING_QUOTE",reason,Timestamp.from(now),current.orderId(),userId);
   if(updated!=1)throw notConvertible("委托状态已变化，请刷新后重试");
   log.info("simulation order converted to intraday order={} user={} side={} fromMode=NEXT_OPEN origTarget={} newTarget={}",
     current.orderId(),userId,current.side(),current.targetDate(),today);
   return Objects.requireNonNull(findByOrderId(current.orderId()));
  }));
  if(converted.intradayOrder()&&open(converted)&&settleEnabled){
   settleIntraday(userId,converted);
   return Objects.requireNonNull(findByOrderId(converted.orderId())).view();
  }
  return converted.view();
 }

 private void verifyFreezeForConversion(String userId,Row current,LocalDate today){
  if(current.side()==1){
   Long initialCash=store.initialCash(userId);
   int expectedFee=fee(1,current.qty(),current.limitPriceFen()).totalFen();
   long expectedReserve=Math.addExact(Math.multiplyExact((long)current.qty(),(long)current.limitPriceFen()),expectedFee);
   if(initialCash==null||current.feeUpperFen()!=expectedFee||current.reserveCashFen()!=expectedReserve){
    throw notConvertible("原资金冻结无法核对，已拒绝转换并保留原单");
   }
   long balance=cashBalance(initialCash,store.tradeRows(userId));
   long totalFrozen=openOrders(userId).frozenCashFen();
   if(balance<totalFrozen){
    throw notConvertible("当前可用资金不足以覆盖原冻结金额，已拒绝转换并保留原单");
   }
  }else{
   long otherFrozen=0;
   var openSells=db.query("SELECT order_id,qty FROM simulation_order WHERE user_id=? AND side=-1 AND instrument_id=? AND status IN "+OPEN_STATUS_SQL,
     (rs,n)->Map.entry(rs.getString("order_id"),(long)rs.getInt("qty")),userId,current.instrumentId());
   for(var entry:openSells){
    if(!entry.getKey().equals(current.orderId()))otherFrozen+=entry.getValue();
   }
   long freeSellExclThis=com.aistock.user.strategy.StrategyAvailability.sellable(store.tradeRows(userId),current.instrumentId(),today,otherFrozen);
   if(freeSellExclThis<current.qty()||!BoardLotRules.validSellQty(current.instrumentId(),current.qty(),freeSellExclThis)){
    throw notConvertible("原可卖股份冻结无法核对（含 T+1 当日买入限制），已拒绝转换并保留原单");
   }
  }
 }

 public List<Order> settleMine(Authentication auth){
  String userId=requireUser(auth);
  if(!enabled||!settleEnabled)throw disabled();
  settleUser(userId);
  return list(auth);
 }

 public void settleAllDue(){
  if(!enabled||!settleEnabled)return;
  LocalDate today=LocalDate.now(clock.withZone(SHANGHAI));
  var ids=db.queryForList("SELECT DISTINCT user_id FROM simulation_order WHERE status IN "+OPEN_STATUS_SQL+" AND (target_date<=? OR (target_date IS NULL AND submitted_date<?))",
    String.class,java.sql.Date.valueOf(today),java.sql.Date.valueOf(today));
  for(String userId:ids){
   try{settleUser(userId);}catch(RuntimeException error){log.warn("Settlement skipped for one user: {}",error.getClass().getSimpleName());}
  }
 }

 public void pollIntradayOrders(){
  if(!enabled||!settleEnabled||intradayQuote==null||!intradayQuote.enabled())return;
  Instant now=clock.instant();
  LocalDate today=LocalDate.ofInstant(now,SHANGHAI);
  // Refresh open orders during continuous trading. Sweep expired ones after close.
  String targetFilter=continuousSession(now)?"target_date<=?":!now.isBefore(close(today))?"target_date<=?":"target_date<?";
  var due=rows("SELECT * FROM simulation_order WHERE (intraday_sell=TRUE OR intraday_buy=TRUE) AND status IN "
    +OPEN_STATUS_SQL+" AND "+targetFilter+" ORDER BY created_at,order_id",java.sql.Date.valueOf(today));
  for(var order:due){
   try{settleIntraday(order.userId(),order);}
   catch(RuntimeException error){log.warn("Intraday settlement skipped one order: {}",error.getClass().getSimpleName());}
  }
 }

 public void settleUser(String userId){
  if(!enabled||!settleEnabled||userId==null)return;
  LocalDate today=LocalDate.now(clock.withZone(SHANGHAI));
  // 先只读取得到期委托；日历与行情证据在事务外获取，避免外部延迟占用用户行锁。
  var due=rows("SELECT * FROM simulation_order WHERE user_id=? AND status IN "+OPEN_STATUS_SQL+" AND (target_date<=? OR (target_date IS NULL AND submitted_date<?)) ORDER BY created_at,order_id",
    userId,java.sql.Date.valueOf(today),java.sql.Date.valueOf(today));
  for(var snapshot:due)settleEvidence(userId,snapshot,today);
 }

 private Row submitLocked(String userId,OrderInput input,SimulationPredictionGate.Resolved predRef,
   List<LocalDate> confirmedOpenDates,boolean calendarCoversThroughToday,LocalDate intradayDate){
  if(!lockUser(userId))throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  var existing=findByOrderId(input.orderId().toString());
  if(existing!=null){
   if(!existing.userId().equals(userId))throw new BusinessException("REQUEST_CONFLICT","委托号已被使用，请更换委托号",HttpStatus.CONFLICT);
   if(existing.samePayload(input))return existing;
   throw new BusinessException("REQUEST_CONFLICT","委托号已用于不同委托，请使用新的委托号重试",HttpStatus.CONFLICT);
  }
  if(!enabled)throw disabled();
  LocalDate today=LocalDate.now(clock.withZone(SHANGHAI));
  int openCount=count("SELECT COUNT(*) FROM simulation_order WHERE user_id=? AND status IN "+OPEN_STATUS_SQL,userId);
  if(openCount>=MAX_OPEN_ORDERS)throw orderLimit("未完成委托最多 "+MAX_OPEN_ORDERS+" 笔，请先撤销未成交委托或等待结算");
  int tradeCount=count("SELECT COUNT(*) FROM simulation_trade WHERE user_id=?",userId);
  if(tradeCount+openCount+1>PersonalStorage.MAX_TRADES)throw orderLimit("模拟流水最多 "+PersonalStorage.MAX_TRADES+" 条，剩余容量不足以再提交委托");
  var open=openOrders(userId);
  int feeUpper=0;long reserve=0;
  if(input.side()==1){
   Long initialCash=store.initialCash(userId);
   if(initialCash==null)throw new BusinessException("SIMULATION_INITIAL_CASH_REQUIRED","买入委托需先设置模拟初始资金，用于冻结限价金额和费用上限",HttpStatus.UNPROCESSABLE_ENTITY);
   feeUpper=fee(1,input.qty(),input.limitPriceFen()).totalFen();
   long amount=Math.multiplyExact((long)input.qty(),(long)input.limitPriceFen());
   reserve=Math.addExact(amount,feeUpper);
   long balance=cashBalance(initialCash,store.tradeRows(userId));
   long available=balance-open.frozenCashFen();
   if(reserve>available)throw new BusinessException("SIMULATION_ORDER_CASH_INSUFFICIENT",
     "可用模拟现金 "+yuan(available)+" 元，本次买入需冻结 "+yuan(reserve)+" 元（限价金额 "+yuan(amount)+" + 费用上限 "+yuan(feeUpper)+"）；请调整数量、限价或先撤销未完成买入委托",HttpStatus.UNPROCESSABLE_ENTITY);
  }else{
   long held=0;
   for(var t:store.tradeRows(userId))if(!t.voided()&&t.id().equals(input.instrumentId())&&!t.date().isAfter(today))held+=t.qty();
   long frozenSell=open.frozenSellQty().getOrDefault(input.instrumentId(),0L);
   long freeSell=com.aistock.user.strategy.StrategyAvailability.sellable(store.tradeRows(userId),input.instrumentId(),today,frozenSell);
   if(!BoardLotRules.validSellQty(input.instrumentId(),input.qty(),freeSell)){
    if(BoardLotRules.isStarBoard(input.instrumentId())&&freeSell<200&&input.qty()<=freeSell){
     throw new BusinessException("VALIDATION_FAILED","科创板可卖余额不足 200 股（当前 "+freeSell+" 股），须一次性全部卖出",HttpStatus.BAD_REQUEST);
    }
    throw new BusinessException("SIMULATION_ORDER_SHARES_INSUFFICIENT",
     "可卖模拟股份不足（含 T+1 当日买入限制与冻结）："+input.instrumentId()+" 持仓 "+held+" 股，已冻结 "+frozenSell+" 股，当前可卖 "+freeSell+" 股，本次卖出 "+input.qty()+" 股",HttpStatus.UNPROCESSABLE_ENTITY);
   }
  }
  Instant now=clock.instant();
  Integer stratVer=null;
  String effectiveBudgetSide=input.budgetSide();
  if(input.strategyId()!=null&&strategySync!=null){
   stratVer=strategySync.validateOrderLink(userId,input.strategyId(),input.strategySignalId(),
     input.instrumentId(),input.side(),input.qty(),reserve,today,now,confirmedOpenDates,calendarCoversThroughToday,input.budgetSide());
   if(effectiveBudgetSide==null&&input.strategySignalId()!=null){
    effectiveBudgetSide=strategySync.lookupSignalBudgetSide(userId,input.strategyId(),input.strategySignalId());
   }
  }
  boolean intraday=intradayDate!=null;
  if(intraday&&(!today.equals(intradayDate)||!continuousSession(now))){
   throw new BusinessException("SIMULATION_SESSION_CHANGED","盘中交易时段已变化，请重新提交",HttpStatus.CONFLICT);
  }
  String predReason=predRef==null?null:(input.predictionReason()==null||input.predictionReason().isBlank()?"预测详情发起模拟委托":input.predictionReason());
  db.update("INSERT INTO simulation_order(order_id,user_id,instrument_id,side,qty,limit_price_fen,fee_upper_fen,reserve_cash_fen,status,reason_code,reason,rule_version,prediction_id,prediction_origin_date,prediction_model_version_id,prediction_reason,prediction_created_at,prediction_link_kind,strategy_id,strategy_version,strategy_signal_id,budget_side,submitted_date,target_date,intraday_sell,intraday_buy,filled_trade_seq,filled_price_fen,filled_fee_fen,filled_at,created_at,updated_at) "
    +"VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NULL,NULL,NULL,NULL,?,?)",
    input.orderId().toString(),userId,input.instrumentId(),input.side(),input.qty(),input.limitPriceFen(),feeUpper,reserve,
    PENDING,intraday?"INTRADAY_WAITING_QUOTE":"WAITING_CALENDAR",intraday?(input.side()==1?"已受理盘中买入，等待有效卖一报价":"已受理盘中卖出，等待有效买一报价"):"等待交易日历确认下一交易日",BoardLotRules.RULE_VERSION_V2,
    predRef==null?null:predRef.predictionId(),
    predRef==null?null:java.sql.Date.valueOf(predRef.originDate()),
    predRef==null?null:predRef.modelVersionId(),
    predReason,
    predRef==null||predRef.predictionCreatedAt()==null?null:Timestamp.from(predRef.predictionCreatedAt()),
    predRef==null?null:predRef.linkKind(),
    input.strategyId(),stratVer,input.strategySignalId(),effectiveBudgetSide,
    java.sql.Date.valueOf(today),intraday?java.sql.Date.valueOf(today):null,intraday&&input.side()==-1,intraday&&input.side()==1,Timestamp.from(now),Timestamp.from(now));
  if(strategySync!=null&&input.strategyId()!=null)strategySync.rebuildForInstrument(userId,input.strategyId(),input.instrumentId(),now);
  return Objects.requireNonNull(findByOrderId(input.orderId().toString()));
 }

 private LocalDate intradayDate(OrderInput input,Row existing){
  Instant now=clock.instant();
  if(existing!=null||!enabled||!settleEnabled||intradayQuote==null
    ||!intradayQuote.enabled()||!continuousSession(now))return null;
  LocalDate today=LocalDate.ofInstant(now,SHANGHAI);
  var days=calendar.fetchConfirmedOpenDates(today,today);
  if(days.isEmpty())throw new BusinessException("SIMULATION_CALENDAR_UNAVAILABLE",
    "暂无法确认今天是否开市，请稍后重新提交盘中委托",HttpStatus.SERVICE_UNAVAILABLE);
  return days.get().contains(today)?today:null;
 }

 static boolean continuousSession(Instant instant){
  LocalTime time=instant.atZone(SHANGHAI).toLocalTime();
  return (!time.isBefore(OPEN_CUTOFF_TIME)&&time.isBefore(LocalTime.of(11,30)))
    ||(!time.isBefore(LocalTime.of(13,0))&&time.isBefore(LocalTime.of(14,57)));
 }

 private static Instant close(LocalDate date){return date.atTime(15,0).atZone(SHANGHAI).toInstant();}

 private void settleIntraday(String userId,Row snapshot){
  Instant before=clock.instant();
  LocalDate day=snapshot.targetDate();
  Instant since=snapshot.intradaySince();
  var bid=before.isBefore(close(day))&&continuousSession(before)&&intradayQuote!=null
    ?(snapshot.side()==1?intradayQuote.bestAsk(snapshot.instrumentId(),since)
       :intradayQuote.bestBid(snapshot.instrumentId(),since)):Optional.<SimulationIntradayQuote.Bid>empty();
  tx.executeWithoutResult(status->{
   if(!lockUser(userId))return;
   var current=findByOrderId(snapshot.orderId());
   // Another check can update the waiting reason while this request obtains a bid.
   // The row lock, intraday flag, and open state prevent double settlement.
   if(current==null||!current.userId().equals(userId)||!open(current)||!current.intradayOrder())return;
   Instant now=clock.instant();
   if(!now.isBefore(close(day))){
    expire(userId,current,day,"INTRADAY_CLOSED","盘中委托当日未成交，收盘后冻结已释放",now);
    return;
   }
   if(!continuousSession(now))return;
   var quote=bid.orElse(null);
   boolean buy=current.side()==1;
   String priceSide=buy?"卖一":"买一";
   Instant currentSince=current.intradaySince();
   String waitLabel=current.convertedToIntradayAt()!=null?"转换后":"提交后";
   if(quote==null||!current.instrumentId().equals(quote.instrumentId())||quote.priceFen()<=0
     ||quote.priceFen()>MAX_LIMIT_PRICE_FEN||quote.quoteTime().isBefore(currentSince)
     ||quote.quoteTime().isAfter(now)||quote.quoteTime().isBefore(now.minusSeconds(15))
     ||!day.equals(LocalDate.ofInstant(quote.quoteTime(),SHANGHAI))||!continuousSession(quote.quoteTime())){
    updateOpen(userId,current,PENDING,"INTRADAY_WAITING_QUOTE","等待"+waitLabel+"的新鲜"+priceSide+"报价，预占继续冻结",day,now);
   }else if(buy?quote.priceFen()>current.limitPriceFen():quote.priceFen()<current.limitPriceFen()){
    updateOpen(userId,current,PENDING,"INTRADAY_LIMIT_NOT_MET",priceSide+"价未满足"+(buy?"买入":"卖出")+"限价，继续等待",day,now);
   }else if(quote.quantity()<current.qty()){
    updateOpen(userId,current,PENDING,"INTRADAY_INSUFFICIENT_BID",priceSide+"数量不足，等待可整笔模拟成交的报价",day,now);
   }else{
    fill(userId,current,day,quote.priceFen(),now);
   }
  });
 }

 private void settleEvidence(String userId,Row snapshot,LocalDate today){
  if(snapshot.intradayOrder()){
   settleIntraday(userId,snapshot);
   return;
  }
  LocalDate target=snapshot.targetDate();
  if(target==null){
   if(!today.isAfter(snapshot.submittedDate()))return;
   var resolved=calendar.resolveNextTradingDay(snapshot.submittedDate(),today);
   if(resolved.isEmpty()){
    tx.executeWithoutResult(status->{
     if(!lockUser(userId))return;
     var current=findByOrderId(snapshot.orderId());
     if(current==null||!current.userId().equals(userId)||!open(current)||!current.updatedAt().equals(snapshot.updatedAt()))return;
     updateOpen(userId,current,PENDING,"WAITING_CALENDAR","等待交易日历确认下一交易日",null,clock.instant());
    });
    return;
   }
   target=resolved.get();
  }
  if(today.isBefore(target)||clock.instant().isBefore(cutoff(target))){
   LocalDate waitingTarget=target;
   tx.executeWithoutResult(status->{
    if(!lockUser(userId))return;
    var current=findByOrderId(snapshot.orderId());
    if(current==null||!current.userId().equals(userId)||!open(current)||!current.updatedAt().equals(snapshot.updatedAt()))return;
    updateOpen(userId,current,PENDING,"WAITING_TARGET","待目标交易日 "+waitingTarget+" 开盘",waitingTarget,clock.instant());
   });
   return;
  }
  // 外部行情/日历证据在事务外取得；短事务内只复核归属、状态、版本与冻结后落账。
  var check=market.check(snapshot.instrumentId(),target,today);
  log.info("simulation settlement evidence order={} target={} priceBasis=RAW version={} kind={} openFen={}",
    snapshot.orderId(),target,check.versionId()==null?"":check.versionId(),check.kind(),check.openFen());
  LocalDate evidenceTarget=target;
  tx.executeWithoutResult(status->{
   if(!lockUser(userId))return;
   var current=findByOrderId(snapshot.orderId());
   if(current==null||!current.userId().equals(userId)||!open(current)||current.intradayOrder())return;
   if(!current.updatedAt().equals(snapshot.updatedAt()))return;
   if(current.targetDate()!=null&&!current.targetDate().equals(evidenceTarget))return;
   applyEvidence(userId,current,evidenceTarget,check,clock.instant());
  });
 }

 private void applyEvidence(String userId,Row row,LocalDate target,SimulationOrderMarket.Check check,Instant now){
  switch(check.kind()){
   case UNAVAILABLE -> updateOpen(userId,row,REVIEW,"MARKET_UNAVAILABLE","行情服务暂不可用，冻结保留，待恢复后重试核对",target,now);
   case NOT_PUBLISHED -> updateOpen(userId,row,PENDING,"WAITING_DATA","目标日（"+target+"）行情尚未发布，冻结保留，等待行情更新",target,now);
   case DATA_MISSING -> updateOpen(userId,row,REVIEW,"DATA_MISSING","目标日（"+target+"）缺少已发布 RAW 行情，冻结保留，不使用旧价格，待核对",target,now);
   case PRICE_INVALID -> updateOpen(userId,row,REVIEW,"PRICE_INVALID","目标日（"+target+"）开盘价缺失或异常，冻结保留，待核对",target,now);
   case SUSPENDED -> expire(userId,row,target,"SUSPENDED","目标日（"+target+"）停牌或无正常交易，未成交，委托失效，冻结已释放",now);
   case READY -> {
    int open=check.openFen();
    boolean v2=BoardLotRules.RULE_VERSION_V2.equals(row.ruleVersion());
    if(v2&&check.highFen()!=null&&check.lowFen()!=null&&check.prevCloseFen()!=null){
     if(row.side()==1&&BoardLotRules.isOneWordLimitUp(open,check.highFen(),check.lowFen(),check.prevCloseFen(),row.instrumentId(),false)){
      expire(userId,row,target,"LIMIT_UP_SEALED",
       "目标日（"+target+"）一字涨停封板（"+yuan(open)+" 元，按常规板块涨跌幅估算 "+BoardLotRules.LIMIT_PRICE_BASIS_CURRENT_NAME+"，不含历史 ST），买入委托未成交，冻结已释放",now);
      return;
     }
     if(row.side()==-1&&BoardLotRules.isOneWordLimitDown(open,check.highFen(),check.lowFen(),check.prevCloseFen(),row.instrumentId(),false)){
      expire(userId,row,target,"LIMIT_DOWN_SEALED",
       "目标日（"+target+"）一字跌停封板（"+yuan(open)+" 元，按常规板块涨跌幅估算 "+BoardLotRules.LIMIT_PRICE_BASIS_CURRENT_NAME+"，不含历史 ST），卖出委托未成交，冻结已释放",now);
      return;
     }
    }
    boolean hit=row.side()==1?open<=row.limitPriceFen():open>=row.limitPriceFen();
    if(!hit){
     String text=row.side()==1
       ?"目标日（"+target+"）开盘价 "+yuan(open)+" 元高于买入限价 "+yuan(row.limitPriceFen())+" 元，未成交，委托失效，冻结已释放"
       :"目标日（"+target+"）开盘价 "+yuan(open)+" 元低于卖出限价 "+yuan(row.limitPriceFen())+" 元，未成交，委托失效，冻结已释放";
     expire(userId,row,target,"LIMIT_NOT_MET",text,now);
    }else fill(userId,row,target,open,now);
   }
  }
 }

 private void fill(String userId,Row row,LocalDate target,int openFen,Instant now){
  int fee;
  try{fee=fee(row.side(),row.qty(),openFen).totalFen();}
  catch(RuntimeException error){updateOpen(userId,row,REVIEW,"PRICE_INVALID","目标日（"+target+"）费用计算失败，冻结保留，待核对",target,now);return;}
  int maxSeq=0;
  var effective=new ArrayList<Trade>();
  for(var t:store.tradeRows(userId)){maxSeq=Math.max(maxSeq,t.seq());if(!t.voided())effective.add(t);}
  if(maxSeq>=PersonalStorage.MAX_TRADES){
   updateOpen(userId,row,REVIEW,"LEDGER_FULL","模拟流水已达 "+PersonalStorage.MAX_TRADES+" 条上限，委托无法写入流水，冻结保留，待核对",target,now);return;
  }
  PersonalStorage.PredictionRef carriedPrediction=row.predictionId()==null?null:
    new PersonalStorage.PredictionRef(row.predictionId(),row.predictionOriginDate(),row.predictionModelVersionId(),row.predictionReason(),row.createdAt(),row.predictionCreatedAt(),row.predictionLinkKind());
  var trade=new Trade(0,row.instrumentId(),target,row.side()*row.qty(),openFen,fee,"模拟委托成交（"+row.orderId().substring(0,8)+"）",false,carriedPrediction);
  effective.add(trade);
  Long initialCash=store.initialCash(userId);
  try{PersonalStorage.validate(effective,initialCash);}
  catch(BusinessException error){
   updateOpen(userId,row,REVIEW,"VALIDATION_FAILED","成交核对未通过（"+error.getMessage()+"），冻结保留，待核对",target,now);return;
  }
  int seq=maxSeq+1;
  db.update("INSERT INTO simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note,prediction_id,prediction_origin_date,prediction_model_version_id,prediction_reason,prediction_recorded_at,prediction_created_at,prediction_link_kind) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    userId,seq,row.orderId(),row.instrumentId(),java.sql.Date.valueOf(target),trade.qty(),openFen,fee,trade.note(),
    carriedPrediction==null?null:carriedPrediction.predictionId(),
    carriedPrediction==null?null:java.sql.Date.valueOf(carriedPrediction.originDate()),
    carriedPrediction==null?null:carriedPrediction.modelVersionId(),
    carriedPrediction==null?null:carriedPrediction.reason(),
    carriedPrediction==null?null:Timestamp.from(carriedPrediction.recordedAt()),
    carriedPrediction==null||carriedPrediction.predictionCreatedAt()==null?null:Timestamp.from(carriedPrediction.predictionCreatedAt()),
    carriedPrediction==null?null:carriedPrediction.linkKind());
  String reason=row.intradayOrder()?(row.side()==1?"卖一价 ":"买一价 ")+yuan(openFen)+" 元达到限价，已盘中模拟成交并释放冻结":row.side()==1
    ?"目标日（"+target+"）开盘价 "+yuan(openFen)+" 元不高于买入限价 "+yuan(row.limitPriceFen())+" 元，按开盘价模拟成交，冻结已结算"
    :"目标日（"+target+"）开盘价 "+yuan(openFen)+" 元不低于卖出限价 "+yuan(row.limitPriceFen())+" 元，按开盘价模拟成交，冻结已释放";
  db.update("UPDATE simulation_order SET status=?,reason_code=?,reason=?,target_date=?,filled_trade_seq=?,filled_price_fen=?,filled_fee_fen=?,filled_at=?,updated_at=? WHERE order_id=? AND user_id=? AND status IN "+OPEN_STATUS_SQL,
    FILLED,"FILLED",reason,java.sql.Date.valueOf(target),seq,openFen,fee,Timestamp.from(now),Timestamp.from(now),row.orderId(),userId);
  if(strategySync!=null&&row.strategyId()!=null){
   strategySync.onOrderFilled(userId,row.strategyId(),row.strategyVersion()==null?1:row.strategyVersion(),
     row.strategySignalId(),row.predictionId(),row.orderId(),seq,row.instrumentId(),
     row.side(),row.qty(),openFen,fee,target,now,row.budgetSide());
  }
 }

 private void expire(String userId,Row row,LocalDate target,String code,String reason,Instant now){
  db.update("UPDATE simulation_order SET status=?,reason_code=?,reason=?,target_date=?,updated_at=? WHERE order_id=? AND user_id=? AND status IN "+OPEN_STATUS_SQL,
    EXPIRED,code,reason,java.sql.Date.valueOf(target),Timestamp.from(now),row.orderId(),userId);
  if(strategySync!=null&&row.strategyId()!=null)strategySync.rebuildForInstrument(userId,row.strategyId(),row.instrumentId(),now);
 }

 private void updateOpen(String userId,Row row,String status,String code,String reason,LocalDate target,Instant now){
  if(row.status().equals(status)&&Objects.equals(row.reasonCode(),code)&&Objects.equals(row.reason(),reason)&&Objects.equals(row.targetDate(),target))return;
  db.update("UPDATE simulation_order SET status=?,reason_code=?,reason=?,target_date=?,updated_at=? WHERE order_id=? AND user_id=? AND status IN "+OPEN_STATUS_SQL,
    status,code,reason,target==null?null:java.sql.Date.valueOf(target),Timestamp.from(now),row.orderId(),userId);
 }

 private static boolean open(Row row){return PENDING.equals(row.status())||REVIEW.equals(row.status());}

 private OrderInput validateInput(OrderInput input){
  if(input==null||input.orderId()==null||input.instrumentId()==null)throw invalid();
  String instrument=input.instrumentId().trim().toUpperCase(Locale.ROOT);
  if(!instrument.matches("(SH|SZ)[0-9]{6}"))throw invalid();
  if(input.side()!=1&&input.side()!=-1)throw invalid();
  if(input.qty()<=0||input.qty()>MAX_ORDER_QTY)throw invalid();
  if(input.side()==1&&!BoardLotRules.validBuyQty(instrument,input.qty()))throw invalid();
  if(input.limitPriceFen()<=0||input.limitPriceFen()>MAX_LIMIT_PRICE_FEN)throw invalid();
  long amount;
  try{amount=Math.multiplyExact((long)input.qty(),(long)input.limitPriceFen());}
  catch(ArithmeticException error){throw invalid();}
  if(amount>MAX_ORDER_AMOUNT_FEN)throw invalid();
  try{fee(input.side(),input.qty(),input.limitPriceFen());}
  catch(RuntimeException error){throw invalid();}
  String predId=null,predReason=null;
  if(input.predictionId()!=null&&!input.predictionId().isBlank()){
   String trimmed=input.predictionId().strip();
   if(!PersonalStorage.predictionIdValid(trimmed))throw invalid();
   predId=trimmed.toLowerCase(Locale.ROOT);
   predReason=SimulationPredictionLinkService.cleanOptionalReason(input.predictionReason());
   if(predReason.isEmpty())predReason="预测详情发起模拟委托";
  }else if(input.predictionReason()!=null&&!input.predictionReason().isBlank()){
   throw invalid();
  }
  String stratId=null,sigId=null,budgetSide=null;
  if(input.strategyId()!=null&&!input.strategyId().isBlank()){
   String trimmed=input.strategyId().strip();
   if(!PersonalStorage.predictionIdValid(trimmed))throw invalid();
   stratId=trimmed.toLowerCase(Locale.ROOT);
  }
  if(input.strategySignalId()!=null&&!input.strategySignalId().isBlank()){
   if(stratId==null)throw invalid();
   String trimmed=input.strategySignalId().strip();
   if(!PersonalStorage.predictionIdValid(trimmed))throw invalid();
   sigId=trimmed.toLowerCase(Locale.ROOT);
  }
  if(input.budgetSide()!=null&&!input.budgetSide().isBlank()){
   if(stratId==null)throw invalid();
   String up=input.budgetSide().strip().toUpperCase(Locale.ROOT);
   if(!"LEFT".equals(up)&&!"RIGHT".equals(up))throw invalid();
   budgetSide=up;
  }
  return new OrderInput(input.orderId(),instrument,input.side(),input.qty(),input.limitPriceFen(),predId,predReason,stratId,sigId,budgetSide);
 }

 private static SimulationOrderFee.Fee fee(int side,int qty,int priceFen){
  try{return SimulationOrderFee.fee(side,qty,priceFen);}
  catch(IllegalArgumentException|ArithmeticException error){throw invalid();}
 }

 private OpenSummary openOrders(String userId){
  long[] frozen={0};int[] count={0};var sells=new HashMap<String,Long>();
  db.query("SELECT instrument_id,side,qty,reserve_cash_fen FROM simulation_order WHERE user_id=? AND status IN "+OPEN_STATUS_SQL,rs->{
   count[0]++;
   if(rs.getInt("side")==1)frozen[0]+=rs.getLong("reserve_cash_fen");
   else sells.merge(rs.getString("instrument_id"),(long)rs.getInt("qty"),Long::sum);
  },userId);
  return new OpenSummary(frozen[0],sells,count[0]);
 }

 private static long cashBalance(long initial,List<Trade> rows){
  long balance=initial;
  for(Trade t:rows){if(t.voided())continue;balance-=(long)t.qty()*t.price();balance-=t.fee();}
  return balance;
 }

 private boolean lockUser(String userId){
  return !db.queryForList("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",String.class,userId).isEmpty();
 }

 private Row findByOrderId(String orderId){
  var rows=rows("SELECT * FROM simulation_order WHERE order_id=?",orderId);
  return rows.isEmpty()?null:rows.get(0);
 }

 private List<Row> rows(String sql,Object... args){
  return db.query(sql,(rs,n)->mapRow(rs),args);
 }

 private static Row mapRow(ResultSet r)throws SQLException{
  var submitted=r.getDate("submitted_date");
  var target=r.getDate("target_date");
  var filledAt=r.getTimestamp("filled_at");
  String ruleVersion=BoardLotRules.RULE_VERSION_V1;
  try{String rv=r.getString("rule_version");if(rv!=null&&!rv.isBlank())ruleVersion=rv;}catch(SQLException ignored){}
  String predId=null,predModel=null,predReason=null,predKind=null;
  LocalDate predOrigin=null;Instant predCreated=null;
  try{
   predId=r.getString("prediction_id");
   if(predId!=null){
    var po=r.getDate("prediction_origin_date");
    predOrigin=po==null?null:po.toLocalDate();
    predModel=r.getString("prediction_model_version_id");
    predReason=r.getString("prediction_reason");
    var pc=r.getTimestamp("prediction_created_at");
    predCreated=pc==null?null:pc.toInstant();
    predKind=r.getString("prediction_link_kind");
   }
  }catch(SQLException ignored){}
  String stratId=null,sigId=null,budgetSide=null;Integer stratVer=null;
  try{
   stratId=r.getString("strategy_id");
   if(stratId!=null){
    stratVer=nullableInt(r,"strategy_version");
    sigId=r.getString("strategy_signal_id");
   }
  }catch(SQLException ignored){}
  try{budgetSide=r.getString("budget_side");}catch(SQLException ignored){}
  String convertedFromMode=null;Instant convertedAt=null;
  try{
   convertedFromMode=r.getString("converted_from_mode");
   var ct=r.getTimestamp("converted_to_intraday_at");
   convertedAt=ct==null?null:ct.toInstant();
  }catch(SQLException ignored){}
  return new Row(r.getString("order_id"),r.getString("user_id"),r.getString("instrument_id"),r.getInt("side"),r.getInt("qty"),
    r.getInt("limit_price_fen"),r.getInt("fee_upper_fen"),r.getLong("reserve_cash_fen"),r.getString("status"),
    r.getString("reason_code"),r.getString("reason"),submitted==null?null:submitted.toLocalDate(),target==null?null:target.toLocalDate(),
    nullableInt(r,"filled_trade_seq"),nullableInt(r,"filled_price_fen"),nullableInt(r,"filled_fee_fen"),
    filledAt==null?null:filledAt.toInstant(),r.getTimestamp("created_at").toInstant(),r.getTimestamp("updated_at").toInstant(),ruleVersion,
    predId,predOrigin,predModel,predReason,predCreated,predKind,stratId,stratVer,sigId,budgetSide,
    r.getBoolean("intraday_sell")||r.getBoolean("intraday_buy"),convertedFromMode,convertedAt);
 }

 private static Integer nullableInt(ResultSet r,String column)throws SQLException{
  int value=r.getInt(column);
  return r.wasNull()?null:value;
 }

 private int count(String sql,Object... args){
  Integer value=db.queryForObject(sql,Integer.class,args);
  return value==null?0:value;
 }

 private static String requireUser(Authentication auth){
  if(auth==null||!(auth.getPrincipal() instanceof Identity identity))
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  return identity.userId().toString();
 }

 private static String yuan(long fen){return java.math.BigDecimal.valueOf(fen,2).toPlainString();}
 static Instant cutoff(LocalDate target){return target.atTime(OPEN_CUTOFF_TIME).atZone(SHANGHAI).toInstant();}
 private static String cutoffText(LocalDate target){return target+" 09:30（上海时间）";}
 private static BusinessException invalid(){return new BusinessException("VALIDATION_FAILED","请核对委托：沪深股票代码、方向、数量（主板/创业板买入须为 100 股整数倍，科创板 200 股起步 1 股递增；卖出不足 200 股科创板须一次性全卖）和限价（正数，最多两位小数）",HttpStatus.BAD_REQUEST);}
 private static BusinessException notFound(){return new BusinessException("RESOURCE_NOT_FOUND","委托不存在",HttpStatus.NOT_FOUND);}
 private static BusinessException notCancellable(String message){return new BusinessException("SIMULATION_ORDER_NOT_CANCELLABLE",message,HttpStatus.CONFLICT);}
 private static BusinessException notConvertible(String message){return new BusinessException("SIMULATION_ORDER_NOT_CONVERTIBLE",message,HttpStatus.CONFLICT);}
 private static String statusLabel(String status){return switch(status){case FILLED->"已成交";case CANCELLED->"已撤销";case EXPIRED->"已失效";case REVIEW->"待核对";default->"待处理";};}
 private static BusinessException orderLimit(String message){return new BusinessException("SIMULATION_ORDER_LIMIT",message,HttpStatus.UNPROCESSABLE_ENTITY);}
 private static BusinessException disabled(){return new BusinessException("SIMULATION_ORDER_DISABLED","模拟委托已暂停（停止新委托与自动结算），已有手工流水和历史委托不受影响，请稍后再试",HttpStatus.SERVICE_UNAVAILABLE);}
}
