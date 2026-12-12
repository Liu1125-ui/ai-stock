package com.aistock.user.watchlist;

import com.aistock.common.*;
import com.aistock.user.session.Identity;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PersonalStorage {
 public record Trade(String id,LocalDate date,int qty,int price,int fee){}
 public record Batch(UUID requestId,int expected,List<Trade> rows){}
 public record Label(String id,String group,Boolean pin){}
 private final JdbcTemplate db;
 public PersonalStorage(JdbcTemplate db){this.db=db;}
 static BusinessException invalid(){return new BusinessException("VALIDATION_FAILED","请核对股票、数量、日期和费用",HttpStatus.BAD_REQUEST);}
 static BusinessException conflict(){return new BusinessException("REVISION_CONFLICT","记录已变化，请刷新后核对再操作",HttpStatus.CONFLICT);}
 private String owner(Authentication auth,boolean lock){
  if(auth==null||!(auth.getPrincipal() instanceof Identity i))throw new BusinessException("AUTH_REQUIRED","请登录",HttpStatus.UNAUTHORIZED);
  String id=i.userId().toString();
  if(lock)db.queryForObject("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",String.class,id);
  return id;
 }
 public List<Label> labels(Authentication a){
  return db.query("SELECT instrument_id,label,pinned FROM watchlist_label WHERE user_id=?",(r,n)->new Label(r.getString(1),r.getString(2),r.getBoolean(3)),owner(a,false));
 }
 @Transactional(rollbackFor=Exception.class)
 public List<Label> update(Authentication a,List<Label> rows){
  String id=owner(a,true);
  if(rows==null||rows.isEmpty()||rows.size()>20)throw invalid();
  Set<String> seen=new HashSet<>();
  for(Label l:rows){
   if(l==null||l.id()==null||!seen.add(l.id())||!l.id().matches("(SH|SZ)[0-9]{6}|HK[0-9]{5}")||
      (l.group()==null&&l.pin()==null)||(l.group()!=null&&(l.group().length()>16||l.group().chars().anyMatch(Character::isISOControl))))throw invalid();
   if(db.queryForList("SELECT instrument_id FROM watchlist WHERE user_id=? AND instrument_id=? FOR UPDATE",id,l.id()).isEmpty())throw conflict();
   db.update("INSERT INTO watchlist_label(user_id,instrument_id,label,pinned) VALUES(?,?,COALESCE(?,''),COALESCE(?,0)) ON DUPLICATE KEY UPDATE label=COALESCE(?,label),pinned=COALESCE(?,pinned)",id,l.id(),l.group(),l.pin(),l.group(),l.pin());
  }
  return labels(a);
 }
 public List<Trade> trades(Authentication a){
  return db.query("SELECT instrument_id,trade_date,qty,price_fen,fee_fen FROM simulation_trade WHERE user_id=? ORDER BY seq_no",
   (r,n)->new Trade(r.getString(1),r.getDate(2).toLocalDate(),r.getInt(3),r.getInt(4),r.getInt(5)),owner(a,false));
 }
 static void validate(List<Trade> rows){
  LocalDate last=LocalDate.of(1990,1,1),today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
  Map<String,Long> balances=new HashMap<>();
  long turnover=0;
  for(Trade t:rows){
   if(t==null||t.id()==null||!t.id().matches("(SH|SZ)[0-9]{6}")||t.date()==null||t.date().isBefore(last)||t.date().isAfter(today)||
      t.qty()==0||t.price()<=0||t.fee()<0||balances.merge(t.id(),(long)t.qty(),Long::sum)<0)throw invalid();
   turnover+=Math.abs((long)t.qty()*t.price())+t.fee();
   if(turnover>9007199254740991L)throw invalid();
   last=t.date();
  }
 }
 @Transactional(rollbackFor=Exception.class)
 public List<Trade> append(Authentication a,Batch b){
  String id=owner(a,true);
  if(b==null||b.requestId()==null||b.rows()==null||b.rows().isEmpty()||b.rows().size()>300||b.expected()<0)throw invalid();
  var rows=new ArrayList<>(trades(a));
  String req=b.requestId().toString();
  var prior=db.queryForList("SELECT seq_no FROM simulation_trade WHERE user_id=? AND request_id=? ORDER BY seq_no",Integer.class,id,req);
  if(!prior.isEmpty()){
   if(prior.get(0)!=b.expected()+1||!rows.subList(prior.get(0)-1,prior.get(prior.size()-1)).equals(b.rows()))throw conflict();
   return rows;
  }
  if(rows.size()!=b.expected()||(!rows.isEmpty()&&b.rows().size()!=1))throw conflict();
  rows.addAll(b.rows());
  if(rows.size()>300)throw invalid();
  validate(rows);
  int seq=b.expected();
  for(var t:b.rows())db.update("INSERT INTO simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen) VALUES(?,?,?,?,?,?,?,?)",id,++seq,req,t.id(),t.date(),t.qty(),t.price(),t.fee());
  return rows;
 }
}
