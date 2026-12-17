package com.aistock.prediction.modelevaluation;

import static com.aistock.prediction.modelevaluation.ModelEvaluationRecords.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 32 模型适用范围纯函数：按预测原点之前 20 日行情划分市场状态并分组统计，样本不足只列统计。 */
final class ModelApplicabilitySupport {
    private static final BigDecimal UP_THRESHOLD=new BigDecimal("0.02");
    private static final BigDecimal DOWN_THRESHOLD=new BigDecimal("-0.02");

    private ModelApplicabilitySupport(){}

    record VerifiedRow(String predictionId,String modelId,String artifactId,String snapshotJson,String evaluationJson){}
    record GroupKey(String modelId,String artifactId,String state){}
    private static final class Accumulator {
        int sampleCount;
        int verifiedPointCount;
        BigDecimal sumMae=BigDecimal.ZERO;
        BigDecimal sumBaseline=BigDecimal.ZERO;
        int baselineCount;
    }

    static ApplicabilityView build(List<VerifiedRow> rows,ObjectMapper mapper,int minSamples){
        Map<GroupKey,Accumulator> grouped=new LinkedHashMap<>();
        Map<String,Integer> reasons=new TreeMap<>();
        int verifiedRecords=0,classifiedRecords=0;
        for(VerifiedRow row:rows){
            if(row==null)continue;
            JsonNode evaluation=parse(mapper,row.evaluationJson());
            if(evaluation==null)continue;
            Integer verifiedCount=positiveInt(evaluation.path("verifiedCount"));
            if(verifiedCount==null)continue;
            verifiedRecords++;
            JsonNode metrics=evaluation.path("metrics");
            BigDecimal ratioMae=decimal(metrics.path("ratioMae"));
            if(ratioMae==null||ratioMae.signum()<0){
                reasons.merge("METRIC_INVALID",1,Integer::sum);
                continue;
            }
            BigDecimal baseline=decimal(metrics.path("baselineRatioMae"));
            JsonNode snapshot=parse(mapper,row.snapshotJson());
            if(snapshot==null){
                reasons.merge("SNAPSHOT_INVALID",1,Integer::sum);
                continue;
            }
            JsonNode input=snapshot.path("input");
            LocalDate origin=date(input.path("originDate"));
            if(origin==null){
                reasons.merge("SNAPSHOT_INVALID",1,Integer::sum);
                continue;
            }
            TreeMap<LocalDate,BigDecimal> preOrigin=preOriginCloses(input.path("bars"),origin);
            if(preOrigin==null){
                reasons.merge("SNAPSHOT_INVALID",1,Integer::sum);
                continue;
            }
            if(preOrigin.size()<21){
                reasons.merge("INSUFFICIENT_PRE_ORIGIN_BARS",1,Integer::sum);
                continue;
            }
            List<Map.Entry<LocalDate,BigDecimal>> closes=new ArrayList<>(preOrigin.entrySet());
            BigDecimal first=closes.get(closes.size()-21).getValue();
            BigDecimal last=closes.get(closes.size()-1).getValue();
            if(first.signum()<=0){
                reasons.merge("SNAPSHOT_INVALID",1,Integer::sum);
                continue;
            }
            BigDecimal change=last.subtract(first).divide(first,18,RoundingMode.HALF_UP);
            String state=change.compareTo(UP_THRESHOLD)>=0?"UP":change.compareTo(DOWN_THRESHOLD)<=0?"DOWN":"RANGE";
            GroupKey key=new GroupKey(row.modelId(),row.artifactId(),state);
            Accumulator acc=grouped.computeIfAbsent(key,k->new Accumulator());
            acc.sampleCount++;
            acc.verifiedPointCount+=verifiedCount;
            acc.sumMae=acc.sumMae.add(ratioMae);
            if(baseline!=null&&baseline.signum()>=0){acc.sumBaseline=acc.sumBaseline.add(baseline);acc.baselineCount++;}
            classifiedRecords++;
        }
        List<Map.Entry<GroupKey,Accumulator>> entries=new ArrayList<>(grouped.entrySet());
        entries.sort(Comparator.comparing((Map.Entry<GroupKey,Accumulator> e)->e.getKey().artifactId()
                ==null?"":e.getKey().artifactId())
                .thenComparing(e->e.getKey().modelId()==null?"":e.getKey().modelId())
                .thenComparingInt(e->stateOrder(e.getKey().state())));
        List<ApplicabilityGroup> groups=new ArrayList<>();
        for(var entry:entries){
            GroupKey key=entry.getKey();Accumulator acc=entry.getValue();
            boolean insufficient=acc.sampleCount<minSamples;
            String note=insufficient
                    ?"样本不足（少于"+minSamples+"条），仅列统计，不作优劣判断"
                    :"仅作历史统计，不判断优劣或未来表现";
            groups.add(new ApplicabilityGroup(key.modelId(),key.artifactId(),key.state(),stateLabel(key.state()),
                    acc.sampleCount,acc.verifiedPointCount,avg(acc.sumMae,acc.sampleCount),
                    acc.baselineCount==0?null:avg(acc.sumBaseline,acc.baselineCount),insufficient,note));
        }
        return new ApplicabilityView(APPLICABILITY_RULE,APPLICABILITY_NOTICE,MARKET_STATE_RULE,minSamples,List.copyOf(groups),
                verifiedRecords,classifiedRecords,verifiedRecords-classifiedRecords,java.util.Collections.unmodifiableMap(reasons));
    }

    private static TreeMap<LocalDate,BigDecimal> preOriginCloses(JsonNode bars,LocalDate origin){
        if(bars==null||!bars.isArray())return null;
        TreeMap<LocalDate,BigDecimal> result=new TreeMap<>();
        for(JsonNode bar:bars){
            if(bar==null||!bar.isObject())return null;
            LocalDate date=date(bar.path("date"));
            if(date==null)return null;
            if(!date.isBefore(origin))continue;
            BigDecimal close=decimal(bar.path("close"));
            if(close==null||close.signum()<=0)return null;
            result.put(date,close);
        }
        return result;
    }

    private static String stateLabel(String state){
        return switch(state){case "UP"->"强势";case "DOWN"->"弱势";default->"震荡";};
    }
    private static int stateOrder(String state){
        return switch(state){case "UP"->0;case "RANGE"->1;default->2;};
    }
    private static String avg(BigDecimal sum,int count){
        return sum.divide(BigDecimal.valueOf(count),8,RoundingMode.HALF_UP).toPlainString();
    }
    private static JsonNode parse(ObjectMapper mapper,String text){
        if(text==null||text.isBlank())return null;
        try{return mapper.readTree(text);}catch(Exception error){return null;}
    }
    private static LocalDate date(JsonNode node){
        if(node==null||!node.isTextual())return null;
        try{return LocalDate.parse(node.asText());}catch(RuntimeException error){return null;}
    }
    private static BigDecimal decimal(JsonNode node){
        if(node==null||!node.isTextual()||node.asText().isBlank())return null;
        try{return new BigDecimal(node.asText().trim());}catch(NumberFormatException error){return null;}
    }
    private static Integer positiveInt(JsonNode node){
        if(node==null||!node.isIntegralNumber()||!node.canConvertToInt())return null;
        int value=node.intValue();
        return value>=1?value:null;
    }
}
