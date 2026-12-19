package com.aistock.notification.alert;
import com.aistock.common.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import jakarta.annotation.PreDestroy;

@RestController
@RequestMapping("/api/v1/alerts/technical")
public class TechnicalSignals {
 private final JdbcTemplate db;
 private final AlertRemoteHttp http;
 private final TransactionTemplate tx;
 private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
 private final java.util.concurrent.atomic.AtomicBoolean active=new java.util.concurrent.atomic.AtomicBoolean();
 private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
 private final TechnicalMail mail;
 private final int maxSubscriptions;
 public TechnicalSignals(TechnicalMail mail,JdbcTemplate db,AlertRemoteHttp http,org.springframework.transaction.PlatformTransactionManager manager){
  this(mail,db,http,manager,24);
 }
 @org.springframework.beans.factory.annotation.Autowired
 public TechnicalSignals(TechnicalMail mail,JdbcTemplate db,AlertRemoteHttp http,org.springframework.transaction.PlatformTransactionManager manager,
   @org.springframework.beans.factory.annotation.Value("${aistock.alerts.max-technical-subscriptions:24}")int maxSubscriptions){
  this.mail=mail;this.db=db;this.http=http;tx=new TransactionTemplate(manager);
  if(maxSubscriptions<1||maxSubscriptions>50)throw new IllegalArgumentException("aistock.alerts.max-technical-subscriptions must be in 1..50");
  this.maxSubscriptions=maxSubscriptions;
 }
 public record Change(String id,Boolean enabled,Boolean email){}
 record Sub(String owner,String stock,String revision,LocalDate since){}
 @GetMapping public ApiResponse<?> list(@RequestAttribute(NotificationSecurityFilter.OWNER)UUID owner){
  var subs=db.queryForList("SELECT stock,mail_since,checked_at,trade_day,result_code FROM technical_subscription WHERE owner_id=? ORDER BY stock",owner.toString());
  var hits=db.queryForList("SELECT stock,trade_day,result_code,mail_state FROM technical_signal WHERE owner_id=? ORDER BY trade_day DESC,stock LIMIT 30",owner.toString());
  return ApiResponse.success(Map.of("subscriptions",subs,"signals",hits,"mailReady",mail.ready(),"mailOpted",mail.opted(owner),"maxSubscriptions",maxSubscriptions),TraceIds.normalize(null));
 }
 @PostMapping public ApiResponse<?> change(@RequestAttribute(NotificationSecurityFilter.OWNER)UUID owner,@RequestBody Change change){
  if(change.id()==null||!change.id().matches("(SH|SZ)[0-9]{6}")||change.enabled()==null)throw AlertRemoteHttp.invalid();
  String user=owner.toString();
  if(change.email()!=null){
   if(!change.enabled())throw AlertRemoteHttp.invalid();
   mail.change(owner,change.id(),change.email());return list(owner);
  }
  if(change.enabled()){
   var data=read(change.id());
   if(data.path("version").asText().isBlank())throw AlertRemoteHttp.invalid();
  }
  tx.executeWithoutResult(status->{
   if(!change.enabled()){
    db.update("DELETE FROM technical_subscription WHERE owner_id=? AND stock=?",user,change.id());
    return;
   }
   var stocks=db.queryForList("SELECT stock FROM technical_subscription WHERE owner_id=? FOR UPDATE",String.class,user);
   if(stocks.contains(change.id()))return;
   if(stocks.size()>=maxSubscriptions)throw new BusinessException("VALIDATION_FAILED","最多跟踪 "+maxSubscriptions+" 只股票",HttpStatus.BAD_REQUEST);
   db.update("INSERT INTO technical_subscription(owner_id,stock,revision,since_day,result_code) VALUES(?,?,?,?,'WAITING')",user,change.id(),UUID.randomUUID().toString(),LocalDate.now(ZONE));
  });
  return list(owner);
 }
 private JsonNode read(String id){
  var data=http.get("stock-market-service","/internal/v1/market/technical-window/"+id);
  if(!id.equals(data.path("id").asText()))throw AlertRemoteHttp.invalid();
  return data;
 }
 static final int WINDOW=21;
 static String evaluate(JsonNode bars){
  if(bars==null||!bars.isArray()||bars.size()!=WINDOW)return "INCOMPLETE";
  var volume=new BigDecimal[WINDOW];
  var close=new BigDecimal[WINDOW];
  var high=new BigDecimal[WINDOW];
  var low=new BigDecimal[WINDOW];
  var ma5=new BigDecimal[WINDOW];
  var ma20=new BigDecimal[WINDOW];
  for(int i=0;i<WINDOW;i++){
   var bar=bars.get(i);
   if(bar==null||!bar.isObject()||bar.path("tradeStatus").asInt()!=1)return "INCOMPLETE";
   var volumeText=bar.path("volumeShares").asText();
   if(!volumeText.matches("[0-9]+"))return "INCOMPLETE";
   volume[i]=new BigDecimal(volumeText);
   if(volume[i].signum()<=0)return "INCOMPLETE";
   close[i]=positive(bar,"close");
   high[i]=positive(bar,"high");
   low[i]=positive(bar,"low");
   if(close[i]==null||high[i]==null||low[i]==null)return "INCOMPLETE";
   if(i>=19){
    ma5[i]=positive(bar,"ma5");
    ma20[i]=positive(bar,"ma20");
    if(ma5[i]==null||ma20[i]==null)return "INCOMPLETE";
   }
  }
  var signals=new ArrayList<String>();
  int side19=ma5[19].compareTo(ma20[19]);
  int side20=ma5[20].compareTo(ma20[20]);
  if(side19<=0&&side20>0)signals.add("UP");
  else if(side19>=0&&side20<0)signals.add("DOWN");
  BigDecimal previousFive=BigDecimal.ZERO;
  for(int i=15;i<20;i++)previousFive=previousFive.add(volume[i]);
  if(volume[20].multiply(BigDecimal.valueOf(5)).compareTo(previousFive.multiply(BigDecimal.valueOf(2)))>=0)signals.add("VOLUME");
  boolean rising=close[17].compareTo(close[16])>0&&close[18].compareTo(close[17])>0&&
   close[19].compareTo(close[18])>0&&close[20].compareTo(close[19])>0;
  boolean falling=close[17].compareTo(close[16])<0&&close[18].compareTo(close[17])<0&&
   close[19].compareTo(close[18])<0&&close[20].compareTo(close[19])<0;
  if(rising)signals.add("RISE3");
  else if(falling)signals.add("FALL3");
  BigDecimal highest=high[0],lowest=low[0];
  for(int i=1;i<20;i++){
   if(high[i].compareTo(highest)>0)highest=high[i];
   if(low[i].compareTo(lowest)<0)lowest=low[i];
  }
  if(close[20].compareTo(highest)>0)signals.add("BRKUP");
  else if(close[20].compareTo(lowest)<0)signals.add("BRKDOWN");
  return signals.isEmpty()?"NONE":String.join("_",signals);
 }
 private static BigDecimal positive(JsonNode bar,String field){
  var node=bar.get(field);
  if(node==null||node.isNull())return null;
  var text=node.asText();
  if(!text.matches("[0-9]+(\\.[0-9]+)?"))return null;
  var value=new BigDecimal(text);
  return value.signum()>0?value:null;
 }
 static boolean signal(String code){
  return code!=null&&!Set.of("NONE","INCOMPLETE","WAITING","FAILED").contains(code);
 }
 @Scheduled(fixedDelay=60000,initialDelay=15000)
 public void scan(){
  if(!active.compareAndSet(false,true))return;
  worker.execute(()->{
   try{
    try{mail.tick();}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(TechnicalSignals.class).warn("Technical mail scan unavailable");}
    var rows=db.query("SELECT owner_id,stock,revision,since_day FROM technical_subscription WHERE checked_at IS NULL OR checked_at<UTC_TIMESTAMP()-INTERVAL 15 MINUTE ORDER BY checked_at,stock LIMIT 50",
     (r,n)->new Sub(r.getString(1),r.getString(2),r.getString(3),r.getDate(4).toLocalDate()));
    Map<String,JsonNode> cache=new HashMap<>();
    for(var s:rows){
     if(Thread.currentThread().isInterrupted())break;
     try{
      var data=cache.computeIfAbsent(s.stock(),this::read);
      var bars=data.path("bars");
      var result=evaluate(bars);
      LocalDate date=bars.size()==WINDOW?LocalDate.parse(bars.get(WINDOW-1).path("date").asText()):null;
      if(date!=null&&date.isAfter(LocalDate.now(ZONE)))throw AlertRemoteHttp.invalid();
      tx.executeWithoutResult(st->{
       String code=date!=null&&!date.isAfter(s.since())?"WAITING":result;
       int changed=db.update("UPDATE technical_subscription SET checked_at=UTC_TIMESTAMP(3),trade_day=?,result_code=? WHERE owner_id=? AND stock=? AND revision=?",date,code,s.owner(),s.stock(),s.revision());
       if(changed==1&&signal(code))
        mail.record(s.owner(),s.stock(),date,code,data.path("version").asText(),s.revision());
      });
     }catch(RuntimeException e){
      db.update("UPDATE technical_subscription SET checked_at=UTC_TIMESTAMP(3),result_code='FAILED' WHERE owner_id=? AND stock=? AND revision=?",s.owner(),s.stock(),s.revision());
     }
    }
   }finally{active.set(false);}
  });
 }
 @PreDestroy void stop(){worker.shutdownNow();}
}
