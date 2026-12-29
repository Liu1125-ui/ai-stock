package com.aistock.prediction.modelevaluation;

import java.util.List;
import java.util.Map;

/** F 批 29/32 模型对照与适用范围只读接口记录。 */
public final class ModelEvaluationRecords {
    private ModelEvaluationRecords(){}

    public static final String COMPARISON_RULE="model-comparison-v1";
    public static final String APPLICABILITY_RULE="model-applicability-v1";
    public static final int MIN_SAMPLES=10;
    public static final String MARKET_STATE_RULE="按预测原点之前最近 21 根正常日线收盘价计算近 20 个交易日涨跌幅："
            +"(最后收盘价−21根前收盘价)÷21根前收盘价；≥ +2% 为强势，≤ −2% 为弱势，其余为震荡。";
    public static final String COMPARISON_NOTICE="仅展示已发布且登记了同切分独立留出验证的 Transformer 与价格不变基线；"
            +"其他模型在完成同切分训练与独立验证前不列入。历史评价来自回顾性验证，不代表未来表现。";
    public static final String APPLICABILITY_NOTICE="按预测原点之前的行情划分市场状态，只列示历史已核验样本的分组统计，"
            +"不判断模型优劣，不代表未来表现；样本少于 "+MIN_SAMPLES+" 条时仅列统计。";

    public record ComparisonItem(String modelId,String artifactId,String manifestHash,String scope,String scopeLabel,
                                 String instrumentId,Integer sampleCount,String modelMae,String baselineMae,
                                 String periodFrom,String periodThrough,String registeredAt){}
    public record ExcludedModel(String modelId,String artifactId,String reason){}
    public record ComparisonView(String ruleVersion,String notice,List<ComparisonItem> items,List<ExcludedModel> excluded){}

    public record ApplicabilityGroup(String modelId,String artifactId,String marketState,String marketStateLabel,
                                     int sampleCount,int verifiedPointCount,String avgNormalizedMae,
                                     String avgBaselineNormalizedMae,boolean insufficient,String note){}
    public record ApplicabilityView(String ruleVersion,String notice,String marketStateRule,int minSamples,
                                    List<ApplicabilityGroup> groups,int verifiedRecords,int classifiedRecords,
                                    int unclassifiedRecords,Map<String,Integer> unclassifiedReasons){}
}
