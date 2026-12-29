package com.aistock.prediction.modelevaluation;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 29 模型对照纯函数：只列已发布且具备同切分独立留出样本数与误差的成对记录，其余列入未列入原因。 */
class ModelComparisonSupportTest {
    private final ObjectMapper json=new ObjectMapper();

    private static ModelComparisonSupport.RawModelRow row(String modelId,String artifactId,String manifest,String evaluation){
        return new ModelComparisonSupport.RawModelRow(modelId,artifactId,"a".repeat(64),manifest,evaluation,"2026-10-03T00:00:00Z");
    }
    private static String manifestWithHoldout(String from,String through){
        return "{\"trainingData\":{\"holdout\":{\"from\":\""+from+"\",\"through\":\""+through+"\"}}}";
    }

    @Test void rollingHoldoutTakesPrecedenceAndUsesManifestPeriod(){
        String evaluation="{\"scope\":\"ROLLING_OUT_OF_SAMPLE\",\"validationMae\":\"0.1\","
                +"\"rolling\":{\"datasetHash\":\""+"b".repeat(64)+"\",\"holdoutMae\":\"0.01234567\","
                +"\"holdoutBaselineMae\":\"0.01300000\",\"holdoutDirection\":\"0.5\",\"holdoutWindows\":79},"
                +"\"expansion\":{\"mae\":\"0.5\",\"baselineMae\":\"0.6\",\"windows\":10,\"instrumentId\":\"SH600519\"}}";
        var view=ModelComparisonSupport.build(List.of(row("m-1","transformer-s3-pool","{\"trainingData\":{\"holdout\":{\"from\":\"2025-07-01\",\"through\":\"2026-09-24\"}}}",evaluation)),json);
        assertEquals("model-comparison-v1",view.ruleVersion());
        assertTrue(view.notice().contains("不列入"));
        assertEquals(1,view.items().size());
        assertTrue(view.excluded().isEmpty());
        var item=view.items().get(0);
        assertEquals("m-1",item.modelId());
        assertEquals("transformer-s3-pool",item.artifactId());
        assertEquals("a".repeat(64),item.manifestHash());
        assertEquals("ROLLING_HOLDOUT",item.scope());
        assertEquals("滚动留出期",item.scopeLabel());
        assertNull(item.instrumentId());
        assertEquals(79,item.sampleCount());
        assertEquals("0.01234567",item.modelMae());
        assertEquals("0.01300000",item.baselineMae());
        assertEquals("2025-07-01",item.periodFrom());
        assertEquals("2026-09-24",item.periodThrough());
        assertEquals("2026-10-03T00:00:00Z",item.registeredAt());
        // 缺少 manifest 区间时仍可列示，区间为空。
        var noPeriod=ModelComparisonSupport.build(List.of(row("m-2","rolling-b",null,evaluation)),json);
        assertEquals(1,noPeriod.items().size());
        assertNull(noPeriod.items().get(0).periodFrom());
        assertNull(noPeriod.items().get(0).periodThrough());
    }

    @Test void expansionAndPoolRequireValidMetricsAndSamples(){
        String expansion="{\"scope\":\"STOCK_EXPANSION\",\"expansion\":{\"instrumentId\":\"SH600519\",\"windows\":78,"
                +"\"mae\":\"0.02000000\",\"baselineMae\":\"0.02100000\",\"from\":\"2025-01-02\",\"through\":\"2026-11-19\"}}";
        String pool="{\"pool\":[{\"instrumentId\":\"SH600036\",\"windows\":79,\"mae\":\"0.0145\",\"baselineMae\":\"0.0150\",\"from\":\"2025-01-02\",\"through\":\"2026-11-19\"},"
                +"{\"instrumentId\":\"SH600030\",\"windows\":0,\"mae\":\"0.1\",\"baselineMae\":\"0.1\"},"
                +"{\"instrumentId\":\"SZ000002\",\"windows\":80,\"mae\":\"0.0200\",\"baselineMae\":\"0.0180\",\"from\":\"2025-01-02\",\"through\":\"2026-11-19\"}]}";
        var view=ModelComparisonSupport.build(List.of(row("m-e","exp-a",null,expansion),row("m-p","pool-a",null,pool)),json);
        assertEquals(3,view.items().size());
        var exp=view.items().get(0);
        assertEquals("STOCK_EXPANSION",exp.scope());
        assertEquals("扩展股票回测",exp.scopeLabel());
        assertEquals("SH600519",exp.instrumentId());
        assertEquals(78,exp.sampleCount());
        assertEquals("2025-01-02",exp.periodFrom());
        assertEquals("2026-11-19",exp.periodThrough());
        var firstPool=view.items().get(1);
        var secondPool=view.items().get(2);
        assertEquals("STOCK_POOL",firstPool.scope());
        assertEquals("股票池逐股回测",firstPool.scopeLabel());
        assertEquals("SH600036",firstPool.instrumentId());
        assertEquals(79,firstPool.sampleCount());
        assertEquals("0.0145",firstPool.modelMae());
        assertEquals("0.0150",firstPool.baselineMae());
        assertEquals("SZ000002",secondPool.instrumentId());
        assertEquals(80,secondPool.sampleCount());
        assertTrue(view.excluded().isEmpty());

        // 误差格式、样本数、缺字段或负数均拒绝并给出原因。
        String badExpansion="{\"expansion\":{\"instrumentId\":\"SH600519\",\"windows\":0,\"mae\":\"-0.1\",\"baselineMae\":0.02}}";
        String badPool="{\"pool\":[{\"instrumentId\":\"SH600036\",\"windows\":5,\"mae\":\"not-a-number\",\"baselineMae\":\"0.01\"},"
                +"{\"instrumentId\":\"SH600030\",\"windows\":\"5\",\"mae\":\"0.01\",\"baselineMae\":\"0.01\"},"
                +"{\"windows\":5,\"mae\":\"0.01\",\"baselineMae\":\"0.01\"},"
                +"{\"instrumentId\":\"SH600036\",\"windows\":5,\"mae\":\""+"1".repeat(33)+"\",\"baselineMae\":\"0.01\"}]}";
        var rejected=ModelComparisonSupport.build(List.of(row("bad-e","exp-bad",null,badExpansion),row("bad-p","pool-bad",null,badPool)),json);
        assertTrue(rejected.items().isEmpty());
        assertEquals(2,rejected.excluded().size());
        assertEquals("扩展股票回测评价缺少有效样本数或误差字段",rejected.excluded().get(0).reason());
        assertEquals("股票池逐股回测评价缺少有效样本数或误差字段",rejected.excluded().get(1).reason());
        assertEquals("exp-bad",rejected.excluded().get(0).artifactId());
        // 滚动评价缺 holdoutWindows 或误差时拒绝。
        var badRolling=ModelComparisonSupport.build(List.of(
                row("r1","roll-1",null,"{\"rolling\":{\"holdoutMae\":\"0.01\",\"holdoutBaselineMae\":\"0.02\",\"holdoutWindows\":0}}"),
                row("r2","roll-2",null,"{\"rolling\":{\"holdoutMae\":0.01,\"holdoutBaselineMae\":\"0.02\",\"holdoutWindows\":10}}")),json);
        assertTrue(badRolling.items().isEmpty());
        assertEquals(2,badRolling.excluded().size());
        assertEquals("滚动留出评价缺少有效样本数或误差字段",badRolling.excluded().get(0).reason());
        assertEquals("滚动留出评价缺少有效样本数或误差字段",badRolling.excluded().get(1).reason());
    }

    @Test void legacyHongKongAndUnparseableModelsAreExcludedWithReasons(){
        var view=ModelComparisonSupport.build(List.of(
                row("m-legacy","legacy-a",null,"{\"scope\":\"RETROSPECTIVE_DEVELOPMENT\",\"validationMae\":\"0.03\",\"validationBaselineMae\":\"0.04\"}"),
                row("m-hk-lstm","hk-lstm-a",null,"{\"scope\":\"HK_LSTM_OFFLINE\",\"validationMae\":\"0.03\"}"),
                row("m-hk-chronos","hk-chronos-a",null,"{\"scope\":\"HK_CHRONOS_OFFLINE\"}"),
                row("m-empty","empty-a",null,"{\"scope\":\"UNKNOWN\"}"),
                row("m-bad-json","bad-json-a",null,"{not json"),
                row("m-array","array-a",null,"[]"),
                row("m-null","null-a",null,null)),json);
        assertTrue(view.items().isEmpty());
        assertEquals(7,view.excluded().size());
        assertEquals("旧版回顾性开发评价未记录独立留出样本数",view.excluded().get(0).reason());
        assertEquals("港股离线研究模型，未提供沪深同切分独立留出验证",view.excluded().get(1).reason());
        assertEquals("港股离线研究模型，未提供沪深同切分独立留出验证",view.excluded().get(2).reason());
        assertEquals("未提供同切分独立留出验证的样本数或误差",view.excluded().get(3).reason());
        assertEquals("评价记录无法解析",view.excluded().get(4).reason());
        assertEquals("评价记录无法解析",view.excluded().get(5).reason());
        assertEquals("评价记录无法解析",view.excluded().get(6).reason());
        assertEquals("m-legacy",view.excluded().get(0).modelId());
        // 空输入返回空列表。
        var empty=ModelComparisonSupport.build(List.of(),json);
        assertTrue(empty.items().isEmpty());
        assertTrue(empty.excluded().isEmpty());
    }
}
