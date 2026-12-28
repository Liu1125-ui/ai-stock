package com.aistock.prediction.question;
import com.aistock.common.BusinessException;
import com.fasterxml.jackson.databind.*;
import org.springframework.http.HttpStatus;
import java.math.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
public final class QuestionFacts {
 public static final String PROMPT="grounded-stock-question-v3",KNOWLEDGE="qa-knowledge-v2";
 private static final Pattern LEADING_DEC=Pattern.compile("^(-?[0-9]{1,16}(?:\\.[0-9]{1,12})?)");
 private static final BigDecimal HUNDRED=BigDecimal.valueOf(100);
 public record Facts(Map<String,String> values,JsonNode context,String hash){}
 private QuestionFacts(){}
 public static Facts build(JsonNode saved,String question,String model,ObjectMapper m){try{
  String id=saved.path("analysisId").asText();UUID.fromString(id);Instant.parse(saved.path("createdAt").asText());
  String sourceHash=saved.path("contextHash").asText();
  if(!sourceHash.matches("[a-f0-9]{64}")||model==null||model.isBlank())throw invalid();
  var c=saved.path("context");String stock=c.path("instrumentId").asText();
  if(!stock.matches("(SH|SZ)[0-9]{6}")||!"RAW".equals(c.path("priceBasis").asText())||!"tech-v1".equals(c.path("formulaVersion").asText()))throw invalid();
  UUID.fromString(c.path("marketVersionId").asText());
  LocalDate from=LocalDate.parse(c.path("from").asText()),to=LocalDate.parse(c.path("to").asText());
  if(from.isAfter(to))throw invalid();
  var f=new TreeMap<String,String>();
  var allowed=new HashSet<>(List.of("STOCK","RANGE_FROM","RANGE_TO","AS_OF","CLOSE","MA5","MA10","MA20","MA5_STATE","MA10_STATE","MA20_STATE","DIF","DEA","MACD","MACD_STATE","RSI14","RSI_STATE","BASIS_LIMIT","FRESHNESS_LIMIT"));
  boolean pred=c.path("prediction").isObject();
  if(pred){
   UUID.fromString(c.path("prediction").path("predictionId").asText());
   allowed.addAll(List.of("PRED_ORIGIN_DATE","PRED_ORIGIN_CLOSE","PRED_TREND","PRED_RELATIVE_ORIGIN","PRED_VERIFICATION","PRED_LIMIT","PRED_CONTEXT_RELATION","PRED_METRICS"));
   for(int i=1;i<=5;i++){allowed.add("PRED_D"+i);allowed.add("PRED_P"+i);}
  }
  var source=c.path("facts");if(!source.isObject())throw invalid();
  for(String k:allowed){
   var v=source.path(k);if(v.isMissingNode())continue;
   if(!v.isTextual()||v.asText().isBlank()||v.asText().length()>2000)throw invalid();
   f.put(k,v.asText());
  }
  for(String k:List.of("STOCK","AS_OF","CLOSE","MA5_STATE","MACD_STATE","RSI_STATE","BASIS_LIMIT","FRESHNESS_LIMIT"))if(!f.containsKey(k))throw invalid();
  if(!stock.equals(f.get("STOCK")))throw invalid();
  LocalDate date=LocalDate.parse(f.get("AS_OF"));
  if(date.isBefore(from)||date.isAfter(to))throw invalid();
  if(pred){
   for(String k:List.of("PRED_ORIGIN_DATE","PRED_TREND","PRED_RELATIVE_ORIGIN","PRED_VERIFICATION","PRED_LIMIT","PRED_CONTEXT_RELATION"))if(!f.containsKey(k))throw invalid();
   if(!c.path("prediction").path("originDate").asText().equals(f.get("PRED_ORIGIN_DATE")))throw invalid();
   for(int i=1;i<=5;i++){LocalDate.parse(f.get("PRED_D"+i));if(!f.containsKey("PRED_P"+i))throw invalid();}
  }
  f.put("QA_MA_DEF","移动平均线反映选定窗口内收盘价的平均水平；均线位置本身不是交易指令");
  f.put("QA_MACD_DEF","该指标用短期与长期指数移动平均的差及其信号线观察趋势，柱值按系统公式计算；单日位置不能确认交叉事件");
  f.put("QA_RSI_DEF","相对强弱指标根据近期平均涨幅与跌幅衡量强弱，常用区间仅帮助理解，不保证后续表现");
  deriveTechnicalFacts(f);
  if(pred)derivePredictionFacts(f);
  var root=m.createObjectNode().put("sourceAnalysisId",id).put("sourceContextHash",sourceHash).put("sourceCreatedAt",saved.path("createdAt").asText()).put("question",QuestionInput.normalize(question)).put("promptVersion",PROMPT).put("knowledgeVersion",KNOWLEDGE).put("providerModel",model);
  root.set("sourceContext",c.deepCopy());root.set("facts",m.valueToTree(f));
  var sorted=canonical(root,m);
  String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(m.writeValueAsBytes(sorted)));
  return new Facts(Collections.unmodifiableMap(f),sorted,hash);
 }catch(BusinessException x){throw x;}catch(Exception x){throw invalid();}}

 private static void deriveTechnicalFacts(Map<String,String> f){
  BigDecimal close=positiveDecimal(f.get("CLOSE"));
  BigDecimal ma5=positiveDecimal(f.get("MA5"));
  BigDecimal ma10=positiveDecimal(f.get("MA10"));
  BigDecimal ma20=positiveDecimal(f.get("MA20"));
  if(close!=null&&ma5!=null&&ma10!=null&&ma20!=null){
   String align=ma5.compareTo(ma10)>0&&ma10.compareTo(ma20)>0?"短中长期均线呈多头排列（MA5>MA10>MA20）"
    :ma5.compareTo(ma10)<0&&ma10.compareTo(ma20)<0?"短中长期均线呈空头排列（MA5<MA10<MA20）"
    :"短中长期均线交错排列，未形成单一方向排列";
   f.put("MA_ALIGNMENT",align+"，收盘价"+rel(close,ma5)+"MA5且"+rel(close,ma20)+"MA20");
  }
  if(ma5!=null&&ma20!=null)f.put("MA_SPREAD_MA5_MA20","MA5"+rel(ma5,ma20)+"MA20，偏离幅度"+pctDiff(ma5,ma20));
  if(close!=null&&ma5!=null)f.put("CLOSE_VS_MA5","收盘价"+rel(close,ma5)+"MA5，偏离"+pctDiff(close,ma5)+"（差值"+signedYuan(close.subtract(ma5))+"元）");
  if(close!=null&&ma20!=null)f.put("CLOSE_VS_MA20","收盘价"+rel(close,ma20)+"MA20，偏离"+pctDiff(close,ma20)+"（差值"+signedYuan(close.subtract(ma20))+"元）");
  BigDecimal dif=leadingDecimal(f.get("DIF")),dea=leadingDecimal(f.get("DEA")),macd=leadingDecimal(f.get("MACD"));
  if(dif!=null&&dea!=null&&macd!=null){
   String bar=macd.signum()>0?"红柱（正值）":macd.signum()<0?"绿柱（负值）":"零值附近";
   String axis=dif.signum()>0&&dea.signum()>0?"且双线位于零轴上方":dif.signum()<0&&dea.signum()<0?"且双线位于零轴下方":"且双线跨零轴分布";
   f.put("MACD_SUMMARY","DIF（"+fmtNum(dif,4)+"）"+rel(dif,dea)+"DEA（"+fmtNum(dea,4)+"），MACD呈"+bar+axis+"；单日快照不能确认交叉事件");
  }
  BigDecimal rsi=leadingDecimal(f.get("RSI14"));
  if(rsi!=null&&rsi.signum()>=0&&rsi.compareTo(HUNDRED)<=0){
   String zone=rsi.compareTo(BigDecimal.valueOf(70))>=0?"偏高观察区（高于常用参考线70，距70高出"+rsi.subtract(BigDecimal.valueOf(70)).setScale(2,RoundingMode.HALF_UP).toPlainString()+"）"
    :rsi.compareTo(BigDecimal.valueOf(30))<=0?"偏低观察区（低于常用参考线30，距30低出"+BigDecimal.valueOf(30).subtract(rsi).setScale(2,RoundingMode.HALF_UP).toPlainString()+"）"
    :rsi.compareTo(BigDecimal.valueOf(50))>=0?"偏强中性区（50至70之间，距70尚有"+BigDecimal.valueOf(70).subtract(rsi).setScale(2,RoundingMode.HALF_UP).toPlainString()+"）"
    :"偏弱中性区（30至50之间，距30尚有"+rsi.subtract(BigDecimal.valueOf(30)).setScale(2,RoundingMode.HALF_UP).toPlainString()+"）";
   f.put("RSI_ZONE_DETAIL","RSI14当前为"+rsi.setScale(2,RoundingMode.HALF_UP).toPlainString()+"，处于"+zone+"，仅供参考而非交易信号");
  }
 }

 private static void derivePredictionFacts(Map<String,String> f){
  BigDecimal origin=positiveDecimal(f.get("PRED_ORIGIN_CLOSE"));
  BigDecimal[] p=new BigDecimal[5];
  for(int i=0;i<5;i++){p[i]=positiveDecimal(f.get("PRED_P"+(i+1)));if(p[i]==null||origin==null)return;}
  int maxIdx=0,minIdx=0;
  for(int i=1;i<5;i++){
   if(p[i].compareTo(p[maxIdx])>0)maxIdx=i;
   if(p[i].compareTo(p[minIdx])<0)minIdx=i;
  }
  f.put("PRED_PEAK_DAY","五个目标日中最高参考价出现在第"+(maxIdx+1)+"日（"+f.get("PRED_D"+(maxIdx+1))+"，"+p[maxIdx].setScale(2,RoundingMode.HALF_UP).toPlainString()+"元，较原点"+signedPct(p[maxIdx],origin)+"）");
  f.put("PRED_TROUGH_DAY","五个目标日中最低参考价出现在第"+(minIdx+1)+"日（"+f.get("PRED_D"+(minIdx+1))+"，"+p[minIdx].setScale(2,RoundingMode.HALF_UP).toPlainString()+"元，较原点"+signedPct(p[minIdx],origin)+"）");
  f.put("PRED_END_VS_ORIGIN","第5日（"+f.get("PRED_D5")+"）参考价"+p[4].setScale(2,RoundingMode.HALF_UP).toPlainString()+"元，较原点收盘价"+signedPct(p[4],origin)+"（差值"+signedYuan(p[4].subtract(origin))+"元）");
  boolean up=true,down=true;
  for(int i=1;i<5;i++){if(p[i].compareTo(p[i-1])<0)up=false;if(p[i].compareTo(p[i-1])>0)down=false;}
  String shape=p[maxIdx].compareTo(p[minIdx])==0?"五日持平"
   :up?"五日参考价逐日抬升或走平"
   :down?"五日参考价逐日回落或走平"
   :minIdx>0&&minIdx<4&&p[4].compareTo(p[minIdx])>0&&p[0].compareTo(p[minIdx])>0?"先抑后扬"
   :maxIdx>0&&maxIdx<4&&p[4].compareTo(p[maxIdx])<0&&p[0].compareTo(p[maxIdx])<0?"先扬后抑"
   :"五日参考价呈区间波动";
  f.put("PRED_PATH_SHAPE","五日参考路径形态为“"+shape+"”，最高与最低参考价差为"+p[maxIdx].subtract(p[minIdx]).setScale(2,RoundingMode.HALF_UP).toPlainString()+"元");
 }

 private static BigDecimal leadingDecimal(String text){
  if(text==null)return null;
  Matcher m=LEADING_DEC.matcher(text.trim());
  if(!m.find())return null;
  try{return new BigDecimal(m.group(1));}catch(NumberFormatException e){return null;}
 }
 private static BigDecimal positiveDecimal(String text){
  BigDecimal d=leadingDecimal(text);
  return d!=null&&d.signum()>0?d:null;
 }
 private static String fmtNum(BigDecimal v,int scale){
  BigDecimal r=v.setScale(scale,RoundingMode.HALF_UP).stripTrailingZeros();
  return r.signum()==0?"0":r.toPlainString();
 }
 private static String rel(BigDecimal a,BigDecimal b){int c=a.compareTo(b);return c>0?"高于":c<0?"低于":"等于";}
 private static String pctDiff(BigDecimal a,BigDecimal b){
  return a.subtract(b).abs().multiply(HUNDRED).divide(b,2,RoundingMode.HALF_UP).toPlainString()+"%";
 }
 private static String signedPct(BigDecimal a,BigDecimal b){
  BigDecimal v=a.subtract(b).multiply(HUNDRED).divide(b,2,RoundingMode.HALF_UP);
  return (v.signum()>0?"+":"")+v.toPlainString()+"%";
 }
 private static String signedYuan(BigDecimal diff){
  BigDecimal v=diff.setScale(2,RoundingMode.HALF_UP);
  return (v.signum()>0?"+":"")+v.toPlainString();
 }

 static JsonNode canonical(JsonNode n,ObjectMapper m){if(n.isObject()){var o=m.createObjectNode();var keys=new TreeSet<String>();n.fieldNames().forEachRemaining(keys::add);keys.forEach(k->o.set(k,canonical(n.get(k),m)));return o;}if(n.isArray()){var a=m.createArrayNode();n.forEach(v->a.add(canonical(v,m)));return a;}return n.deepCopy();}
 static BusinessException invalid(){return new BusinessException("QUESTION_EVIDENCE_INVALID","所选分析依据不完整，暂不能回答",HttpStatus.UNPROCESSABLE_ENTITY);}
}
