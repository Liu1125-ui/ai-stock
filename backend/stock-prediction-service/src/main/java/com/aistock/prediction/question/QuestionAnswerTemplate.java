package com.aistock.prediction.question;
import com.aistock.common.BusinessException;
import com.aistock.prediction.explanation.ExplanationTemplate;
import com.fasterxml.jackson.databind.*;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.regex.Pattern;
public final class QuestionAnswerTemplate {
 private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(QuestionAnswerTemplate.class);
 private static final Pattern BANNED_PLAIN=Pattern.compile("金叉|死叉|突破|跌破|穿越|实时|即时");
 private static final Set<String> MA_FACTS=Set.of("MA5_STATE","MA10_STATE","MA20_STATE","MA_ALIGNMENT","MA_SPREAD_MA5_MA20","CLOSE_VS_MA5","CLOSE_VS_MA20");
 private static final Set<String> MACD_FACTS=Set.of("MACD_STATE","MACD_SUMMARY");
 private static final Set<String> RSI_FACTS=Set.of("RSI_STATE","RSI_ZONE_DETAIL");
 public record Answer(String status,String topic,JsonNode paragraphs){}
 private QuestionAnswerTemplate(){}
 static Answer indicatorFallback(String question,Map<String,String> facts,ObjectMapper mapper){
  if(!Set.of("MA、MACD、RSI分别说明什么？","MA、MACD、RSI分别说明什么?").contains(question))return null;
  var raw=mapper.createObjectNode().put("status","ANSWERED").put("topic","INDICATOR");
  var paragraphs=raw.putArray("paragraphs");
  paragraphs.add(mapper.valueToTree(Map.of("kind","overview","template",
      "以下说明由系统根据{{AS_OF}}的已保存分析生成。{{QA_MA_DEF}}。{{QA_MACD_DEF}}。{{QA_RSI_DEF}}。",
      "refs",List.of("AS_OF","QA_MA_DEF","QA_MACD_DEF","QA_RSI_DEF"))));
  String ma=facts.containsKey("MA_ALIGNMENT")?"MA_ALIGNMENT":"MA5_STATE";
  String macd=facts.containsKey("MACD_SUMMARY")?"MACD_SUMMARY":"MACD_STATE";
  String rsi=facts.containsKey("RSI_ZONE_DETAIL")?"RSI_ZONE_DETAIL":"RSI_STATE";
  paragraphs.add(mapper.valueToTree(Map.of("kind","readout","template",
      "均线：{{"+ma+"}}。MACD：{{"+macd+"}}。RSI：{{"+rsi+"}}。",
      "refs",List.of(ma,macd,rsi))));
  paragraphs.add(mapper.valueToTree(Map.of("kind","risk","template",
      "解读范围：{{FRESHNESS_LIMIT}}。","refs",List.of("FRESHNESS_LIMIT"))));
  return render(raw,facts,mapper);
 }
 public static Answer render(JsonNode raw,Map<String,String> facts,ObjectMapper m){
  if(raw==null||!raw.isObject()||raw.size()!=3||!raw.path("status").isTextual()||!raw.path("topic").isTextual()||!raw.path("paragraphs").isArray())throw invalid("ROOT_SCHEMA");
  String status=raw.path("status").asText(),topic=raw.path("topic").asText();
  if(!Set.of("ANSWERED","OUT_OF_SCOPE").contains(status)||!Set.of("INDICATOR","PREDICTION","VERIFICATION","RISK","LIMITATION").contains(topic))throw invalid("STATUS_OR_TOPIC");
  if(status.equals("OUT_OF_SCOPE")){
   if(!topic.equals("LIMITATION")||!raw.path("paragraphs").isEmpty())throw invalid("OUT_OF_SCOPE_SHAPE");
   return new Answer(status,topic,m.createArrayNode());
  }
  if(Set.of("PREDICTION","VERIFICATION").contains(topic)&&!facts.containsKey("PRED_ORIGIN_DATE"))throw invalid("PRED_TOPIC_NO_PREDICTION");
  var wrapped=m.createObjectNode();wrapped.set("paragraphs",raw.path("paragraphs"));
  var paragraphs=ExplanationTemplate.render(wrapped,facts,m);
  var refs=new HashSet<String>();
  for(var p:raw.path("paragraphs")){
   String plain=p.path("template").asText().replaceAll("\\{\\{[A-Z][A-Z0-9_]{0,31}\\}\\}","");
   if(BANNED_PLAIN.matcher(plain).find())throw invalid("BANNED_PLAIN_TERM");
   p.path("refs").forEach(r->refs.add(r.asText()));
  }
  if(!refs.contains("AS_OF"))throw invalid("MISSING_AS_OF");
  if(topic.equals("INDICATOR")&&!(
   (refs.contains("QA_MA_DEF")&&!Collections.disjoint(refs,MA_FACTS))
   ||(refs.contains("QA_MACD_DEF")&&!Collections.disjoint(refs,MACD_FACTS))
   ||(refs.contains("QA_RSI_DEF")&&!Collections.disjoint(refs,RSI_FACTS))))throw invalid("INDICATOR_DEF_MISSING");
  if(topic.equals("PREDICTION")&&!refs.containsAll(Set.of("PRED_ORIGIN_DATE","PRED_TREND","PRED_RELATIVE_ORIGIN")))throw invalid("PREDICTION_REFS_MISSING");
  if(topic.equals("VERIFICATION")&&!refs.contains("PRED_VERIFICATION"))throw invalid("VERIFICATION_REF_MISSING");
  if(refs.stream().anyMatch(k->k.startsWith("PRED_"))&&!refs.containsAll(Set.of("PRED_ORIGIN_DATE","PRED_VERIFICATION")))throw invalid("PRED_PAIR_MISSING");
  for(int i=1;i<=5;i++)if(refs.contains("PRED_P"+i)&&!refs.contains("PRED_D"+i))throw invalid("PRED_PRICE_DATE_MISSING");
  return new Answer(status,topic,paragraphs);
 }
 private static BusinessException invalid(String rule){LOG.warn("Question answer rejected rule={}",rule);return new BusinessException("AI_OUTPUT_INVALID","回答未通过依据核验，原分析保留",HttpStatus.UNPROCESSABLE_ENTITY);}
}
