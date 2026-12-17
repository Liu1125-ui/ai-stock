package com.aistock.prediction.modelevaluation;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.prediction.modelevaluation.ModelEvaluationRecords.ApplicabilityGroup;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 32 模型适用范围纯函数：只用预测原点之前 21 根日线划分市场状态、分组合计并标注样本不足。 */
class ModelApplicabilitySupportTest {
    private static final String ORIGIN="2026-03-02";
    private final ObjectMapper json=new ObjectMapper();

    private static ModelApplicabilitySupport.VerifiedRow row(String predictionId,String modelId,String artifactId,String snapshot,String evaluation){
        return new ModelApplicabilitySupport.VerifiedRow(predictionId,modelId,artifactId,snapshot,evaluation);
    }
    private static String evaluation(int verifiedCount,String ratioMae){
        return "{\"state\":\"COMPLETE\",\"verifiedCount\":"+verifiedCount+",\"metrics\":{\"ratioMae\":\""+ratioMae+"\"}}";
    }
    private static String evaluation(int verifiedCount,String ratioMae,String baselineRatioMae){
        return "{\"state\":\"COMPLETE\",\"verifiedCount\":"+verifiedCount+",\"metrics\":{\"ratioMae\":\""+ratioMae+"\",\"baselineRatioMae\":\""+baselineRatioMae+"\"}}";
    }
    private static List<String> closes(int count,String first,String last){
        List<String> values=new ArrayList<>();
        for(int i=0;i<count;i++)values.add(i==count-1?last:first);
        return values;
    }
    private static String snapshot(List<String> closes){
        LocalDate origin=LocalDate.parse(ORIGIN);
        StringBuilder bars=new StringBuilder();
        for(int i=0;i<closes.size();i++){
            if(i>0)bars.append(',');
            String close=closes.get(i);
            bars.append("{\"date\":\"").append(origin.minusDays(closes.size()-i)).append('"');
            if(close!=null)bars.append(",\"close\":\"").append(close).append('"');
            bars.append('}');
        }
        // 原点当日及之后的行情不参与市场状态划分，即使数值异常也应被忽略。
        bars.append(",{\"date\":\"").append(ORIGIN).append("\",\"close\":\"not-a-number\"}");
        bars.append(",{\"date\":\"2026-03-03\"}");
        return "{\"input\":{\"originDate\":\""+ORIGIN+"\",\"bars\":["+bars+"]}}";
    }
    private static String snapshot(int count,String first,String last){
        return snapshot(closes(count,first,last));
    }

    @Test void classifiesMarketStatesByThresholdAndAggregatesGroups(){
        List<ModelApplicabilitySupport.VerifiedRow> rows=List.of(
                row("p1","m1","a1",snapshot(21,"10.00","10.20"),evaluation(5,"0.01000000","0.01500000")), // +2% 强势边界
                row("p2","m1","a1",snapshot(21,"10.00","10.50"),evaluation(3,"0.02000000")), // 无基线
                row("p3","m1","a1",snapshot(21,"10.00","10.10"),evaluation(2,"0.03000000","0.02000000")), // 震荡
                row("p4","m1","a1",snapshot(21,"10.00","9.80"),evaluation(4,"0.00500000","0.00600000")), // -2% 弱势边界
                row("p5","m2","a0",snapshot(21,"20.00","20.60"),evaluation(1,"0.10000000","0.20000000"))); // 另一模型强势
        var view=ModelApplicabilitySupport.build(rows,json,10);
        assertEquals("model-applicability-v1",view.ruleVersion());
        assertEquals(10,view.minSamples());
        assertTrue(view.notice().contains("不判断模型优劣"));
        assertTrue(view.marketStateRule().contains("21"));
        assertTrue(view.marketStateRule().contains("2%"));
        assertEquals(5,view.verifiedRecords());
        assertEquals(5,view.classifiedRecords());
        assertEquals(0,view.unclassifiedRecords());
        assertTrue(view.unclassifiedReasons().isEmpty());
        assertEquals(4,view.groups().size());
        // 分组顺序：artifactId、modelId、UP→RANGE→DOWN。
        ApplicabilityGroup a0=view.groups().get(0),up=view.groups().get(1),range=view.groups().get(2),down=view.groups().get(3);
        assertEquals("a0",a0.artifactId());
        assertEquals("UP",a0.marketState());
        assertEquals("强势",a0.marketStateLabel());
        assertEquals(1,a0.sampleCount());
        assertEquals(1,a0.verifiedPointCount());
        assertEquals("0.10000000",a0.avgNormalizedMae());
        assertEquals("0.20000000",a0.avgBaselineNormalizedMae());
        assertTrue(a0.insufficient());
        assertEquals("样本不足（少于10条），仅列统计，不作优劣判断",a0.note());

        assertEquals("a1",up.artifactId());
        assertEquals("m1",up.modelId());
        assertEquals("UP",up.marketState());
        assertEquals(2,up.sampleCount());
        assertEquals(8,up.verifiedPointCount());
        assertEquals("0.01500000",up.avgNormalizedMae());
        assertEquals("0.01500000",up.avgBaselineNormalizedMae());
        assertTrue(up.insufficient());

        assertEquals("RANGE",range.marketState());
        assertEquals("震荡",range.marketStateLabel());
        assertEquals(1,range.sampleCount());
        assertEquals("0.03000000",range.avgNormalizedMae());
        assertEquals("0.02000000",range.avgBaselineNormalizedMae());

        assertEquals("DOWN",down.marketState());
        assertEquals("弱势",down.marketStateLabel());
        assertEquals(1,down.sampleCount());
        assertEquals("0.00500000",down.avgNormalizedMae());
        assertEquals("0.00600000",down.avgBaselineNormalizedMae());

        // 最小样本阈值：达到阈值时提示仅作历史统计，不足时保持样本不足说明。
        var relaxed=ModelApplicabilitySupport.build(rows,json,2);
        ApplicabilityGroup relaxedUp=relaxed.groups().stream().filter(g->g.artifactId().equals("a1")&&g.marketState().equals("UP")).findFirst().orElseThrow();
        assertFalse(relaxedUp.insufficient());
        assertEquals("仅作历史统计，不判断优劣或未来表现",relaxedUp.note());
        ApplicabilityGroup relaxedRange=relaxed.groups().stream().filter(g->g.marketState().equals("RANGE")&&g.artifactId().equals("a1")).findFirst().orElseThrow();
        assertTrue(relaxedRange.insufficient());
        assertEquals(2,relaxed.minSamples());
    }

    @Test void unclassifiedRowsAreCountedWithReasonsAndInvalidRowsSkipped(){
        String validUp=snapshot(21,"10.00","10.50");
        List<String> missingClose=closes(21,"10.00","10.50");missingClose.set(3,null);
        List<String> zeroClose=closes(21,"10.00","10.50");zeroClose.set(3,"0.00");
        List<ModelApplicabilitySupport.VerifiedRow> rows=new ArrayList<>(List.of(
                // 1 有效 → 分类。
                row("v1","mA","aA",validUp,evaluation(2,"0.04","0.05")),
                // 2-4 指标无效：JSON 数字、负数、缺失。
                row("b1","mB","aB",validUp,"{\"verifiedCount\":1,\"metrics\":{\"ratioMae\":0.01}}"),
                row("b2","mC","aC",validUp,evaluation(1,"-0.1")),
                row("b3","mD","aD",validUp,"{\"verifiedCount\":1,\"metrics\":{}}"),
                // 5-9 快照无效。
                row("s1","mE","aE","{bad",evaluation(1,"0.02","0.03")),
                row("s2","mF","aF","{\"input\":{\"bars\":[{\"date\":\"2026-01-01\",\"close\":\"10.00\"}]}}",evaluation(1,"0.02")),
                row("s3","mG","aG",snapshot(missingClose),evaluation(1,"0.02")),
                row("s4","mH","aH",snapshot(zeroClose),evaluation(1,"0.02")),
                row("s5","mI","aI","{\"input\":{\"originDate\":\""+ORIGIN+"\",\"bars\":{}}}",evaluation(1,"0.02")),
                // 10-11 原点前日线不足 21 根。
                row("n1","mN","aN",snapshot(20,"10.00","10.50"),evaluation(1,"0.02")),
                row("n2","mN","aN",snapshot(1,"10.00","10.50"),evaluation(1,"0.02")),
                // 12 基线为负数视为缺失，但仍计入模型指标统计。
                row("b4","mJ","aJ",snapshot(21,"10.00","9.70"),evaluation(1,"0.02","-0.01")),
                // 13-14 无基线 / 基线为 JSON 数字均视为缺失。
                row("b5","mK","aK",snapshot(21,"10.00","10.05"),evaluation(1,"0.02")),
                row("b6","mL","aL",snapshot(21,"10.00","10.05"),"{\"verifiedCount\":1,\"metrics\":{\"ratioMae\":\"0.02\",\"baselineRatioMae\":0.02}}")));
        // 以下记录缺少有效 verifiedCount 或评价记录无法解析：不进入 verifiedRecords。
        rows.add(row("x1","mX","aX",validUp,"not-json"));
        rows.add(row("x2","mX","aX",validUp,"{}"));
        rows.add(row("x3","mX","aX",validUp,"{\"verifiedCount\":0,\"metrics\":{\"ratioMae\":\"0.01\"}}"));
        rows.add(row("x4","mX","aX",validUp,"{\"verifiedCount\":-2,\"metrics\":{\"ratioMae\":\"0.01\"}}"));
        rows.add(null);
        var view=ModelApplicabilitySupport.build(rows,json,10);
        assertEquals(14,view.verifiedRecords());
        assertEquals(4,view.classifiedRecords());
        assertEquals(10,view.unclassifiedRecords());
        assertEquals(Map.of("METRIC_INVALID",3,"SNAPSHOT_INVALID",5,"INSUFFICIENT_PRE_ORIGIN_BARS",2),view.unclassifiedReasons());
        assertEquals(4,view.groups().size());
        ApplicabilityGroup rangeK=view.groups().stream().filter(g->g.artifactId().equals("aJ")).findFirst().orElseThrow();
        assertEquals("DOWN",rangeK.marketState());
        assertEquals("0.02000000",rangeK.avgNormalizedMae());
        assertNull(rangeK.avgBaselineNormalizedMae());
        ApplicabilityGroup rangeA=view.groups().stream().filter(g->g.artifactId().equals("aK")).findFirst().orElseThrow();
        assertEquals("RANGE",rangeA.marketState());
        assertNull(rangeA.avgBaselineNormalizedMae());
        ApplicabilityGroup rangeB=view.groups().stream().filter(g->g.artifactId().equals("aL")).findFirst().orElseThrow();
        assertEquals("RANGE",rangeB.marketState());
        assertNull(rangeB.avgBaselineNormalizedMae());
        ApplicabilityGroup up=view.groups().stream().filter(g->g.artifactId().equals("aA")).findFirst().orElseThrow();
        assertEquals("UP",up.marketState());
        assertEquals(1,up.sampleCount());
        assertEquals(2,up.verifiedPointCount());
        assertEquals("0.04000000",up.avgNormalizedMae());
        assertEquals("0.05000000",up.avgBaselineNormalizedMae());
    }

    @Test void emptyRowsReturnEmptyGroupsAndZeroCounts(){
        var view=ModelApplicabilitySupport.build(List.of(),json,10);
        assertTrue(view.groups().isEmpty());
        assertEquals(0,view.verifiedRecords());
        assertEquals(0,view.classifiedRecords());
        assertEquals(0,view.unclassifiedRecords());
        assertTrue(view.unclassifiedReasons().isEmpty());
        assertEquals("model-applicability-v1",view.ruleVersion());
        assertEquals(10,view.minSamples());
    }
}
