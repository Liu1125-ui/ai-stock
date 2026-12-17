package com.aistock.notification.alert;
import com.aistock.notification.alertmail.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.dao.DuplicateKeyException;

@Component
public record TechnicalMail(JdbcTemplate db, AlertMailAccountClient accounts, SmtpAlertMailTransport smtp,
                            AlertMailConfiguration.Policy policy, Clock clock,
                            @org.springframework.beans.factory.annotation.Value("${TECHNICAL_MAIL_ENABLED:false}") boolean technicalEnabled) {
 boolean ready(){return technicalEnabled && smtp.ready();}
 boolean opted(UUID id){return db.queryForObject("SELECT COUNT(*) FROM notification_preference WHERE user_id=? AND email_enabled=1",Integer.class,id.toString())==1;}
 void change(UUID id,String stock,boolean on){
  Long revision=null;
  if(on){
   if(!ready()||!opted(id))throw AlertRemoteHttp.invalid();
   var a=accounts.context(id);
   if(!id.equals(a.userId())||!a.emailVerified()||!"ENABLED".equals(a.status()))throw AlertRemoteHttp.invalid();
   revision=a.revision();
  }
  if(db.update("UPDATE technical_subscription SET revision=?,mail_account=?,mail_since=? WHERE owner_id=? AND stock=?",
    UUID.randomUUID().toString(),revision,on?LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai"))):null,id.toString(),stock)!=1)throw AlertRemoteHttp.invalid();
 }
 public void record(String user,String stock,LocalDate date,String code,String version,String revision){
  try{db.update("INSERT INTO technical_signal(owner_id,stock,trade_day,result_code,source_version) VALUES(?,?,?,?,?)",user,stock,date,code,version);}
  catch(DuplicateKeyException existing){return;}
  if(!ready())return;
  var now=clock.instant();
  db.update("""
   UPDATE technical_signal m JOIN technical_subscription s USING(owner_id,stock)
   JOIN notification_preference p ON p.user_id=m.owner_id
   SET m.mail_state='PENDING',m.mail_due=?,m.mail_expiry=?,m.mail_account=s.mail_account,m.mail_pref=p.revision,m.mail_rev=s.revision
   WHERE m.owner_id=? AND m.stock=? AND m.trade_day=? AND s.revision=? AND s.mail_since<m.trade_day AND p.email_enabled=1
   """,Timestamp.from(now),Timestamp.from(now.plus(policy.ttl())),user,stock,date,revision);
 }
 private record Hit(String user,String stock,LocalDate day,String code,long account,int attempts){}
 public void tick(){
  var now=Timestamp.from(clock.instant());
  db.update("UPDATE technical_signal SET mail_state='UNKNOWN' WHERE mail_state='SENDING' AND mail_due<=?",now);
  db.update("""
   UPDATE technical_signal m LEFT JOIN technical_subscription s ON s.owner_id=m.owner_id AND s.stock=m.stock AND s.revision=m.mail_rev
   LEFT JOIN notification_preference p ON p.user_id=m.owner_id AND p.revision=m.mail_pref AND p.email_enabled=1
   SET m.mail_state=IF(m.mail_expiry<=?,'EXPIRED','CANCELLED')
   WHERE m.mail_state='PENDING' AND (m.mail_expiry<=? OR s.owner_id IS NULL OR p.user_id IS NULL)
   """,now,now);
  if(!ready())return;
  var hits=db.query("SELECT owner_id,stock,trade_day,result_code,mail_account,mail_attempts FROM technical_signal WHERE mail_state='PENDING' AND mail_due<=? ORDER BY mail_due LIMIT 10",
   (r,i)->new Hit(r.getString(1),r.getString(2),r.getDate(3).toLocalDate(),r.getString(4),r.getLong(5),r.getInt(6)),now);
  for(var h:hits)deliver(h);
 }
 private void deliver(Hit h){
  var id=UUID.fromString(h.user());
  AlertMailAccountClient.MailTarget target;
  try{target=accounts.target(id,h.account());}
  catch(RuntimeException unavailable){finish(h,"PENDING","FAILED",h.attempts());return;}
  if(!id.equals(target.userId())||target.revision()!=h.account()||!target.emailVerified()||!"ENABLED".equals(target.status())){
   finish(h,"PENDING","CANCELLED",h.attempts());return;
  }
  var now=clock.instant();
  if(db.update("""
   UPDATE technical_signal m JOIN technical_subscription s USING(owner_id,stock)
   JOIN notification_preference p ON p.user_id=m.owner_id
   SET m.mail_state='SENDING',m.mail_attempts=m.mail_attempts+1,m.mail_due=?
   WHERE m.owner_id=? AND m.stock=? AND m.trade_day=? AND m.mail_state='PENDING' AND m.mail_attempts=?
   AND m.mail_expiry>? AND m.mail_due<=? AND s.revision=m.mail_rev AND s.mail_account=m.mail_account
   AND p.revision=m.mail_pref AND p.email_enabled=1
   """,Timestamp.from(now.plus(policy.lease())),h.user(),h.stock(),h.day(),h.attempts(),Timestamp.from(now),Timestamp.from(now))!=1)return;
  String signal=describe(h.code());
  String state;
  try{state=switch(smtp.send(new AlertMailTransport.Command(target.email(),"技术预警 · "+h.stock(),h.day()+" 收盘日线："+h.stock()+"，"+signal+"。放量指成交量达到前五日均量的两倍或以上；连续涨跌与区间突破的历史窗口均不含当日。可在预警规则中关闭该股邮件。"))){
   case ACCEPTED -> "ACCEPTED";case UNKNOWN -> "UNKNOWN";
   case DEFINITE_NOT_ACCEPTED -> h.attempts()+1<policy.maxAttempts()?"PENDING":"FAILED";
  };}catch(RuntimeException uncertain){state="UNKNOWN";}
  finish(h,"SENDING",state,h.attempts()+1);
 }
 static String describe(String code){
  if(code==null||code.isBlank()||"NONE".equals(code))return "未命中技术条件";
  var parts=new java.util.ArrayList<String>();
  for(var token:code.split("_"))parts.add(switch(token){
   case "UP" -> "MA5 上穿 MA20";
   case "DOWN" -> "MA5 下穿 MA20";
   case "VOLUME" -> "成交量达到前五日均量的两倍";
   case "RISE3" -> "连续 3 个交易日收盘上涨";
   case "FALL3" -> "连续 3 个交易日收盘下跌";
   case "BRKUP" -> "收盘突破前 20 日最高价";
   case "BRKDOWN" -> "收盘跌破前 20 日最低价";
   default -> "其他技术条件";
  });
  return String.join("、",parts);
 }
 private void finish(Hit h,String expected,String state,int attempts){
  var due=clock.instant().plusSeconds(attempts<=1?policy.retryInitial():policy.retryLater());
  db.update("UPDATE technical_signal SET mail_state=?,mail_due=? WHERE owner_id=? AND stock=? AND trade_day=? AND mail_state=? AND mail_attempts=?",state,Timestamp.from(due),h.user(),h.stock(),h.day(),expected,attempts);
 }
}
