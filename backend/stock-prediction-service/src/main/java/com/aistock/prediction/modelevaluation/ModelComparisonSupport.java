package com.aistock.prediction.modelevaluation;

import static com.aistock.prediction.modelevaluation.ModelEvaluationRecords.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 29 模型对照纯函数：只按已发布模型登记的独立留出评价生成 Transformer 与价格不变基线成对记录。 */
final class ModelComparisonSupport {
    private ModelComparisonSupport(){}

    record RawModelRow(String modelId,String artifactId,String manifestHash,String manifestJson,String evaluationJson,String registeredAt){}

    static ComparisonView build(List<RawModelRow> rows,ObjectMapper mapper){
        List<ComparisonItem> items=new ArrayList<>();
        List<ExcludedModel> excluded=new ArrayList<>();
        for(RawModelRow row:rows){
            JsonNode evaluation=parse(mapper,row.evaluationJson());
            if(evaluation==null||!evaluation.isObject()){
                excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"评价记录无法解析"));
                continue;
            }
            JsonNode manifest=parse(mapper,row.manifestJson());
            JsonNode rolling=evaluation.get("rolling");
            if(rolling!=null&&rolling.isObject()){
                String mae=metric(rolling.get("holdoutMae")),baseline=metric(rolling.get("holdoutBaselineMae"));
                Integer windows=positiveInt(rolling.get("holdoutWindows"));
                if(mae!=null&&baseline!=null&&windows!=null){
                    JsonNode holdout=manifest==null?null:manifest.path("trainingData").path("holdout");
                    items.add(new ComparisonItem(row.modelId(),row.artifactId(),row.manifestHash(),"ROLLING_HOLDOUT","滚动留出期",
                            null,windows,mae,baseline,text(holdout==null?null:holdout.get("from")),text(holdout==null?null:holdout.get("through")),
                            row.registeredAt()));
                }else{
                    excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"滚动留出评价缺少有效样本数或误差字段"));
                }
                continue;
            }
            JsonNode expansion=evaluation.get("expansion");
            if(expansion!=null&&expansion.isObject()){
                String mae=metric(expansion.get("mae")),baseline=metric(expansion.get("baselineMae"));
                Integer windows=positiveInt(expansion.get("windows"));
                String instrumentId=text(expansion.get("instrumentId"));
                if(mae!=null&&baseline!=null&&windows!=null&&instrumentId!=null){
                    items.add(new ComparisonItem(row.modelId(),row.artifactId(),row.manifestHash(),"STOCK_EXPANSION","扩展股票回测",
                            instrumentId,windows,mae,baseline,text(expansion.get("from")),text(expansion.get("through")),row.registeredAt()));
                }else{
                    excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"扩展股票回测评价缺少有效样本数或误差字段"));
                }
                continue;
            }
            JsonNode pool=evaluation.get("pool");
            if(pool!=null&&pool.isArray()&&!pool.isEmpty()){
                int added=0;
                for(JsonNode entry:pool){
                    if(entry==null||!entry.isObject())continue;
                    String mae=metric(entry.get("mae")),baseline=metric(entry.get("baselineMae"));
                    Integer windows=positiveInt(entry.get("windows"));
                    String instrumentId=text(entry.get("instrumentId"));
                    if(mae==null||baseline==null||windows==null||instrumentId==null)continue;
                    items.add(new ComparisonItem(row.modelId(),row.artifactId(),row.manifestHash(),"STOCK_POOL","股票池逐股回测",
                            instrumentId,windows,mae,baseline,text(entry.get("from")),text(entry.get("through")),row.registeredAt()));
                    added++;
                }
                if(added==0)excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"股票池逐股回测评价缺少有效样本数或误差字段"));
                continue;
            }
            String scope=text(evaluation.get("scope"));
            if("HK_LSTM_OFFLINE".equals(scope)||"HK_CHRONOS_OFFLINE".equals(scope)){
                excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"港股离线研究模型，未提供沪深同切分独立留出验证"));
                continue;
            }
            if(evaluation.hasNonNull("validationMae")){
                excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"旧版回顾性开发评价未记录独立留出样本数"));
                continue;
            }
            excluded.add(new ExcludedModel(row.modelId(),row.artifactId(),"未提供同切分独立留出验证的样本数或误差"));
        }
        return new ComparisonView(COMPARISON_RULE,COMPARISON_NOTICE,List.copyOf(items),List.copyOf(excluded));
    }

    private static JsonNode parse(ObjectMapper mapper,String text){
        if(text==null||text.isBlank())return null;
        try{return mapper.readTree(text);}catch(Exception error){return null;}
    }
    private static String text(JsonNode node){
        return node!=null&&node.isTextual()&&!node.asText().isBlank()?node.asText():null;
    }
    private static Integer positiveInt(JsonNode node){
        if(node==null||!node.isIntegralNumber()||!node.canConvertToInt())return null;
        int value=node.intValue();
        return value>=1?value:null;
    }
    private static String metric(JsonNode node){
        if(node==null||!node.isTextual()||node.asText().isBlank())return null;
        String text=node.asText().trim();
        if(text.length()>32)return null;
        try{
            BigDecimal value=new BigDecimal(text);
            return value.signum()>=0?text:null;
        }catch(NumberFormatException error){return null;}
    }
}
