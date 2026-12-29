package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.PersonalStorage.PredictionRef;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import feign.FeignException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 模拟流水关联预测时的服务端核验；只读调用预测服务内部接口，失败关闭。 */
@Component
public class SimulationPredictionGate {
 public static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
 public static final String LINK_BASIS="BASIS";
 public static final String LINK_UNCERTAIN="UNCERTAIN";
 public static final String LINK_POST_HOC="POST_HOC";
 private static final String UUID_PATTERN="[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}";
 private final PredictionReferenceClient predictions;
 private final String token;
 private final Clock clock;
 @Autowired public SimulationPredictionGate(PredictionReferenceClient predictions,@Value("${aistock.internal.token:}")String token){
  this.predictions=predictions;this.token=token;this.clock=Clock.systemUTC();
 }
 SimulationPredictionGate(PredictionReferenceClient predictions,String token,Clock clock){
  this.predictions=predictions;this.token=token;this.clock=clock;
 }
 public record Resolved(String predictionId,LocalDate originDate,String modelVersionId,String modelArtifactId,List<PredictionReferenceClient.Point> points,Instant recordedAt,Instant predictionCreatedAt,String linkKind){
  public Resolved(String predictionId,LocalDate originDate,String modelVersionId,String modelArtifactId,List<PredictionReferenceClient.Point> points,Instant recordedAt){
   this(predictionId,originDate,modelVersionId,modelArtifactId,points,recordedAt,null,null);
  }
 }
 /** 校验并返回可写入账本的规范行；不修改预测服务数据。 */
 public List<Trade> attach(String userId,List<Trade> input){
  if(input==null||input.isEmpty())return input==null?List.of():input;
  boolean linked=input.stream().anyMatch(t->t.prediction()!=null);
  if(!linked)return input;
  if(token==null||token.isBlank())throw unavailable();
  Instant recordedAt=clock.instant();
  var fetched=new HashMap<String,PredictionReferenceClient.Reference>();
  var out=new ArrayList<Trade>(input.size());
  for(Trade trade:input){
   var ref=trade.prediction();
   if(ref==null){out.add(trade);continue;}
   String id=ref.predictionId();
   var reference=fetched.get(id);
   if(reference==null){
    reference=fetch(userId,id);
    fetched.put(id,reference);
   }
   var verified=rules(trade,id,reference,recordedAt);
   out.add(new Trade(trade.seq(),trade.id(),trade.date(),trade.qty(),trade.price(),trade.fee(),trade.note(),trade.voided(),
     new PredictionRef(verified.predictionId(),verified.originDate(),verified.modelVersionId(),ref.reason(),verified.recordedAt(),verified.predictionCreatedAt(),verified.linkKind())));
  }
  return out;
 }
 /** 复盘补链/更正关联专用：允许关联同股交易后才生成的预测，但服务端客观标注为 BASIS / UNCERTAIN / POST_HOC。 */
 public Resolved resolveForReviewLink(String userId,String tradeInstrumentId,LocalDate tradeDate,Instant orderCreatedAt,String predictionId){
  if(token==null||token.isBlank())throw unavailable();
  if(predictionId==null||!predictionId.matches(UUID_PATTERN))throw invalid();
  String normalizedId=predictionId.toLowerCase(Locale.ROOT);
  var reference=fetch(userId,normalizedId);
  return reviewRules(tradeInstrumentId,tradeDate,orderCreatedAt,normalizedId,reference,clock.instant());
 }
 /** 模拟委托下单时关联预测：必须为已成功、未隐藏、同股且在下单前已生成。 */
 public Resolved resolveForOrder(String userId,String orderInstrumentId,String predictionId,Instant orderCreatedAt){
  if(token==null||token.isBlank())throw unavailable();
  if(predictionId==null||!predictionId.matches(UUID_PATTERN))throw invalid();
  String normalizedId=predictionId.toLowerCase(Locale.ROOT);
  var reference=fetch(userId,normalizedId);
  Instant created=baseChecks(orderInstrumentId,normalizedId,reference);
  if(created.isAfter(orderCreatedAt)){
   throw timeViolation("预测生成时间 "+created.atZone(ZONE).toLocalDate(),orderCreatedAt.atZone(ZONE).toLocalDate().toString());
  }
  LocalDate origin=parseDate(reference.originDate());
  return new Resolved(reference.predictionId().toLowerCase(Locale.ROOT),origin,reference.modelId(),reference.modelArtifactId(),List.copyOf(reference.points()),orderCreatedAt,created,LINK_BASIS);
 }
 static Resolved reviewRules(String tradeInstrumentId,LocalDate tradeDate,Instant orderCreatedAt,String requestedId,PredictionReferenceClient.Reference ref,Instant recordedAt){
  Instant created=baseChecks(tradeInstrumentId,requestedId,ref);
  LocalDate origin=parseDate(ref.originDate());
  String linkKind=classifyLinkKind(created,origin,tradeDate,orderCreatedAt);
  return new Resolved(ref.predictionId().toLowerCase(Locale.ROOT),origin,ref.modelId(),ref.modelArtifactId(),List.copyOf(ref.points()),recordedAt,created,linkKind);
 }
 static String classifyLinkKind(Instant predictionCreatedAt,LocalDate originDate,LocalDate tradeDate,Instant orderCreatedAt){
  if(orderCreatedAt!=null){
   if(!predictionCreatedAt.isAfter(orderCreatedAt)&&!originDate.isAfter(tradeDate))return LINK_BASIS;
   return LINK_POST_HOC;
  }
  LocalDate createdDate=predictionCreatedAt.atZone(ZONE).toLocalDate();
  if(createdDate.isAfter(tradeDate)||originDate.isAfter(tradeDate))return LINK_POST_HOC;
  if(createdDate.isBefore(tradeDate))return LINK_BASIS;
  return LINK_UNCERTAIN;
 }
 private static Instant baseChecks(String instrumentId,String requestedId,PredictionReferenceClient.Reference ref){
  if(instrumentId==null||ref==null||requestedId==null||ref.predictionId()==null||!requestedId.equalsIgnoreCase(ref.predictionId()))throw unavailable();
  if(!"SUCCEEDED".equals(ref.state()))throw incomplete("该预测尚未成功完成，不能关联模拟交易");
  if(ref.hidden())throw hidden();
  if(ref.instrumentId()==null||!ref.instrumentId().equals(instrumentId))throw mismatch(ref.instrumentId(),instrumentId);
  Instant created=parseInstant(ref.createdAt());
  if(created==null)throw unavailable();
  LocalDate origin=parseDate(ref.originDate());
  if(origin==null||ref.points()==null||!validPoints(ref.points()))throw incomplete("该预测缺少原点或逐日参考价格，不能关联模拟交易");
  if(ref.modelId()==null||!ref.modelId().matches(UUID_PATTERN))throw unavailable();
  return created;
 }
 private PredictionReferenceClient.Reference fetch(String userId,String predictionId){
  try{
   var reply=predictions.reference(predictionId,userId,token);
   if(reply==null)throw unavailable();
   if("RESOURCE_NOT_FOUND".equals(reply.code()))throw invalid();
   if(!"OK".equals(reply.code())||reply.data()==null)throw unavailable();
   return reply.data();
  }catch(BusinessException error){throw error;}
  catch(FeignException error){
   if(error.status()==404)throw invalid();
   throw unavailable();
  }catch(RuntimeException error){throw unavailable();}
 }
 /** 纯规则核验：归属已由预测服务按 userId 过滤，这里检查状态、隐藏、股票、时间与快照完整性。 */
 static Resolved rules(Trade trade,String requestedId,PredictionReferenceClient.Reference ref,Instant recordedAt){
  if(trade==null||ref==null||requestedId==null||ref.predictionId()==null||!requestedId.equalsIgnoreCase(ref.predictionId()))throw unavailable();
  if(!"SUCCEEDED".equals(ref.state()))throw incomplete("该预测尚未成功完成，不能关联模拟交易");
  if(ref.hidden())throw hidden();
  if(ref.instrumentId()==null||!ref.instrumentId().equals(trade.id()))throw mismatch(ref.instrumentId(),trade.id());
  Instant created=parseInstant(ref.createdAt());
  if(created==null)throw unavailable();
  LocalDate createdDate=created.atZone(ZONE).toLocalDate();
  if(createdDate.isAfter(trade.date()))throw timeViolation("预测生成日期 "+createdDate,b(trade));
  LocalDate origin=parseDate(ref.originDate());
  if(origin==null||ref.points()==null||!validPoints(ref.points()))throw incomplete("该预测缺少原点或逐日参考价格，不能关联模拟交易");
  if(origin.isAfter(trade.date()))throw timeViolation("预测原点日 "+origin,b(trade));
  if(ref.modelId()==null||!ref.modelId().matches(UUID_PATTERN))throw unavailable();
  String linkKind=classifyLinkKind(created,origin,trade.date(),null);
  return new Resolved(ref.predictionId().toLowerCase(Locale.ROOT),origin,ref.modelId(),ref.modelArtifactId(),List.copyOf(ref.points()),recordedAt,created,linkKind);
 }
 private static boolean validPoints(List<PredictionReferenceClient.Point> points){
  if(points.size()!=5)return false;
  var steps=new HashSet<Integer>();
  for(var point:points){
   if(point==null||point.step()<1||point.step()>5||!steps.add(point.step()))return false;
   if(parseDate(point.targetDate())==null)return false;
   var price=point.referencePrice();
   if(price==null||!price.matches("[0-9]+(\\.[0-9]+)?"))return false;
   try{if(new BigDecimal(price).signum()<=0)return false;}catch(NumberFormatException error){return false;}
  }
  return true;
 }
 private static Instant parseInstant(String value){try{return value==null?null:Instant.parse(value);}catch(DateTimeParseException error){return null;}}
 private static LocalDate parseDate(String value){try{return value==null?null:LocalDate.parse(value);}catch(DateTimeParseException error){return null;}}
 private static String b(Trade trade){return trade.date().toString();}
 static BusinessException invalid(){return new BusinessException("SIMULATION_PREDICTION_INVALID","预测记录不存在或不属于当前账号",HttpStatus.UNPROCESSABLE_ENTITY);}
 static BusinessException incomplete(String detail){return new BusinessException("SIMULATION_PREDICTION_INCOMPLETE",detail,HttpStatus.UNPROCESSABLE_ENTITY);}
 static BusinessException hidden(){return new BusinessException("SIMULATION_PREDICTION_HIDDEN","该预测记录已隐藏，不能关联到模拟交易",HttpStatus.UNPROCESSABLE_ENTITY);}
 static BusinessException mismatch(String predicted,String traded){return new BusinessException("SIMULATION_PREDICTION_INSTRUMENT_MISMATCH","预测股票 "+predicted+" 与模拟成交股票 "+traded+" 不一致",HttpStatus.UNPROCESSABLE_ENTITY);}
 static BusinessException timeViolation(String detail,String tradedDate){return new BusinessException("SIMULATION_PREDICTION_TIME_VIOLATION",detail+" 晚于模拟成交日期 "+tradedDate+"，不能用之后才生成的预测解释该笔模拟交易",HttpStatus.UNPROCESSABLE_ENTITY);}
 public static BusinessException unavailable(){return new BusinessException("PREDICTION_SERVICE_UNAVAILABLE","预测校验暂不可用，模拟交易未保存，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);}
}
