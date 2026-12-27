package com.aistock.prediction.question;
import com.aistock.common.BusinessException;
import com.aistock.prediction.explanation.ExplanationTemplate;
import com.fasterxml.jackson.databind.*;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.regex.Pattern;
public final class QuestionAnswerTemplate {
 private static final Pattern BANNED_PLAIN=Pattern.compile("金叉|死叉|突破|跌破|穿越|实时|即时");
 private static final Set<String> MA_FACTS=Set.of("MA5_STATE","MA10_STATE","MA20_STATE","MA_ALIGNMENT","MA_SPREAD_MA5_MA20","CLOSE_VS_MA5","CLOSE_VS_MA20");
 private static final Set<String> MACD_FACTS=Set.of("MACD_STATE","MACD_SUMMARY");
 private static final Set<String> RSI_FACTS=Set.of("RSI_STATE","RSI_ZONE_DETAIL");
 public record Answer(String status,String topic,JsonNode paragraphs){}
 private QuestionAnswerTemplate(){}
 public static Answer render(JsonNode raw,Map<String,String> facts,ObjectMapper m){
  if(raw==null||!raw.isObject()||raw.size()!=3||!raw.path("status").isTextual()||!raw.path("topic").isTextual()||!raw.path("paragraphs").isArray())throw invalid();
  String status=raw.path("status").asText(),topic=raw.path("topic").asText();
  if(!Set.of("ANSWERED","OUT_OF_SCOPE").contains(status)||!Set.of("INDICATOR","PREDICTION","VERIFICATION","RISK","LIMITATION").contains(topic))throw invalid();
  if(status.equals("OUT_OF_SCOPE")){
   if(!topic.equals("LIMITATION")||!raw.path("paragraphs").isEmpty())throw invalid();
   return new Answer(status,topic,m.createArrayNode());
  }
  if(Set.of("PREDICTION","VERIFICATION").contains(topic)&&!facts.containsKey("PRED_ORIGIN_DATE"))throw invalid();
  var wrapped=m.createObjectNode();wrapped.set("paragraphs",raw.path("paragraphs"));
  var paragraphs=ExplanationTemplate.render(wrapped,facts,m);
  var refs=new HashSet<String>();
  for(var p:raw.path("paragraphs")){
   String plain=p.path("template").asText().replaceAll("\\{\\{[A-Z][A-Z0-9_]{0,31}\\}\\}","");
   if(BANNED_PLAIN.matcher(plain).find())throw invalid();
   p.path("refs").forEach(r->refs.add(r.asText()));
  }
  if(!refs.contains("AS_OF"))throw invalid();
  if(topic.equals("INDICATOR")&&!(
   (refs.contains("QA_MA_DEF")&&!Collections.disjoint(refs,MA_FACTS))
   ||(refs.contains("QA_MACD_DEF")&&!Collections.disjoint(refs,MACD_FACTS))
   ||(refs.contains("QA_RSI_DEF")&&!Collections.disjoint(refs,RSI_FACTS))))throw invalid();
  if(topic.equals("PREDICTION")&&!refs.containsAll(Set.of("PRED_ORIGIN_DATE","PRED_TREND","PRED_RELATIVE_ORIGIN")))throw invalid();
  if(topic.equals("VERIFICATION")&&!refs.contains("PRED_VERIFICATION"))throw invalid();
  if(refs.stream().anyMatch(k->k.startsWith("PRED_"))&&!refs.containsAll(Set.of("PRED_ORIGIN_DATE","PRED_VERIFICATION")))throw invalid();
  for(int i=1;i<=5;i++)if(refs.contains("PRED_P"+i)&&!refs.contains("PRED_D"+i))throw invalid();
  return new Answer(status,topic,paragraphs);
 }
 private static BusinessException invalid(){return new BusinessException("AI_OUTPUT_INVALID","回答未通过依据核验，原分析保留",HttpStatus.UNPROCESSABLE_ENTITY);}
}
