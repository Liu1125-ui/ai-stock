package com.aistock.prediction.notice;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

public final class PredictionNoticeDispatcher {
 private static final Logger LOG=LoggerFactory.getLogger(PredictionNoticeDispatcher.class);
 public interface Transport { void deliver(String requestJson) throws Exception; }
 public record Settings(boolean enabled,int leaseSeconds,int retryBaseSeconds,int retryMaxSeconds){}
 private record Row(String key,String request,int attempts){}
 private record Claim(Row row,String token){}
 private final JdbcTemplate db;
 private final Clock clock;
 private final Transport transport;
 private final Settings settings;
 private final TransactionTemplate tx;
 public PredictionNoticeDispatcher(JdbcTemplate db,Clock clock,Transport transport,Settings settings){
  this.db=db;this.clock=clock;this.transport=transport;this.settings=settings;
  this.tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource())));
  this.tx.setTimeout(5);
 }
 @Scheduled(fixedDelayString="${aistock.notification.dispatch-delay-ms:5000}",initialDelayString="${aistock.notification.dispatch-delay-ms:5000}")
 public void runBatch(){if(!settings.enabled())return;dispatchBatch(20);}
 public int dispatchBatch(int limit){
  if(!settings.enabled()||limit<1)return 0;
  int processed=0;
  for(int i=0;i<limit;i++){
   Claim claim=claim();
   if(claim==null)break;
   boolean delivered=false;String error=null;
   try{transport.deliver(claim.row().request());delivered=true;}
   catch(Exception failure){error=describe(failure);LOG.warn("Prediction notice delivery failed: key={}, attempt={}, error={}",claim.row().key(),claim.row().attempts(),error);}
   finish(claim,delivered,error);
   processed++;
   if(Thread.currentThread().isInterrupted())break;
  }
  return processed;
 }
 private Claim claim(){
  return tx.execute(status->{
   Instant now=clock.instant();Timestamp at=Timestamp.from(now);
   List<Row> rows=db.query("""
       select notice_key,request_json,attempts from prediction_notice_outbox
       where (state='PENDING' and next_attempt_at<=?) or (state='CLAIMED' and lease_until<=?)
       order by created_at,notice_key limit 1 for update skip locked
       """,(row,index)->new Row(row.getString(1),row.getString(2),row.getInt(3)),at,at);
   if(rows.isEmpty())return null;
   Row row=rows.get(0);String token=UUID.randomUUID().toString();
   int attempts=row.attempts()+1;
   db.update("""
       update prediction_notice_outbox set state='CLAIMED',claim_token=?,lease_until=?,attempts=?,updated_at=?
       where notice_key=? and ((state='PENDING' and next_attempt_at<=?) or (state='CLAIMED' and lease_until<=?))
       """,token,Timestamp.from(now.plusSeconds(Math.max(1,settings.leaseSeconds()))),attempts,at,row.key(),at,at);
   return new Claim(new Row(row.key(),row.request(),attempts),token);
  });
 }
 private void finish(Claim claim,boolean delivered,String error){
  Instant now=clock.instant();Timestamp at=Timestamp.from(now);
  if(delivered){
   db.update("""
       update prediction_notice_outbox set state='DELIVERED',delivered_at=?,claim_token=null,lease_until=null,
         last_error=null,updated_at=? where notice_key=? and state='CLAIMED' and claim_token=?
       """,at,at,claim.row().key(),claim.token());
   return;
  }
  long delay=retryDelay(claim.row().attempts());
  db.update("""
      update prediction_notice_outbox set state='PENDING',claim_token=null,lease_until=null,
        next_attempt_at=?,last_error=?,updated_at=? where notice_key=? and state='CLAIMED' and claim_token=?
      """,Timestamp.from(now.plusSeconds(delay)),truncate(error),at,claim.row().key(),claim.token());
 }
 private long retryDelay(int attempts){
  long base=Math.max(1,settings.retryBaseSeconds()),max=Math.max(base,settings.retryMaxSeconds());
  int exponent=Math.min(Math.max(attempts-1,0),20);
  return Math.min(max,base*(1L<<exponent));
 }
 private static String describe(Exception failure){
  String message=failure.getMessage();
  return failure.getClass().getSimpleName()+(message==null||message.isBlank()?"":": "+message);
 }
 private static String truncate(String value){
  if(value==null||value.length()<=200)return value;
  return value.substring(0,200);
 }
}
