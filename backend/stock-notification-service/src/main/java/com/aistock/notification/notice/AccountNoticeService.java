package com.aistock.notification.notice;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AccountNoticeService {
 private static final String COMPLETED="PREDICTION_COMPLETED",UPDATED="VERIFICATION_UPDATED";
 private static final Set<String> TOP=Set.of("noticeKey","ownerId","kind","predictionId","instrumentId","details");
 private static final Set<String> COMPLETED_DETAILS=Set.of("originDate","targetDates");
 private static final Set<String> UPDATED_DETAILS=Set.of("verificationVersionId","verifiedCount","dueCount");
 private static final String UUID_PATTERN="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
 private final JdbcTemplate db;
 private final ObjectMapper mapper;
 private final Clock clock;
 private final TransactionTemplate tx;
 public AccountNoticeService(JdbcTemplate db,ObjectMapper mapper,Clock clock){
  this.db=db;this.mapper=mapper;this.clock=clock;
  tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource())));
  tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  tx.setTimeout(5);
 }
 public AccountNoticeRecords.CreateResult create(JsonNode body){
  var rendered=render(body);
  var id=UUID.randomUUID();
  var existing=find(rendered.noticeKey());
  if(existing!=null)return duplicate(existing,rendered);
  try{
   db.update("""
       insert into account_notice(notice_id,owner_id,notice_key,kind,prediction_id,instrument_id,title,body,details_json,created_at,read_at)
       values(?,?,?,?,?,?,?,?,?,?,null)
       """,id.toString(),rendered.owner().toString(),rendered.noticeKey(),rendered.kind(),rendered.predictionId().toString(),
       rendered.instrumentId(),rendered.title(),rendered.body(),rendered.detailsJson(),Timestamp.from(clock.instant()));
   return new AccountNoticeRecords.CreateResult(id,true);
  }catch(DuplicateKeyException race){
   existing=find(rendered.noticeKey());
   if(existing==null)throw race;
   return duplicate(existing,rendered);
  }
 }
 private Existing find(String noticeKey){
  return db.query("select notice_id,owner_id,kind,prediction_id,instrument_id from account_notice where notice_key=?",
      (row,index)->new Existing(UUID.fromString(row.getString(1)),UUID.fromString(row.getString(2)),row.getString(3),
      UUID.fromString(row.getString(4)),row.getString(5)),noticeKey).stream().findFirst().orElse(null);
 }
 private AccountNoticeRecords.CreateResult duplicate(Existing existing,Rendered rendered){
  if(!existing.owner().equals(rendered.owner())||!existing.kind().equals(rendered.kind())
      ||!existing.predictionId().equals(rendered.predictionId())||!existing.instrumentId().equals(rendered.instrumentId()))
   throw new BusinessException("NOTICE_KEY_CONFLICT","通知编号已用于其他事件",HttpStatus.CONFLICT);
  return new AccountNoticeRecords.CreateResult(existing.noticeId(),false);
 }
 public AccountNoticeRecords.Page list(UUID owner,int page,int size,boolean unreadOnly){
  validatePage(page,size);
  return tx.execute(status->{
   String where=" where owner_id=?"+(unreadOnly?" and read_at is null":"");
   long total=db.queryForObject("select count(*) from account_notice"+where,Long.class,owner.toString());
   long unread=db.queryForObject("select count(*) from account_notice where owner_id=? and read_at is null",Long.class,owner.toString());
   var rows=db.query("select notice_id,kind,prediction_id,instrument_id,title,body,created_at,read_at from account_notice"+where
       +" order by created_at desc,notice_id desc limit ? offset ?",(row,index)->notice(row),owner.toString(),size,(long)(page-1)*size);
   return new AccountNoticeRecords.Page(rows,page,size,total,unread);
  });
 }
 public AccountNoticeRecords.Notice read(UUID owner,UUID id){
  if(owner==null||id==null)throw invalid();
  return tx.execute(status->{
   var found=db.query("select notice_id from account_notice where owner_id=? and notice_id=? for update",
       (row,index)->row.getString(1),owner.toString(),id.toString());
   if(found.size()!=1)throw new BusinessException("RESOURCE_NOT_FOUND","通知不存在",HttpStatus.NOT_FOUND);
   db.update("update account_notice set read_at=coalesce(read_at,?) where owner_id=? and notice_id=?",
       Timestamp.from(clock.instant()),owner.toString(),id.toString());
   return db.queryForObject("select notice_id,kind,prediction_id,instrument_id,title,body,created_at,read_at from account_notice where owner_id=? and notice_id=?",
       (row,index)->notice(row),owner.toString(),id.toString());
  });
 }
 private AccountNoticeRecords.Notice notice(ResultSet row)throws SQLException{
  var read=row.getTimestamp("read_at");
  return new AccountNoticeRecords.Notice(UUID.fromString(row.getString("notice_id")),row.getString("kind"),
      UUID.fromString(row.getString("prediction_id")),row.getString("instrument_id"),row.getString("title"),
      row.getString("body"),row.getTimestamp("created_at").toInstant(),read==null?null:read.toInstant());
 }
 private Rendered render(JsonNode body){
  exactFields(body,TOP);
  String noticeKey=text(body,"noticeKey");
  if(!noticeKey.matches("[A-Za-z0-9:_.-]{1,128}"))throw invalid();
  UUID owner=uuid(text(body,"ownerId"));
  String kind=text(body,"kind");
  UUID prediction=uuid(text(body,"predictionId"));
  String instrument=text(body,"instrumentId");
  if(!instrument.matches("(SH|SZ)[0-9]{6}"))throw invalid();
  JsonNode details=body.get("details");
  if(details==null||!details.isObject())throw invalid();
  String title,bodyText;
  if(COMPLETED.equals(kind)){
   exactFields(details,COMPLETED_DETAILS);
   LocalDate origin=date(text(details,"originDate"));
   JsonNode targetNode=details.get("targetDates");
   if(targetNode==null||!targetNode.isArray()||targetNode.size()!=5)throw invalid();
   LocalDate previous=origin;
   for(JsonNode target:targetNode){if(!target.isTextual())throw invalid();LocalDate current=date(target.textValue());if(!current.isAfter(previous))throw invalid();previous=current;}
   title="五日预测已完成";
   bodyText=instrument+" 五日预测已生成，目标交易日 "+targetNode.get(0).asText()+" 至 "+targetNode.get(4).asText()+"。可前往预测记录查看原预测与核验进度。";
  }else if(UPDATED.equals(kind)){
   exactFields(details,UPDATED_DETAILS);
   uuid(text(details,"verificationVersionId"));
   int verified=integer(details,"verifiedCount"),due=integer(details,"dueCount");
   if(verified<0||due<1||due>5||verified>due)throw invalid();
   title="预测核验已更新";
   bodyText=instrument+" 预测核验更新：已核验 "+verified+"/"+due+" 个已到期交易日。可前往预测记录查看最新核验明细。";
  }else{
   throw invalid();
  }
  try{return new Rendered(noticeKey,owner,kind,prediction,instrument,title,bodyText,mapper.writeValueAsString(details));}
  catch(java.io.IOException error){throw invalid();}
 }
 private static void exactFields(JsonNode node,Set<String> allowed){
  if(node==null||!node.isObject())throw invalid();
  Set<String> seen=new HashSet<>();
  node.fieldNames().forEachRemaining(name->{if(!allowed.contains(name))throw invalid();seen.add(name);});
  if(seen.size()!=allowed.size())throw invalid();
 }
 private static String text(JsonNode body,String field){
  JsonNode value=body.get(field);
  if(value==null||!value.isTextual())throw invalid();
  return value.textValue();
 }
 private static int integer(JsonNode body,String field){
  JsonNode value=body.get(field);
  if(value==null||!value.isIntegralNumber()||!value.canConvertToInt())throw invalid();
  return value.intValue();
 }
 private static LocalDate date(String value){
  try{return LocalDate.parse(value);}catch(DateTimeParseException error){throw invalid();}
 }
 private static UUID uuid(String value){
  if(value==null||!value.matches(UUID_PATTERN))throw invalid();
  return UUID.fromString(value);
 }
 static void validatePage(int page,int size){
  if(page<1||page>100000||size<1||size>50)throw invalid();
 }
 static BusinessException invalid(){
  return new BusinessException("VALIDATION_FAILED","通知参数无效",HttpStatus.BAD_REQUEST);
 }
 private record Existing(UUID noticeId,UUID owner,String kind,UUID predictionId,String instrumentId){}
 private record Rendered(String noticeKey,UUID owner,String kind,UUID predictionId,String instrumentId,String title,String body,String detailsJson){}
}
