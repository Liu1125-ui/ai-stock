package com.aistock.prediction.question;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;import com.fasterxml.jackson.databind.node.*;
class QuestionFactsTest {
 @Test void frozenSourceWhitelistAndQuestionHash(){var s=QuestionSamples.analysis(false);String before=s.toString();((ObjectNode)s.path("context").path("facts")).put("EMAIL","private").put("QA_MA_DEF","evil");before=s.toString();var a=QuestionFacts.build(s,"均线？","test",QuestionSamples.M);assertEquals(before,s.toString());assertFalse(a.values().containsKey("EMAIL"));assertFalse(a.values().containsKey("PRED_VERIFICATION"));assertNotEquals("evil",a.values().get("QA_MA_DEF"));assertNotEquals(a.hash(),QuestionFacts.build(s,"风险？","test",QuestionSamples.M).hash());assertNotEquals(a.hash(),QuestionFacts.build(s,"均线？","other",QuestionSamples.M).hash());s.put("analysisId","44444444-4444-4444-8444-444444444444");assertNotEquals(a.hash(),QuestionFacts.build(s,"均线？","test",QuestionSamples.M).hash());}
 @Test void predictionEvidenceRemainsSaved(){var s=QuestionSamples.analysis(true);var f=QuestionFacts.build(s,"验证？","test",QuestionSamples.M);assertEquals("尚无有效样本，不能评价准确性",f.values().get("PRED_VERIFICATION"));assertTrue(f.context().path("sourceContext").path("prediction").path("verificationVersionId").isNull());((ObjectNode)s.path("context")).put("priceBasis","FAKE");assertThrows(com.aistock.common.BusinessException.class,()->QuestionFacts.build(s,"验证？","test",QuestionSamples.M));}
 @Test void derivesTargetedTechnicalAndPredictionFactsSafely(){
  var s=QuestionSamples.analysis(true);
  var cf=(ObjectNode)s.path("context").path("facts");
  cf.put("MA5","25.60元").put("MA10","25.40元").put("MA20","25.10元").put("DIF","0.12").put("DEA","0.08").put("MACD","0.08").put("RSI14","62.35")
   .put("PRED_ORIGIN_CLOSE","25.86").put("PRED_P1","25.80").put("PRED_P2","25.70").put("PRED_P3","25.90").put("PRED_P4","26.00").put("PRED_P5","25.95");
  var v=QuestionFacts.build(s,"细节？","test",QuestionSamples.M).values();
  assertTrue(v.get("MA_ALIGNMENT").contains("多头排列"));
  assertTrue(v.get("CLOSE_VS_MA5").contains("高于MA5"));
  assertTrue(v.get("MACD_SUMMARY").contains("红柱"));
  assertTrue(v.get("RSI_ZONE_DETAIL").contains("偏强中性区"));
  cf.put("DIF","0.123456789012").put("DEA","-0.080012345678");
  var rounded=QuestionFacts.build(s,"MACD?","test",QuestionSamples.M).values().get("MACD_SUMMARY");
  assertTrue(rounded.contains("DIF（0.1235）"),rounded);
  assertTrue(rounded.contains("DEA（-0.08）"),rounded);
  cf.put("DIF","0.12").put("DEA","0.08");
  assertTrue(v.get("PRED_PEAK_DAY").contains("第4日"));
  assertTrue(v.get("PRED_TROUGH_DAY").contains("第2日"));
  assertTrue(v.get("PRED_END_VS_ORIGIN").contains("第5日"));
  assertTrue(v.get("PRED_PATH_SHAPE").contains("先抑后扬"));
  cf.put("MA5","指标样本不足").put("RSI14","指标样本不足").put("DIF","指标样本不足");
  var missing=QuestionFacts.build(s,"细节？","test",QuestionSamples.M).values();
  assertFalse(missing.containsKey("MA_ALIGNMENT"));
  assertFalse(missing.containsKey("CLOSE_VS_MA5"));
  assertFalse(missing.containsKey("MACD_SUMMARY"));
  assertFalse(missing.containsKey("RSI_ZONE_DETAIL"));
 }
}
