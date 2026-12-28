package com.aistock.user.watchlist;

import com.aistock.common.*;
import com.aistock.user.admin.AuditRepository;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PersonalStorage {
 public static final long MAX_INITIAL_CASH_FEN=100_000_000_000L;
 public static final int MAX_TRADES=300;
 public static final int MAX_CSV_BYTES=131072;
 private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
 private static final TypeReference<List<Trade>> TRADES=new TypeReference<>(){};
 public record PredictionRef(String predictionId,LocalDate originDate,String modelVersionId,String reason,Instant recordedAt,Instant predictionCreatedAt,String linkKind){
  public PredictionRef(String predictionId,LocalDate originDate,String modelVersionId,String reason,Instant recordedAt){this(predictionId,originDate,modelVersionId,reason,recordedAt,null,null);}
 }
 public record Trade(int seq,String id,LocalDate date,int qty,int price,int fee,String note,boolean voided,PredictionRef prediction,String tradeSource,String orderId,Instant orderCreatedAt,Instant filledAt){
  public Trade(String id,LocalDate date,int qty,int price,int fee){this(0,id,date,qty,price,fee,"",false,null,null,null,null,null);}
  public Trade(String id,LocalDate date,int qty,int price,int fee,String note){this(0,id,date,qty,price,fee,note,false,null,null,null,null,null);}
  public Trade(int seq,String id,LocalDate date,int qty,int price,int fee,String note,boolean voided){this(seq,id,date,qty,price,fee,note,voided,null,null,null,null,null);}
  public Trade(int seq,String id,LocalDate date,int qty,int price,int fee,String note,boolean voided,PredictionRef prediction){this(seq,id,date,qty,price,fee,note,voided,prediction,null,null,null,null);}
  public Trade{note=note==null?"":note;}
 }
 public record Batch(UUID requestId,int expected,List<Trade> rows){}
 public record Label(String id,String group,Boolean pin){}
 public record Account(Long initialCashFen,long revision,int tradeCount,boolean initialCashEditable,long maxInitialCashFen,long frozenCashFen,int openOrderCount){
  public Account(Long initialCashFen,long revision,int tradeCount,boolean initialCashEditable,long maxInitialCashFen){this(initialCashFen,revision,tradeCount,initialCashEditable,maxInitialCashFen,0,0);}
 }
 public record AccountUpdate(Long initialCashFen,long expectedRevision){}
 public record VoidInput(UUID requestId,int seq){}
 public record ResetInput(UUID requestId,int expectedRows,long expectedAccountRevision){}
 public record ArchiveSummary(UUID archiveId,Instant archivedAt,Long initialCashFen,int tradeCount,int effectiveTradeCount){}
 public record ArchiveDetail(UUID archiveId,Instant archivedAt,Long initialCashFen,List<Trade> trades){}
 public record ImportError(int line,String message){}
 public record ImportPreview(boolean valid,List<ImportError> errors,int rowCount,int expectedRows,long expectedAccountRevision,Long initialCashFen,List<Trade> rows){}
 public record ImportInput(UUID requestId,int expectedRows,long expectedAccountRevision,String csv){}
 public record ImportReceipt(UUID requestId,String state,String message,long expectedAccountRevision,long accountRevision,Long initialCashFen,int expectedRows,int rowsAfter,int createdCount,Instant createdAt){}
 private record StoredImport(ImportReceipt receipt,String payloadHash){}
 private record StoredArchive(ArchiveSummary summary,String requestHash){}
 private final JdbcTemplate db;
 private final SimulationMarketGate market;
 private final SimulationPredictionGate predictions;
 private final Clock clock;
 private final AuditRepository audit;
 public static final String RESET_AUDIT_ACTION="SIMULATION_LEDGER_RESET";
 public PersonalStorage(JdbcTemplate db){this(db,null,null,Clock.systemUTC());}
 public PersonalStorage(JdbcTemplate db,SimulationMarketGate market){this(db,market,null,Clock.systemUTC());}
 public PersonalStorage(JdbcTemplate db,SimulationMarketGate market,SimulationPredictionGate predictions){this(db,market,predictions,Clock.systemUTC());}
 @Autowired public PersonalStorage(JdbcTemplate db,SimulationMarketGate market,SimulationPredictionGate predictions,Clock clock){
  this.db=db;this.market=market;this.predictions=predictions;this.clock=clock==null?Clock.systemUTC():clock;this.audit=new AuditRepository(db);
 }
 static final String UUID_PATTERN="[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}";
 static BusinessException invalid(){return new BusinessException("VALIDATION_FAILED","请核对股票、数量、日期和费用",HttpStatus.BAD_REQUEST);}
 static BusinessException invalidNote(){return new BusinessException("VALIDATION_FAILED","备注最多 200 字且不能包含控制字符",HttpStatus.BAD_REQUEST);}
 static BusinessException invalidReason(){return new BusinessException("VALIDATION_FAILED","请填写关联预测的个人理由（最多 200 字，不能包含控制字符）",HttpStatus.BAD_REQUEST);}
 static BusinessException conflict(){return new BusinessException("REVISION_CONFLICT","记录已变化，请刷新后核对再操作",HttpStatus.CONFLICT);}
 static BusinessException voidConflict(){return new BusinessException("REVISION_CONFLICT","只能作废最后一笔有效模拟流水，请重新读取后再操作",HttpStatus.CONFLICT);}
 static BusinessException requestConflict(){return new BusinessException("REQUEST_CONFLICT","请求编号已用于不同操作，请重新核对",HttpStatus.CONFLICT);}
 static BusinessException accountLocked(){return new BusinessException("SIMULATION_ACCOUNT_LOCKED","已有模拟流水，初始资金已锁定，不能修改；如需重设，请先归档并重置账本",HttpStatus.CONFLICT);}
 static BusinessException ledgerEmpty(){return new BusinessException("SIMULATION_LEDGER_EMPTY","当前没有模拟流水，无需重置；可以直接设置初始资金或继续记账",HttpStatus.CONFLICT);}
 static BusinessException ledgerNotEmpty(){return new BusinessException("SIMULATION_LEDGER_NOT_EMPTY","只有空账本可以导入 CSV；当前账本已有流水",HttpStatus.CONFLICT);}
 static BusinessException importTooLarge(){return new BusinessException("SIMULATION_IMPORT_TOO_LARGE","CSV 文件超过 128 KB 大小限制",HttpStatus.PAYLOAD_TOO_LARGE);}
 static BusinessException notFound(){return new BusinessException("RESOURCE_NOT_FOUND","记录不存在",HttpStatus.NOT_FOUND);}
 static BusinessException cashInsufficient(int row,Trade trade,long initialCashFen,long cash){
  return new BusinessException("SIMULATION_CASH_INSUFFICIENT","模拟现金不足：初始资金 "+yuan(initialCashFen)+" 元，第 "+row+" 笔（"+trade.id()+"，"+trade.date()+"）后现金为 "+yuan(cash)+" 元；请调整交易或初始资金",HttpStatus.UNPROCESSABLE_ENTITY);
 }
 static BusinessException ruleViolation(String message){return new BusinessException("SIMULATION_RULE_VIOLATION",message,HttpStatus.UNPROCESSABLE_ENTITY);}
 private static String yuan(long fen){return BigDecimal.valueOf(fen,2).toPlainString();}
 private static Long nullableLong(Object value){return value==null?null:((Number)value).longValue();}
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
 public List<Trade> trades(Authentication a){return tradeRows(owner(a,false));}
 public List<Trade> tradeRows(String id){
  return db.query("SELECT t.seq_no,t.instrument_id,t.trade_date,t.qty,t.price_fen,t.fee_fen,t.note,(v.seq_no IS NOT NULL) AS voided,t.prediction_id,t.prediction_origin_date,t.prediction_model_version_id,t.prediction_reason,t.prediction_recorded_at,t.prediction_created_at,t.prediction_link_kind,o.order_id,o.created_at AS order_created_at,o.filled_at AS order_filled_at FROM simulation_trade t LEFT JOIN simulation_trade_void v ON v.user_id=t.user_id AND v.seq_no=t.seq_no LEFT JOIN simulation_order o ON o.user_id=t.user_id AND o.filled_trade_seq=t.seq_no AND o.status='FILLED' WHERE t.user_id=? ORDER BY t.seq_no",
   (r,n)->{
    String orderId=r.getString("order_id");
    var orderCreated=r.getTimestamp("order_created_at");
    var orderFilled=r.getTimestamp("order_filled_at");
    String source=orderId==null?"MANUAL":"ORDER";
    return new Trade(r.getInt("seq_no"),r.getString("instrument_id"),r.getDate("trade_date").toLocalDate(),r.getInt("qty"),r.getInt("price_fen"),r.getInt("fee_fen"),r.getString("note"),r.getBoolean("voided"),predictionRef(r),source,orderId,orderCreated==null?null:orderCreated.toInstant(),orderFilled==null?null:orderFilled.toInstant());
   },id);
 }
 private static PredictionRef predictionRef(java.sql.ResultSet r)throws java.sql.SQLException{
  String id=r.getString("prediction_id");
  if(id==null)return null;
  var origin=r.getDate("prediction_origin_date");
  var recorded=r.getTimestamp("prediction_recorded_at");
  var created=r.getTimestamp("prediction_created_at");
  String kind=r.getString("prediction_link_kind");
  return new PredictionRef(id,origin==null?null:origin.toLocalDate(),r.getString("prediction_model_version_id"),r.getString("prediction_reason"),recorded==null?null:recorded.toInstant(),created==null?null:created.toInstant(),kind);
 }
 public Account account(Authentication a){return view(owner(a,false));}
 private Account view(String id){
  var states=db.query("SELECT initial_cash_fen,revision FROM simulation_account WHERE user_id=?",(r,n)->{
   var value=r.getObject(1);return new Account(nullableLong(value),r.getLong(2),0,false,MAX_INITIAL_CASH_FEN,0,0);
  },id);
  var base=states.isEmpty()?new Account(null,0,0,false,MAX_INITIAL_CASH_FEN,0,0):states.get(0);
  Integer count=db.queryForObject("SELECT COUNT(*) FROM simulation_trade WHERE user_id=?",Integer.class,id);
  int tradeCount=count==null?0:count;
  var open=openReservations(id);
  return new Account(base.initialCashFen(),base.revision(),tradeCount,tradeCount==0&&open.count()==0,MAX_INITIAL_CASH_FEN,open.frozenCashFen(),open.count());
 }
 @Transactional(rollbackFor=Exception.class)
 public Account setAccount(Authentication a,AccountUpdate input){
  String id=owner(a,true);
  if(input==null||input.expectedRevision()<0||(input.initialCashFen()!=null&&(input.initialCashFen()<=0||input.initialCashFen()>MAX_INITIAL_CASH_FEN)))throw invalid();
  Integer count=db.queryForObject("SELECT COUNT(*) FROM simulation_trade WHERE user_id=?",Integer.class,id);
  if(count!=null&&count>0)throw accountLocked();
  if(openReservations(id).count()>0)throw new BusinessException("SIMULATION_OPEN_ORDERS","存在未完成模拟委托，请先撤销未成交委托或等待结算后再修改初始资金",HttpStatus.CONFLICT);
  var revisions=db.query("SELECT revision FROM simulation_account WHERE user_id=? FOR UPDATE",(r,n)->r.getLong(1),id);
  long current=revisions.isEmpty()?0:revisions.get(0);
  if(current!=input.expectedRevision())throw conflict();
  long next=current+1;
  if(input.initialCashFen()==null){
   if(!revisions.isEmpty())db.update("UPDATE simulation_account SET initial_cash_fen=NULL,revision=?,updated_at=CURRENT_TIMESTAMP(3) WHERE user_id=?",next,id);
  }else if(revisions.isEmpty()){
   db.update("INSERT INTO simulation_account(user_id,initial_cash_fen,revision,created_at,updated_at) VALUES(?,?,?,CURRENT_TIMESTAMP(3),CURRENT_TIMESTAMP(3))",id,input.initialCashFen(),next);
  }else{
   db.update("UPDATE simulation_account SET initial_cash_fen=?,revision=?,updated_at=CURRENT_TIMESTAMP(3) WHERE user_id=?",input.initialCashFen(),next,id);
  }
  return view(id);
 }
 public Long initialCash(String id){
  var values=db.query("SELECT initial_cash_fen FROM simulation_account WHERE user_id=?",(r,n)->nullableLong(r.getObject(1)),id);
  return values.isEmpty()?null:values.get(0);
 }
 static String cleanNote(String note){
  if(note==null)return "";
  String value=note.strip();
  if(value.codePointCount(0,value.length())>200||value.chars().anyMatch(Character::isISOControl))throw invalidNote();
  return value;
 }
 static boolean noteValid(String note){return note!=null&&note.codePointCount(0,note.length())<=200&&note.chars().noneMatch(Character::isISOControl);}
 static String cleanReason(String reason){
  if(reason==null)throw invalidReason();
  String value=reason.strip();
  if(value.isEmpty()||value.codePointCount(0,value.length())>200||value.chars().anyMatch(Character::isISOControl))throw invalidReason();
  return value;
 }
 static boolean reasonValid(String reason){return reason!=null&&!reason.isBlank()&&reason.codePointCount(0,reason.length())<=200&&reason.chars().noneMatch(Character::isISOControl);}
 static boolean predictionIdValid(String id){return id!=null&&id.matches(UUID_PATTERN);}
 static boolean predictionValid(PredictionRef p,boolean allowUnfinished){
  if(p==null||!predictionIdValid(p.predictionId())||!reasonValid(p.reason()))return false;
  if(p.linkKind()!=null&&!Set.of("BASIS","UNCERTAIN","POST_HOC").contains(p.linkKind()))return false;
  boolean complete=p.originDate()!=null&&p.modelVersionId()!=null&&p.recordedAt()!=null;
  boolean empty=p.originDate()==null&&p.modelVersionId()==null&&p.recordedAt()==null&&p.predictionCreatedAt()==null&&p.linkKind()==null;
  return (complete&&predictionIdValid(p.modelVersionId()))||(allowUnfinished&&empty);
 }
 static void validate(List<Trade> rows){validate(rows,null);}
 static void validate(List<Trade> rows,Long initialCashFen){validateInternal(rows,initialCashFen,0);}
 static void validateAppend(List<Trade> history,List<Trade> input,Long initialCashFen){
  var combined=new ArrayList<Trade>(history.size()+input.size());
  combined.addAll(history);combined.addAll(input);
  validateInternal(combined,initialCashFen,history.size());
 }
 private static void validateInternal(List<Trade> rows,Long initialCashFen,int strictFrom){
  if(initialCashFen!=null&&(initialCashFen<=0||initialCashFen>MAX_INITIAL_CASH_FEN))throw invalid();
  if(rows==null)throw invalid();
  LocalDate last=LocalDate.of(1990,1,1),today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
  Map<String,Long> holdings=new HashMap<>();
  Map<String,Long> boughtToday=new HashMap<>();
  LocalDate currentDate=null;
  long turnover=0;
  long cash=initialCashFen==null?0:initialCashFen;
  int index=0;
  for(Trade t:rows){
   boolean strict=index>=strictFrom;
   index++;
   if(t==null||t.id()==null||!t.id().matches("(SH|SZ)[0-9]{6}")||t.date()==null||t.date().isBefore(last)||t.date().isAfter(today)||
      t.qty()==0||t.price()<=0||t.fee()<0||!noteValid(t.note()))throw invalid();
   if(t.prediction()!=null&&!predictionValid(t.prediction(),true))throw invalid();
   if(strict&&t.qty()>0&&!BoardLotRules.validBuyQty(t.id(),t.qty())){
    if(BoardLotRules.isStarBoard(t.id()))
     throw ruleViolation("科创板买入须为 200 股起步，超出部分按 1 股递增："+t.id()+"，"+t.date()+"，本次 "+t.qty()+" 股");
    throw ruleViolation("买入数量须为 100 股整数倍："+t.id()+"，"+t.date()+"，本次 "+t.qty()+" 股");
   }
   if(currentDate==null||t.date().isAfter(currentDate)){currentDate=t.date();boughtToday.clear();}
   long held=holdings.getOrDefault(t.id(),0L);
   if(t.qty()>0){
    holdings.put(t.id(),held+t.qty());
    boughtToday.merge(t.id(),(long)t.qty(),Long::sum);
   }else{
    long sellQty=-(long)t.qty();
    long bought=boughtToday.getOrDefault(t.id(),0L);
    long sellable=Math.max(0L,held-bought);
    if(strict){
     if(sellQty>sellable)throw ruleViolation("T+1 或可卖数量不足："+t.id()+" 在 "+t.date()+" 可卖 "+sellable+" 股（当日买入的股份不能当日卖出），本次卖出 "+sellQty+" 股");
    }else if(sellQty>held)throw invalid();
    holdings.put(t.id(),held-sellQty);
    if(holdings.get(t.id())<0)throw strict?ruleViolation("卖出数量超过可卖数量："+t.id()+"，"+t.date()):invalid();
   }
   turnover+=Math.abs((long)t.qty()*t.price())+t.fee();
   if(turnover>9007199254740991L)throw invalid();
   if(initialCashFen!=null){
    cash-=(long)t.qty()*t.price();
    cash-=t.fee();
    if(cash<0)throw cashInsufficient(index,t,initialCashFen,cash);
   }
   last=t.date();
  }
 }
 static List<Trade> incoming(List<Trade> rows){
  var out=new ArrayList<Trade>();
  for(Trade t:rows){
   if(t==null||t.seq()!=0||t.voided())throw invalid();
   PredictionRef p=t.prediction(), cleaned=null;
   if(p!=null){
    if(!predictionIdValid(p.predictionId())||p.originDate()!=null||p.modelVersionId()!=null||p.recordedAt()!=null||p.predictionCreatedAt()!=null||p.linkKind()!=null)throw invalid();
    cleaned=new PredictionRef(p.predictionId().toLowerCase(Locale.ROOT),null,null,cleanReason(p.reason()),null);
   }
   out.add(new Trade(0,t.id(),t.date(),t.qty(),t.price(),t.fee(),cleanNote(t.note()),false,cleaned));
  }
  return out;
 }
 private static boolean sameData(Trade left,Trade right){
  return Objects.equals(left.id(),right.id())&&Objects.equals(left.date(),right.date())&&left.qty()==right.qty()&&left.price()==right.price()&&left.fee()==right.fee()&&Objects.equals(left.note(),right.note())&&samePrediction(left.prediction(),right.prediction());
 }
 static boolean samePrediction(PredictionRef left,PredictionRef right){
  if(left==null||right==null)return left==null&&right==null;
  return Objects.equals(left.predictionId(),right.predictionId())&&Objects.equals(left.reason(),right.reason());
 }
 @Transactional(rollbackFor=Exception.class)
 public List<Trade> append(Authentication a,Batch b){
  String id=owner(a,true);
  if(b==null||b.requestId()==null||b.rows()==null||b.rows().isEmpty()||b.rows().size()>MAX_TRADES||b.expected()<0)throw invalid();
  var all=tradeRows(id);
  var input=incoming(b.rows());
  String req=b.requestId().toString();
  var prior=db.queryForList("SELECT seq_no FROM simulation_trade WHERE user_id=? AND request_id=? ORDER BY seq_no",Integer.class,id,req);
  if(!prior.isEmpty()){
   if(prior.size()!=input.size()||prior.get(0)!=b.expected()+1)throw conflict();
   for(int i=0;i<input.size();i++){
    int target=prior.get(i);
    var stored=all.stream().filter(t->t.seq()==target).findFirst().orElseThrow(()->conflict());
    if(!sameData(stored,input.get(i)))throw conflict();
   }
   return all;
  }
  if(all.size()!=b.expected()||(!all.isEmpty()&&input.size()!=1))throw conflict();
  if(all.size()+input.size()>MAX_TRADES)throw invalid();
  var effective=new ArrayList<Trade>();
  for(Trade t:all)if(!t.voided())effective.add(t);
  Long initial=initialCash(id);
  validateAppend(effective,input,initial);
  var open=openReservations(id);
  if(open.count()>0){
   for(Trade row:input)if(open.dateLimit()!=null&&row.date().isAfter(open.dateLimit()))
    throw new BusinessException("SIMULATION_ORDER_PENDING","存在未完成模拟委托（日期上限 "+open.dateLimit()+"），请先等待结算或撤销委托后再登记更晚日期的流水",HttpStatus.CONFLICT);
   var combined=new ArrayList<Trade>(effective);
   combined.addAll(input);
   if(initial!=null&&open.frozenCashFen()>0){
    long balance=cashBalance(initial,combined);
    if(balance<open.frozenCashFen())
     throw new BusinessException("SIMULATION_ORDER_CASH_FROZEN","模拟现金不足：扣除未完成买入委托冻结 "+yuan(open.frozenCashFen())+" 元后，可用现金为 "+yuan(balance-open.frozenCashFen())+" 元，请调整交易或先撤销买入委托",HttpStatus.UNPROCESSABLE_ENTITY);
   }
   if(!open.frozenSellQty().isEmpty()){
    var holdings=new HashMap<String,Long>();
    for(Trade row:combined)holdings.merge(row.id(),(long)row.qty(),Long::sum);
    for(var entry:open.frozenSellQty().entrySet()){
     long held=holdings.getOrDefault(entry.getKey(),0L);
     if(held<entry.getValue())
      throw new BusinessException("SIMULATION_ORDER_SHARES_FROZEN","卖出超过未冻结可卖数量："+entry.getKey()+" 已冻结 "+entry.getValue()+" 股（未完成卖出委托），交易后持仓 "+held+" 股",HttpStatus.UNPROCESSABLE_ENTITY);
    }
   }
  }
  if(market!=null)market.validate(input);
  if(input.stream().anyMatch(t->t.prediction()!=null)){
   if(predictions==null)throw SimulationPredictionGate.unavailable();
   input=predictions.attach(id,input);
  }
  int seq=all.size();
  for(var t:input){
   var p=t.prediction();
   db.update("INSERT INTO simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note,prediction_id,prediction_origin_date,prediction_model_version_id,prediction_reason,prediction_recorded_at,prediction_created_at,prediction_link_kind) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
     id,++seq,req,t.id(),t.date(),t.qty(),t.price(),t.fee(),t.note(),
     p==null?null:p.predictionId(),p==null?null:java.sql.Date.valueOf(p.originDate()),p==null?null:p.modelVersionId(),p==null?null:p.reason(),p==null?null:java.sql.Timestamp.from(p.recordedAt()),
     p==null||p.predictionCreatedAt()==null?null:java.sql.Timestamp.from(p.predictionCreatedAt()),p==null?null:p.linkKind());
  }
  return tradeRows(id);
 }
 @Transactional(rollbackFor=Exception.class)
 public List<Trade> voidTrade(Authentication a,UUID requestId,int seq){
  String id=owner(a,true);
  if(requestId==null||seq<1)throw invalid();
  String req=requestId.toString();
  var prior=db.queryForList("SELECT seq_no FROM simulation_trade_void WHERE user_id=? AND request_id=?",Integer.class,id,req);
  if(!prior.isEmpty()){
   if(prior.get(0)!=seq)throw requestConflict();
   return tradeRows(id);
  }
  var all=tradeRows(id);
  var target=all.stream().filter(t->t.seq()==seq).findFirst().orElseThrow(()->voidConflict());
  if(target.voided())throw voidConflict();
  int lastEffective=all.stream().filter(t->!t.voided()).mapToInt(Trade::seq).max().orElse(0);
  if(lastEffective!=seq)throw voidConflict();
  Integer filled=db.queryForObject("SELECT COUNT(*) FROM simulation_order WHERE user_id=? AND filled_trade_seq=? AND status='FILLED'",Integer.class,id,seq);
  if(filled!=null&&filled>0)throw new BusinessException("SIMULATION_ORDER_TRADE","该流水来自模拟委托成交，不能在手工流水中作废",HttpStatus.CONFLICT);
  var remaining=new ArrayList<Trade>();
  for(Trade t:all)if(!t.voided()&&t.seq()!=seq)remaining.add(t);
  var open=openReservations(id);
  if(open.count()>0){
   var initial=initialCash(id);
   if(initial!=null&&open.frozenCashFen()>0&&cashBalance(initial,remaining)<open.frozenCashFen())
    throw new BusinessException("SIMULATION_OPEN_ORDERS","作废后将使可用现金低于未完成买入委托冻结金额，不能作废；请先撤销或等待买入委托结算",HttpStatus.CONFLICT);
   if(!open.frozenSellQty().isEmpty()){
    var holdings=new HashMap<String,Long>();
    for(Trade t:remaining)holdings.merge(t.id(),(long)t.qty(),Long::sum);
    for(var entry:open.frozenSellQty().entrySet())if(holdings.getOrDefault(entry.getKey(),0L)<entry.getValue())
     throw new BusinessException("SIMULATION_OPEN_ORDERS","作废后将使冻结股份不足，不能作废；请先撤销或等待卖出委托结算",HttpStatus.CONFLICT);
   }
  }
  db.update("INSERT INTO simulation_trade_void(user_id,seq_no,request_id,created_at) VALUES(?,?,?,CURRENT_TIMESTAMP(3))",id,seq,req);
  return tradeRows(id);
 }
 private static String sha256(String text){
  try{
   var bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
   var out=new StringBuilder(bytes.length*2);
   for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b));
   return out.toString();
  }catch(Exception error){throw new IllegalStateException("SHA-256 unavailable",error);}
 }
 private static String resetHash(int expectedRows,long expectedAccountRevision){return sha256("reset|"+expectedRows+"|"+expectedAccountRevision);}
 private static String importHash(ImportInput input){return sha256("import|"+input.requestId()+"|"+input.expectedRows()+"|"+input.expectedAccountRevision()+"|"+input.csv());}
 private ArchiveSummary archiveSummary(String id,UUID archiveId){
  return db.query("SELECT archive_id,created_at,initial_cash_fen,trade_count,effective_trade_count FROM simulation_archive WHERE user_id=? AND archive_id=?",(r,n)->new ArchiveSummary(UUID.fromString(r.getString("archive_id")),r.getTimestamp("created_at").toInstant(),nullableLong(r.getObject("initial_cash_fen")),r.getInt("trade_count"),r.getInt("effective_trade_count")),id,archiveId.toString()).stream().findFirst().orElseThrow(()->notFound());
 }
 @Transactional(rollbackFor=Exception.class)
 public ArchiveSummary reset(Authentication a,ResetInput input){
  return reset(a,input,null);
 }
 /**
  * Archives and clears the owner's ledger. The audit row is appended in the
  * same transaction only after every archive/cleanup write has succeeded, so a
  * failed reset never records {@code SIMULATION_LEDGER_RESET}. Trace comes
  * from the request trace header, falling back to the reset requestId.
  */
 @Transactional(rollbackFor=Exception.class)
 public ArchiveSummary reset(Authentication a,ResetInput input,String trace){
  String id=owner(a,true);
  if(input==null||input.requestId()==null||input.expectedRows()<0||input.expectedAccountRevision()<0)throw invalid();
  String req=input.requestId().toString();
  String hash=resetHash(input.expectedRows(),input.expectedAccountRevision());
  var existing=db.query("SELECT archive_id,created_at,initial_cash_fen,trade_count,effective_trade_count,request_hash FROM simulation_archive WHERE user_id=? AND request_id=?",(r,n)->new StoredArchive(new ArchiveSummary(UUID.fromString(r.getString("archive_id")),r.getTimestamp("created_at").toInstant(),nullableLong(r.getObject("initial_cash_fen")),r.getInt("trade_count"),r.getInt("effective_trade_count")),r.getString("request_hash")),id,req).stream().findFirst();
  if(existing.isPresent()){
   if(!existing.get().requestHash().equals(hash))throw requestConflict();
   return existing.get().summary();
  }
  var acct=view(id);
  if(acct.openOrderCount()>0)throw new BusinessException("SIMULATION_OPEN_ORDERS","存在未完成模拟委托，请先撤销未成交委托或等待结算后再归档重置",HttpStatus.CONFLICT);
  if(acct.tradeCount()!=input.expectedRows()||acct.revision()!=input.expectedAccountRevision())throw conflict();
  var all=tradeRows(id);
  Integer orderCount=db.queryForObject("SELECT COUNT(*) FROM simulation_order WHERE user_id=?",Integer.class,id);
  if(all.isEmpty()&&(orderCount==null||orderCount==0))throw ledgerEmpty();
  int effective=(int)all.stream().filter(t->!t.voided()).count();
  String snapshot;
  try{snapshot=JSON.writeValueAsString(all);}catch(Exception error){throw new BusinessException("ARCHIVE_UNAVAILABLE","归档生成失败，请重试",HttpStatus.INTERNAL_SERVER_ERROR);}
  UUID archiveId=UUID.randomUUID();
  db.update("INSERT INTO simulation_archive(archive_id,user_id,request_id,request_hash,initial_cash_fen,trade_count,effective_trade_count,snapshot_json,created_at) VALUES(?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP(3))",archiveId.toString(),id,req,hash,acct.initialCashFen(),all.size(),effective,snapshot);
  db.update("DELETE FROM simulation_trade_void WHERE user_id=?",id);
  db.update("DELETE FROM simulation_trade WHERE user_id=?",id);
  db.update("DELETE FROM simulation_order WHERE user_id=?",id);
  db.update("UPDATE simulation_account SET initial_cash_fen=NULL,revision=revision+1,updated_at=CURRENT_TIMESTAMP(3) WHERE user_id=?",id);
  var ownerId=UUID.fromString(id);
  audit.success(ownerId,ownerId,RESET_AUDIT_ACTION,auditTrace(trace,req),clock.instant());
  return archiveSummary(id,archiveId);
 }
 /** Request trace when it is a safe trace id, otherwise the reset requestId. */
 static String auditTrace(String trace,String requestId){
  return trace!=null&&trace.matches("[A-Za-z0-9_-]{8,64}")?trace:requestId;
 }
 public List<ArchiveSummary> archives(Authentication a){
  String id=owner(a,false);
  return db.query("SELECT archive_id,created_at,initial_cash_fen,trade_count,effective_trade_count FROM simulation_archive WHERE user_id=? ORDER BY created_at DESC,archive_id DESC",(r,n)->new ArchiveSummary(UUID.fromString(r.getString("archive_id")),r.getTimestamp("created_at").toInstant(),nullableLong(r.getObject("initial_cash_fen")),r.getInt("trade_count"),r.getInt("effective_trade_count")),id);
 }
 public ArchiveDetail archive(Authentication a,UUID archiveId){
  String id=owner(a,false);
  if(archiveId==null)throw invalid();
  var row=db.query("SELECT archive_id,created_at,initial_cash_fen,snapshot_json FROM simulation_archive WHERE user_id=? AND archive_id=?",(r,n)->new Object[]{UUID.fromString(r.getString("archive_id")),r.getTimestamp("created_at").toInstant(),nullableLong(r.getObject("initial_cash_fen")),r.getString("snapshot_json")},id,archiveId.toString()).stream().findFirst().orElseThrow(()->notFound());
  try{
   var trades=JSON.readValue((String)row[3],TRADES);
   return new ArchiveDetail((UUID)row[0],(Instant)row[1],(Long)row[2],List.copyOf(trades));
  }catch(Exception error){throw new BusinessException("ARCHIVE_UNAVAILABLE","归档内容暂无法读取",HttpStatus.INTERNAL_SERVER_ERROR);}
 }
 public ImportPreview previewImport(Authentication a,String csv){
  String id=owner(a,false);
  var acct=view(id);
  var errors=new ArrayList<ImportError>();
  List<Trade> rows=List.of();
  if(csv==null||csv.isBlank())errors.add(new ImportError(0,"请输入 CSV 内容"));
  else if(csv.getBytes(StandardCharsets.UTF_8).length>MAX_CSV_BYTES)throw importTooLarge();
  else{
   var parsed=SimulationCsv.parse(csv);
   rows=parsed.rows();
   for(var error:parsed.errors())errors.add(new ImportError(error.line(),error.message()));
   if(acct.tradeCount()>0)errors.add(new ImportError(0,"只有空账本可以导入 CSV；当前账本已有流水"));
   else if(acct.openOrderCount()>0)errors.add(new ImportError(0,"存在未完成模拟委托，暂不能导入 CSV；请先撤销或等待结算"));
   else if(parsed.errors().isEmpty()&&!rows.isEmpty()){
    try{
     validate(rows,acct.initialCashFen());
     if(market!=null)market.validate(rows);
    }catch(BusinessException error){errors.add(new ImportError(0,error.getMessage()));}
   }
  }
  return new ImportPreview(errors.isEmpty(),List.copyOf(errors),rows.size(),acct.tradeCount(),acct.revision(),acct.initialCashFen(),List.copyOf(rows));
 }
 private StoredImport storedImport(String id,String req){
  return db.query("SELECT * FROM simulation_import_operation WHERE user_id=? AND request_id=?",(r,n)->new StoredImport(new ImportReceipt(UUID.fromString(r.getString("request_id")),r.getString("state"),r.getString("message"),r.getLong("expected_account_revision"),r.getLong("account_revision"),nullableLong(r.getObject("initial_cash_fen")),r.getInt("expected_rows"),r.getInt("rows_after"),r.getInt("created_count"),r.getTimestamp("created_at").toInstant()),r.getString("payload_hash")),id,req).stream().findFirst().orElse(null);
 }
 @Transactional(rollbackFor=Exception.class)
 public ImportReceipt importTrades(Authentication a,ImportInput input){
  String id=owner(a,true);
  if(input==null||input.requestId()==null||input.expectedRows()<0||input.expectedAccountRevision()<0||input.csv()==null)throw invalid();
  if(input.csv().getBytes(StandardCharsets.UTF_8).length>MAX_CSV_BYTES)throw importTooLarge();
  String req=input.requestId().toString();
  String hash=importHash(input);
  var prior=storedImport(id,req);
  if(prior!=null){
   if(!prior.payloadHash().equals(hash))throw requestConflict();
   return prior.receipt();
  }
  var acct=view(id);
  if(acct.tradeCount()>0)throw ledgerNotEmpty();
  if(acct.openOrderCount()>0)throw new BusinessException("SIMULATION_OPEN_ORDERS","存在未完成模拟委托，请先撤销未成交委托或等待结算后再导入 CSV",HttpStatus.CONFLICT);
  if(input.expectedRows()!=0||acct.revision()!=input.expectedAccountRevision())throw conflict();
  var parsed=SimulationCsv.parse(input.csv());
  if(!parsed.errors().isEmpty()||parsed.rows().isEmpty()){
   String detail=parsed.errors().isEmpty()?"CSV 没有可导入的流水":parsed.errors().get(0).message();
   throw new BusinessException("SIMULATION_IMPORT_INVALID","CSV 未通过校验："+detail,HttpStatus.UNPROCESSABLE_ENTITY);
  }
  try{validate(parsed.rows(),acct.initialCashFen());}catch(BusinessException error){
   throw new BusinessException("SIMULATION_IMPORT_INVALID","CSV 未通过校验："+error.getMessage(),HttpStatus.UNPROCESSABLE_ENTITY);
  }
  if(market!=null)market.validate(parsed.rows());
  int seq=0;
  for(Trade t:parsed.rows())db.update("INSERT INTO simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note) VALUES(?,?,?,?,?,?,?,?,?)",id,++seq,req,t.id(),t.date(),t.qty(),t.price(),t.fee(),t.note());
  db.update("INSERT INTO simulation_import_operation(user_id,request_id,payload_hash,state,message,expected_account_revision,account_revision,initial_cash_fen,expected_rows,rows_after,created_count,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP(3))",id,req,hash,"IMPORTED","CSV 回导已保存",input.expectedAccountRevision(),acct.revision(),acct.initialCashFen(),0,parsed.rows().size(),parsed.rows().size());
  return storedImport(id,req).receipt();
 }
 public ImportReceipt importOperation(Authentication a,UUID requestId){
  String id=owner(a,false);
  if(requestId==null)throw invalid();
  var stored=storedImport(id,requestId.toString());
  if(stored==null)throw notFound();
  return stored.receipt();
 }
 private record OpenReservations(long frozenCashFen,Map<String,Long> frozenSellQty,int count,LocalDate dateLimit){}
 public Map<String,Long> reservedForSale(java.util.UUID owner){
  return Map.copyOf(openReservations(owner.toString()).frozenSellQty());
 }
 private OpenReservations openReservations(String id){
  long[] frozen={0};int[] count={0};LocalDate[] limit={null};var sells=new HashMap<String,Long>();
  db.query("SELECT instrument_id,side,qty,reserve_cash_fen,submitted_date,target_date FROM simulation_order WHERE user_id=? AND status IN ('PENDING','NEEDS_REVIEW')",rs->{
   count[0]++;
   String instrument=rs.getString("instrument_id");int side=rs.getInt("side");int qty=rs.getInt("qty");
   if(side==1)frozen[0]+=rs.getLong("reserve_cash_fen");else sells.merge(instrument,(long)qty,Long::sum);
   var submitted=rs.getDate("submitted_date").toLocalDate();
   var targetDate=rs.getDate("target_date");
   LocalDate bound=targetDate==null?submitted:targetDate.toLocalDate();
   if(limit[0]==null||bound.isBefore(limit[0]))limit[0]=bound;
  },id);
  return new OpenReservations(frozen[0],sells,count[0],limit[0]);
 }
 private static long cashBalance(long initial,List<Trade> rows){
  long balance=initial;
  for(Trade t:rows){if(t.voided())continue;balance-=(long)t.qty()*t.price();balance-=t.fee();}
  return balance;
 }
}
