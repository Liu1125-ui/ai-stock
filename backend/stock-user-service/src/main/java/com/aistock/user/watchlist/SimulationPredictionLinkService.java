package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 复盘预测关联服务：为已有模拟成交流水补链、更正或解除预测关联。
 * 只更新 prediction_* 元数据列，绝不改动股票、日期、数量、成交价、费用、备注或作废状态。
 */
@Service
public class SimulationPredictionLinkService {
 private record TargetTrade(int seqNo,String instrumentId,LocalDate tradeDate,boolean voided,Instant orderCreatedAt){}
 private final JdbcTemplate db;
 private final PersonalStorage store;
 private final SimulationPredictionGate predictions;
 private final TransactionTemplate tx;

 @Autowired
 public SimulationPredictionLinkService(JdbcTemplate db,PersonalStorage store,SimulationPredictionGate predictions){
  this.db=db;
  this.store=store;
  this.predictions=predictions;
  var manager=new DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource()));
  this.tx=new TransactionTemplate(manager);
  this.tx.setTimeout(10);
 }

 public List<Trade> link(Authentication auth,int seq,String predictionId,String rawReason){
  String userId=requireUser(auth);
  if(seq<1)throw PersonalStorage.invalid();
  if(!PersonalStorage.predictionIdValid(predictionId))throw PersonalStorage.invalid();
  String trimmedReason=cleanOptionalReason(rawReason);
  if(predictions==null)throw SimulationPredictionGate.unavailable();

  // 先在事务外读取目标流水及关联委托下单时间，再调用预测服务核验，避免外部延迟占用用户行锁。
  var snapshot=findTarget(userId,seq);
  if(snapshot==null)throw PersonalStorage.notFound();
  if(snapshot.voided())throw voidedTrade();

  var resolved=predictions.resolveForReviewLink(userId,snapshot.instrumentId(),snapshot.tradeDate(),snapshot.orderCreatedAt(),predictionId);
  String finalReason=trimmedReason.isEmpty()?defaultReason(resolved.linkKind()):trimmedReason;

  return Objects.requireNonNull(tx.execute(status->{
   if(db.queryForList("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",String.class,userId).isEmpty()){
    throw PersonalStorage.notFound();
   }
   var current=findTarget(userId,seq);
   if(current==null)throw PersonalStorage.notFound();
   if(current.voided())throw voidedTrade();
   if(!current.instrumentId().equals(snapshot.instrumentId())||!current.tradeDate().equals(snapshot.tradeDate())){
    throw PersonalStorage.conflict();
   }
   db.update(
     "UPDATE simulation_trade SET prediction_id=?,prediction_origin_date=?,prediction_model_version_id=?,prediction_reason=?,prediction_recorded_at=?,prediction_created_at=?,prediction_link_kind=? WHERE user_id=? AND seq_no=?",
     resolved.predictionId(),
     Date.valueOf(resolved.originDate()),
     resolved.modelVersionId(),
     finalReason,
     Timestamp.from(resolved.recordedAt()),
     Timestamp.from(resolved.predictionCreatedAt()),
     resolved.linkKind(),
     userId,
     seq
   );
   return store.tradeRows(userId);
  }));
 }

 public List<Trade> unlink(Authentication auth,int seq){
  String userId=requireUser(auth);
  if(seq<1)throw PersonalStorage.invalid();
  return Objects.requireNonNull(tx.execute(status->{
   if(db.queryForList("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",String.class,userId).isEmpty()){
    throw PersonalStorage.notFound();
   }
   var current=findTarget(userId,seq);
   if(current==null)throw PersonalStorage.notFound();
   db.update(
     "UPDATE simulation_trade SET prediction_id=NULL,prediction_origin_date=NULL,prediction_model_version_id=NULL,prediction_reason=NULL,prediction_recorded_at=NULL,prediction_created_at=NULL,prediction_link_kind=NULL WHERE user_id=? AND seq_no=?",
     userId,
     seq
   );
   return store.tradeRows(userId);
  }));
 }

 private TargetTrade findTarget(String userId,int seq){
  var rows=db.query(
    "SELECT t.seq_no,t.instrument_id,t.trade_date,(v.seq_no IS NOT NULL) AS voided,o.created_at AS order_created_at "
      +"FROM simulation_trade t "
      +"LEFT JOIN simulation_trade_void v ON v.user_id=t.user_id AND v.seq_no=t.seq_no "
      +"LEFT JOIN simulation_order o ON o.user_id=t.user_id AND o.filled_trade_seq=t.seq_no AND o.status='FILLED' "
      +"WHERE t.user_id=? AND t.seq_no=?",
    (r,n)->{
     var ts=r.getTimestamp("order_created_at");
     return new TargetTrade(r.getInt("seq_no"),r.getString("instrument_id"),r.getDate("trade_date").toLocalDate(),r.getBoolean("voided"),ts==null?null:ts.toInstant());
    },
    userId,seq
  );
  return rows.isEmpty()?null:rows.get(0);
 }

 static String cleanOptionalReason(String raw){
  if(raw==null)return "";
  String value=raw.strip();
  if(value.codePointCount(0,value.length())>200||value.chars().anyMatch(Character::isISOControl)){
   throw PersonalStorage.invalidReason();
  }
  return value;
 }

 static String defaultReason(String linkKind){
  if(SimulationPredictionGate.LINK_POST_HOC.equals(linkKind))return "复盘关联（事后对照）";
  if(SimulationPredictionGate.LINK_UNCERTAIN.equals(linkKind))return "复盘关联（时间顺序待确认）";
  return "复盘关联预测";
 }

 private static BusinessException voidedTrade(){
  return new BusinessException("SIMULATION_TRADE_VOIDED","已作废的流水不能关联预测",HttpStatus.CONFLICT);
 }

 private static String requireUser(Authentication auth){
  if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity)){
   throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
  }
  return identity.userId().toString();
 }
}
