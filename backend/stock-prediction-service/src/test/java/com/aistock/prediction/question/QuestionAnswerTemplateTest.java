package com.aistock.prediction.question;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.node.*;
class QuestionAnswerTemplateTest {
 @Test void matchesDefinitionWithSameIndicator(){
  var f=QuestionFacts.build(QuestionSamples.analysis(false),"均线？","test",QuestionSamples.M).values();
  var good=QuestionSamples.raw("INDICATOR","{{QA_MA_DEF}}。{{MA5_STATE}}。","QA_MA_DEF","MA5_STATE");
  assertEquals("ANSWERED",QuestionAnswerTemplate.render(good,f,QuestionSamples.M).status());
  assertThrows(com.aistock.common.BusinessException.class,()->QuestionAnswerTemplate.render(QuestionSamples.raw("INDICATOR","{{QA_MA_DEF}}。{{RSI_STATE}}。","QA_MA_DEF","RSI_STATE"),f,QuestionSamples.M));
 }
 @Test void refusesMissingPredictionAndMalformedScope() throws Exception {
  var f=QuestionFacts.build(QuestionSamples.analysis(false),"预测？","test",QuestionSamples.M).values();
  var scope=QuestionSamples.M.readTree("{\"status\":\"OUT_OF_SCOPE\",\"topic\":\"LIMITATION\",\"paragraphs\":[]}");
  assertEquals("OUT_OF_SCOPE",QuestionAnswerTemplate.render(scope,f,QuestionSamples.M).status());
  assertThrows(com.aistock.common.BusinessException.class,()->QuestionAnswerTemplate.render(QuestionSamples.raw("PREDICTION","{{PRED_TREND}}。","PRED_TREND"),f,QuestionSamples.M));
  ((ObjectNode)scope).put("extra","evil");
  assertThrows(com.aistock.common.BusinessException.class,()->QuestionAnswerTemplate.render(scope,f,QuestionSamples.M));
 }
 @Test void unsafeLiteralAndWrongPredictionTopicAreRejected(){
  var f=QuestionFacts.build(QuestionSamples.analysis(true),"风险？","test",QuestionSamples.M).values();
  for(String literal:new String[]{"价格99元","已经金叉","<img>","保证收益"})
   assertThrows(com.aistock.common.BusinessException.class,()->QuestionAnswerTemplate.render(QuestionSamples.raw("RISK",literal+"{{BASIS_LIMIT}}。","BASIS_LIMIT"),f,QuestionSamples.M));
  assertThrows(com.aistock.common.BusinessException.class,()->QuestionAnswerTemplate.render(QuestionSamples.raw("RISK","{{PRED_P1}}。","PRED_P1"),f,QuestionSamples.M));
 }
 @Test void allowsConciseTargetedAnswerWithoutRepeatedDisclaimers(){
  var s=QuestionSamples.analysis(true);
  var cf=(ObjectNode)s.path("context").path("facts");
  cf.put("MA5","25.60元").put("MA10","25.40元").put("MA20","25.10元").put("DIF","0.12").put("DEA","0.08").put("MACD","0.08").put("RSI14","62.35");
  var f=QuestionFacts.build(s,"均线怎么样？","test",QuestionSamples.M).values();
  var raw=QuestionSamples.M.createObjectNode().put("status","ANSWERED").put("topic","INDICATOR");
  var a=raw.putArray("paragraphs");
  QuestionSamples.part(a,"overview","截至{{AS_OF}}：{{QA_MA_DEF}}。","AS_OF","QA_MA_DEF");
  QuestionSamples.part(a,"readout","{{MA_ALIGNMENT}}。{{CLOSE_VS_MA5}}。","MA_ALIGNMENT","CLOSE_VS_MA5");
  QuestionSamples.part(a,"risk","数据限制：{{FRESHNESS_LIMIT}}。","FRESHNESS_LIMIT");
  assertEquals("ANSWERED",QuestionAnswerTemplate.render(raw,f,QuestionSamples.M).status());
 }
}
