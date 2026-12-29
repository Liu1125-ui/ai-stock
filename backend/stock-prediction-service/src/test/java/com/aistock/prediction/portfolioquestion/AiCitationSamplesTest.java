package com.aistock.prediction.portfolioquestion;

import com.aistock.prediction.analysis.AnalysisFacts;
import com.aistock.prediction.comparisonai.*;
import com.aistock.prediction.explanation.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 生成 I批-12 正常/失败引用样本（仅本地模拟响应，不调用外部服务）。 */
class AiCitationSamplesTest {
 final ObjectMapper M = new ObjectMapper().findAndRegisterModules();

 String code(Runnable r) {
  try { r.run(); return "NONE"; }
  catch (com.aistock.common.BusinessException e) { return e.code(); }
  catch (RuntimeException e) { return "REJECTED"; }
 }

 ObjectNode answer(String topic, String... templates) {
  var n = M.createObjectNode().put("status", "ANSWERED").put("topic", topic);
  var a = n.putArray("paragraphs");
  for (String template : templates) {
   var p = a.addObject().put("template", template);
   var refs = p.putArray("refs");
   var match = java.util.regex.Pattern.compile("\\{\\{([A-Z0-9_]+)\\}\\}").matcher(template);
   var set = new LinkedHashSet<String>();
   while (match.find()) set.add(match.group(1));
   set.forEach(refs::add);
  }
  return n;
 }

 @Test void writesNormalAndFailureCitationSamples() throws Exception {
  var root = M.createObjectNode();
  root.put("note", "由真实校验代码以本地模拟响应生成；未调用任何外部 AI 服务。");
  root.put("generatedAt", Instant.now().toString());

  // 股票分析
  var analysis = root.putObject("stock_analysis");
  var evidence = M.readTree("""
   {"instrumentId":"SH600030","versionId":"11111111-1111-4111-8111-111111111111","provider":"baostock","priceBasis":"RAW","state":"AVAILABLE","formulaVersion":"tech-v1","freshness":"UNKNOWN","requestedRange":{"from":"2026-07-07","to":"2026-10-07"},"actualRange":{"from":"2026-09-29","to":"2026-09-30"},"bars":[{"date":"2026-09-29","close":"25.5","tradeStatus":1},{"date":"2026-09-30","close":"25.86","tradeStatus":1,"ma5":"25.9","ma10":null,"ma20":"25.0","dif":"0.2","dea":"0.1","macd":"0.2","rsi14":null}]}
   """);
  var af = AnalysisFacts.build(evidence, "fixture-model", M);
  String normalAnalysis = """
   {"paragraphs":[{"kind":"overview","template":"{{STOCK}}截至{{AS_OF}}，收盘为{{CLOSE}}。","refs":["STOCK","AS_OF","CLOSE"]},{"kind":"readout","template":"{{MA5_STATE}}；{{MACD_STATE}}；{{RSI_STATE}}。","refs":["MA5_STATE","MACD_STATE","RSI_STATE"]},{"kind":"risk","template":"{{BASIS_LIMIT}}。{{FRESHNESS_LIMIT}}。","refs":["BASIS_LIMIT","FRESHNESS_LIMIT"]}]}
   """;
  var renderedAnalysis = ExplanationTemplate.render(M.readTree(normalAnalysis), af.values(), M);
  analysis.put("scenario", "STOCK_ANALYSIS");
  analysis.put("recordId", "11111111-1111-4111-8111-111111111111");
  analysis.put("providerModel", "fixture-model");
  analysis.put("normalCase", "行情事实占位符渲染（日期/收盘价/指标状态/未复权与新鲜度限制）");
  analysis.putObject("normal").set("context", af.context());
  analysis.putObject("normal").set("facts", M.valueToTree(af.values()));
  ((ObjectNode) analysis.withObject("/normal")).set("paragraphs", renderedAnalysis);
  var badAnalysis = M.readTree(normalAnalysis);
  ((ObjectNode) badAnalysis.path("paragraphs").get(1)).put("template", "{{MA5_STATE}}，参考价26.8元。");
  var failA = analysis.putObject("failure");
  failA.put("case", "正文自行写入数字（26.8元）");
  failA.put("code", code(() -> ExplanationTemplate.render(badAnalysis, af.values(), M)));
  analysis.put("extraVerifiedFailures", "未核验行情结论（金叉）由 AnalysisServiceTest 覆盖；basis 非 RAW、日期乱序由 AnalysisFactsTest 覆盖");

  // 预测解释
  var explanation = root.putObject("prediction_explanation");
  var snapshot = M.createObjectNode();
  var input = snapshot.putObject("input");
  input.put("originDate", "2026-09-30").put("originRawClose", "25.86").put("inputVersionId", "input-v1").put("rawVersionId", "raw-v1").put("inputHash", "hash-v1");
  var pred = snapshot.putObject("prediction").put("publicationRevision", 1);
  var points = pred.putArray("points");
  String[] dates = {"2026-10-08", "2026-10-09", "2026-10-12", "2026-10-13", "2026-10-14"};
  String[] prices = {"25.80", "26.10", "25.90", "26.40", "26.80"};
  for (int i = 0; i < 5; i++) points.addObject().put("targetDate", dates[i]).put("referencePrice", prices[i]);
  var model = M.createObjectNode().put("artifactId", "fixture-artifact").put("manifestHash", "manifest-hash").put("checkpointHash", "checkpoint-hash");
  model.putObject("manifest").put("trainingCutoff", "2023-12-31");
  var predictionId = UUID.fromString("11111111-1111-4111-8111-111111111111");
  var ef = ExplanationFacts.build(predictionId, snapshot, model, null, "fixture-model", M);
  String normalExplain = """
   {"paragraphs":[{"kind":"overview","template":"相邻预测点变化为{{TREND}}；与原点收盘价比较，{{RELATIVE_ORIGIN}}。","refs":["TREND","RELATIVE_ORIGIN"]},{"kind":"readout","template":"首个目标日参考价为{{P1}}，末个目标日参考价为{{P5}}；从原点起的预测变化为{{R1}}和{{R5}}。","refs":["P1","P5","R1","R5"]},{"kind":"risk","template":"{{VERIFICATION}}。{{LIMIT}}。","refs":["VERIFICATION","LIMIT"]}]}
   """;
  var renderedExplain = ExplanationTemplate.render(M.readTree(normalExplain), ef.values(), M);
  explanation.put("scenario", "PREDICTION_EXPLANATION");
  explanation.put("recordId", predictionId.toString());
  explanation.put("normalCase", "预测解释按事实占位符渲染（原点/参考价/预测变化/核验与限制）");
  explanation.putObject("normal").set("context", ef.context());
  explanation.putObject("normal").set("facts", M.valueToTree(ef.values()));
  ((ObjectNode) explanation.withObject("/normal")).set("paragraphs", renderedExplain);
  var badExplain = M.readTree(normalExplain);
  ((ObjectNode) badExplain.path("paragraphs").get(1)).put("template", "首个目标日参考价为26.8元，末个目标日参考价为{{P5}}；从原点起的预测变化为{{R1}}和{{R5}}。");
  var failE = explanation.putObject("failure");
  failE.put("case", "正文自行写入参考价（26.8元，替换占位符）");
  failE.put("code", code(() -> ExplanationTemplate.render(badExplain, ef.values(), M)));
  explanation.put("extraVerifiedFailures", "截断 JSON/尾随内容由 MaasClientTest.truncatedExplanationOutputIsRejectedWithoutKeyLeak 覆盖；未知占位符、方向词、超长、refs 不匹配由 ExplanationTemplateTest 覆盖；旧版提示词 needsReview 与关闭服务保留原结果由 ExplanationHttpTest 覆盖");

  // 持仓问答
  var portfolio = root.putObject("portfolio_question");
  var pf = PortfolioQuestionFacts.build(QuestionEvidence.saved(), "解释浮盈", "fixture-model", M);
  String pbase = "依据{{AS_OF}}保存记录，{{COVERAGE_LIMIT}}。{{DATE_LIMIT}}。{{FRESHNESS_LIMIT}}。{{BASIS_LIMIT}}。";
  var renderedPortfolio = PortfolioAnswerTemplate.render(answer("PROFIT", pbase + "{{PROFIT_RULE}}。{{S0001_PROFIT_STATE}}为{{S0001_PROFIT}}元。"), pf, M);
  portfolio.put("scenario", "PORTFOLIO_QUESTION");
  portfolio.put("recordId", "22222222-2222-4222-8222-222222222222");
  portfolio.put("normalCase", "浮盈口径与限制引用（金额保留元单位，缺失项不补零）");
  portfolio.putObject("normal").set("facts", M.valueToTree(pf.values()));
  ((ObjectNode) portfolio.withObject("/normal")).set("paragraphs", renderedPortfolio.paragraphs());
  var failP = portfolio.putObject("failure");
  failP.put("case", "正文写入未核验字面量（123元与上涨）");
  failP.put("code", code(() -> PortfolioAnswerTemplate.render(answer("PROFIT", pbase + "上涨123元。{{PROFIT_RULE}}"), pf, M)));
  portfolio.put("extraVerifiedFailures", "超时/连接失败/截断与重复字段由 PortfolioMaasClientTest 覆盖；未确认披露与空估值阻断由 PortfolioQuestionServiceTest 覆盖；旧回答保留由 PortfolioQuestionPanel.test.ts 覆盖");

  // 对比解释
  var comparison = root.putObject("comparison_explanation");
  var cf = ComparisonAiFacts.build(ComparisonAiSamples.saved(), "fixture-model", M);
  var validComparison = M.createObjectNode();
  var ps = validComparison.putArray("paragraphs");
  for (String kind : new String[] {"overview", "readout", "risk"}) {
   var required = ComparisonAiTemplate.required(kind, cf.values());
   var p = ps.addObject().put("kind", kind).put("template", required.stream().sorted().map(k -> "{{" + k + "}}").collect(java.util.stream.Collectors.joining("。")));
   p.set("refs", M.valueToTree(required.stream().sorted().toList()));
  }
  var renderedComparison = ComparisonAiTemplate.render(validComparison, cf, M);
  comparison.put("scenario", "COMPARISON_EXPLANATION");
  comparison.put("recordId", "11111111-1111-4111-8111-111111111111");
  comparison.put("normalCase", "多股对比固定事实渲染（负收益符号与百分数保留）");
  comparison.putObject("normal").set("facts", M.valueToTree(cf.values()));
  ((ObjectNode) comparison.withObject("/normal")).set("paragraphs", renderedComparison);
  var badComparison = validComparison.deepCopy();
  ((ObjectNode) badComparison.path("paragraphs").get(0)).put("template", "收益12%{{ACTUAL_RANGE}}。" + ((ObjectNode) badComparison.path("paragraphs").get(0)).path("template").asText());
  var failC = comparison.putObject("failure");
  failC.put("case", "正文自行写入收益数字与未支持断言（收益12%）");
  failC.put("code", code(() -> ComparisonAiTemplate.render(badComparison, cf, M)));
  comparison.put("extraVerifiedFailures", "更强/并非/肯定上涨/缺必需引用/独立断言/超长由 ComparisonAiTemplateTest 覆盖；平台失败与截断由 ComparisonMaasClientTest 覆盖；失败后保留旧解释且 GET 不再生成由 ComparisonAiServiceTest 覆盖");

  // 复盘（非 AI，模板由业务代码生成）
  var review = root.putObject("review");
  review.put("kind", "NON_AI");
  review.put("normalCase", "模拟复盘与收盘日报由程序计算/模板生成，引用预测编号、核验状态与模拟盈亏；不调用 AI（SimulationReview.vue 明确“不调用 AI”，ClosingDigest 仅读写站内复盘与设置）");
  review.put("normalVerifiedBy", "SimulationReview.test.ts、ClosingDigest.test.ts 与 G 批 34/35 验收记录");
  review.put("failureCase", "预测服务不可用时保留已保存交易并单独提示重试；周净值不足两日不计算收益（显示明确原因），不以 0 冒充；AI 上下文入口仅记录来源，不自动展示回答");
  review.put("failureVerifiedBy", "SimulationReview.test.ts、ClosingDigest.test.ts、AiAssistantPage.test.ts");

  Path output = Path.of("target", "ai-citation-samples.json");
  Files.createDirectories(output.getParent());
  Files.writeString(output, M.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
  for (String scenario : List.of("stock_analysis", "prediction_explanation", "portfolio_question", "comparison_explanation")) {
   assertEquals("AI_OUTPUT_INVALID", root.path(scenario).path("failure").path("code").asText(), scenario);
   assertTrue(root.path(scenario).path("normal").path("paragraphs").isArray() && !root.path(scenario).path("normal").path("paragraphs").isEmpty(), scenario);
  }
  assertTrue(root.path("stock_analysis").path("normal").path("paragraphs").toString().contains("25.86"));
  assertTrue(root.path("prediction_explanation").path("normal").path("facts").path("P1").asText().contains("元"));
  assertTrue(root.path("portfolio_question").path("normal").path("paragraphs").toString().contains("500.00"));
  assertTrue(root.path("comparison_explanation").path("normal").path("paragraphs").toString().contains("-1.000000"));
 }
}
