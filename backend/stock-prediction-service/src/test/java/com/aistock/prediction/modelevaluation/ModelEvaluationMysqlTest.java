package com.aistock.prediction.modelevaluation;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** F 批预测库隔离 MySQL（13316/stock_prediction_test）：模型对照与适用范围只读查询，不写库、不新增迁移。 */
@Tag("mysql")
class ModelEvaluationMysqlTest {
    private static final ObjectMapper MAPPER=new ObjectMapper().findAndRegisterModules();
    private static final Instant NOW=Instant.parse("2026-10-03T00:00:00Z");
    private static final String ORIGIN="2026-03-02";

    private final JdbcTemplate jdbc;

    ModelEvaluationMysqlTest(){
        String url=System.getenv("PREDICTION_TEST_DB_URL"),password=System.getenv("PREDICTION_TEST_DB_PASSWORD");
        if(!"jdbc:mysql://127.0.0.1:13316/stock_prediction_test?serverTimezone=UTC".equals(url)||password==null||password.isBlank())
            throw new IllegalStateException("Only isolated prediction test DB allowed");
        var source=new DriverManagerDataSource(url,"root",password);
        source.setDriverClassName("com.mysql.cj.jdbc.Driver");
        jdbc=new JdbcTemplate(source);
        if(!"stock_prediction_test".equals(jdbc.queryForObject("select database()",String.class)))throw new IllegalStateException("Wrong test DB");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        reset();
    }

    private void reset(){
        jdbc.update("delete from prediction_notice_outbox");
        jdbc.update("delete from training_submission_item");
        jdbc.update("delete from training_submission");
        jdbc.update("delete from comparison_ai_operation");jdbc.update("delete from comparison_ai_result");
        jdbc.update("delete from comparison_market_use");jdbc.update("delete from stock_comparison_operation");jdbc.update("delete from stock_comparison_result");
        jdbc.update("delete from prediction_market_use");jdbc.update("update prediction_explanation_slot set operation_id=null,lease_until=null,operation_kind=null where slot_id=1");
        jdbc.update("delete from stock_question_operation");jdbc.update("delete from stock_question_result");jdbc.update("delete from stock_analysis_market_use");
        jdbc.update("delete from stock_analysis_operation");jdbc.update("delete from stock_analysis_result");jdbc.update("delete from prediction_explanation_operation");
        jdbc.update("delete from prediction_explanation");jdbc.update("delete from forecast_verification_operation");
        jdbc.update("delete from forecast_verification_head");jdbc.update("delete from forecast_verification_version");jdbc.update("delete from forecast_request");
        jdbc.update("delete from forecast_user_guard");jdbc.update("delete from model_release_event");jdbc.update("delete from model_version");
        jdbc.update("update model_release_head set current_model_id=null,revision=0");
    }

    private UUID insertModel(String artifactId,String status,String manifest,String evaluation,Instant createdAt){
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO model_version(model_id,artifact_id,manifest_hash,checkpoint_hash,status,revision,ever_published,registration_hash,manifest_json,evaluation_json,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                id.toString(),artifactId,"a".repeat(64),"c".repeat(64),status,"PUBLISHED".equals(status)?1L:0L,"PUBLISHED".equals(status),
                "d".repeat(64),manifest,evaluation,Timestamp.from(createdAt));
        return id;
    }
    private static String manifestWithHoldout(){
        return "{\"schemaVersion\":2,\"trainingData\":{\"holdout\":{\"from\":\"2025-07-01\",\"through\":\"2026-09-24\"}}}";
    }
    private static List<String> closes(int count,String first,String last){
        var values=new java.util.ArrayList<String>();
        for(int i=0;i<count;i++)values.add(i==count-1?last:first);
        return values;
    }
    private static String snapshot(int count,String first,String last){
        LocalDate origin=LocalDate.parse(ORIGIN);
        StringBuilder bars=new StringBuilder();
        for(int i=0;i<count;i++){
            if(i>0)bars.append(',');
            bars.append("{\"date\":\"").append(origin.minusDays(count-i)).append("\",\"close\":\"")
                    .append(i==count-1?last:first).append("\"}");
        }
        return "{\"input\":{\"originDate\":\""+ORIGIN+"\",\"bars\":["+bars+"]}}";
    }
    private String insertRequest(UUID modelId,String state,String snapshotJson,Instant createdAt){
        String id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO forecast_request(prediction_id,user_id,operation_id,request_hash,model_id,instrument_id,horizon,state,error_code,model_json,snapshot_json,hidden,created_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id,UUID.randomUUID().toString(),UUID.randomUUID().toString(),"f".repeat(64),modelId.toString(),"SH600030",5,state,
                "SUCCEEDED".equals(state)?null:"MODEL_ERROR","{}",snapshotJson,false,Timestamp.from(createdAt),Timestamp.from(createdAt.plus(Duration.ofHours(1))));
        return id;
    }
    private void insertVersion(String predictionId,String versionId,String evaluationJson){
        jdbc.update("INSERT INTO forecast_verification_version(version_id,prediction_id,realization_version_id,rule_version,due_through,content_hash,evidence_json,evaluation_json,created_at) VALUES (?,?,?,?,?,?,?,?,?)",
                versionId,predictionId,UUID.randomUUID().toString(),"forecast-verification-v1",java.sql.Date.valueOf("2026-06-01"),
                "e".repeat(64),"{}",evaluationJson,Timestamp.from(NOW));
    }
    private void insertHead(String predictionId,String currentVersionId){
        jdbc.update("INSERT INTO forecast_verification_head(prediction_id,current_version_id,due_through,last_sequence) VALUES (?,?,?,1)",
                predictionId,currentVersionId,java.sql.Date.valueOf("2026-06-01"));
    }
    private static String evaluation(int verifiedCount,String ratioMae,String baselineRatioMae){
        return "{\"state\":\"COMPLETE\",\"dueCount\":"+verifiedCount+",\"verifiedCount\":"+verifiedCount+",\"metrics\":{\"ratioMae\":\""+ratioMae+"\""
                +(baselineRatioMae==null?"":",\"baselineRatioMae\":\""+baselineRatioMae+"\"")+"}}";
    }

    @Test void comparisonReadsOnlyPublishedModelsAndMapsHoldoutFields(){
        Instant t=NOW;
        UUID rolling=insertModel("transformer-s3-rolling-0001","PUBLISHED",manifestWithHoldout(),
                "{\"scope\":\"ROLLING_OUT_OF_SAMPLE\",\"validationMae\":\"0.02\",\"rolling\":{\"datasetHash\":\""+"b".repeat(64)
                        +"\",\"holdoutMae\":\"0.01234567\",\"holdoutBaselineMae\":\"0.01300000\",\"holdoutDirection\":\"0.52\",\"holdoutWindows\":79}}",t);
        insertModel("transformer-s3-expansion-sh600519-0002","PUBLISHED","{}",
                "{\"scope\":\"STOCK_EXPANSION\",\"expansion\":{\"instrumentId\":\"SH600519\",\"windows\":78,\"mae\":\"0.02000000\",\"baselineMae\":\"0.02100000\",\"from\":\"2025-01-02\",\"through\":\"2026-11-19\"}}",
                t.plus(Duration.ofSeconds(1)));
        insertModel("transformer-s3-pool-0003","PUBLISHED","{}",
                "{\"pool\":[{\"instrumentId\":\"SH600036\",\"windows\":79,\"mae\":\"0.0145\",\"baselineMae\":\"0.0150\",\"from\":\"2025-01-02\",\"through\":\"2026-11-19\"},"
                        +"{\"instrumentId\":\"SH600030\",\"windows\":80,\"mae\":\"0.0200\",\"baselineMae\":\"0.0180\",\"from\":\"2025-01-02\",\"through\":\"2026-11-19\"}]}",
                t.plus(Duration.ofSeconds(2)));
        insertModel("legacy-model-0004","PUBLISHED","{}",
                "{\"scope\":\"RETROSPECTIVE_DEVELOPMENT\",\"validationMae\":\"0.03\",\"validationBaselineMae\":\"0.04\"}",t.plus(Duration.ofSeconds(3)));
        insertModel("hk-lstm-0005","PUBLISHED","{}","{\"scope\":\"HK_LSTM_OFFLINE\",\"validationMae\":\"0.02\"}",t.plus(Duration.ofSeconds(4)));
        insertModel("transformer-s3-pending-0006","PENDING",manifestWithHoldout(),
                "{\"rolling\":{\"holdoutMae\":\"0.01\",\"holdoutBaselineMae\":\"0.02\",\"holdoutWindows\":5}}",t.plus(Duration.ofSeconds(5)));
        insertModel("rejected-0007","REJECTED",manifestWithHoldout(),
                "{\"rolling\":{\"holdoutMae\":\"0.01\",\"holdoutBaselineMae\":\"0.02\",\"holdoutWindows\":5}}",t.plus(Duration.ofSeconds(6)));

        var view=new ModelEvaluationService(jdbc,MAPPER).comparison();
        assertEquals("model-comparison-v1",view.ruleVersion());
        assertEquals(4,view.items().size());
        assertEquals(2,view.excluded().size());
        var first=view.items().get(0);
        assertEquals(rolling.toString(),first.modelId());
        assertEquals("transformer-s3-rolling-0001",first.artifactId());
        assertEquals("a".repeat(64),first.manifestHash());
        assertEquals("ROLLING_HOLDOUT",first.scope());
        assertEquals("滚动留出期",first.scopeLabel());
        assertNull(first.instrumentId());
        assertEquals(79,first.sampleCount());
        assertEquals("0.01234567",first.modelMae());
        assertEquals("0.01300000",first.baselineMae());
        assertEquals("2025-07-01",first.periodFrom());
        assertEquals("2026-09-24",first.periodThrough());
        assertEquals(t.toString(),first.registeredAt());
        assertEquals("STOCK_EXPANSION",view.items().get(1).scope());
        assertEquals("SH600519",view.items().get(1).instrumentId());
        assertEquals(78,view.items().get(1).sampleCount());
        assertEquals("STOCK_POOL",view.items().get(2).scope());
        assertEquals("SH600036",view.items().get(2).instrumentId());
        assertEquals("STOCK_POOL",view.items().get(3).scope());
        assertEquals("SH600030",view.items().get(3).instrumentId());
        assertEquals("legacy-model-0004",view.excluded().get(0).artifactId());
        assertEquals("旧版回顾性开发评价未记录独立留出样本数",view.excluded().get(0).reason());
        assertEquals("hk-lstm-0005",view.excluded().get(1).artifactId());
        assertEquals("港股离线研究模型，未提供沪深同切分独立留出验证",view.excluded().get(1).reason());
        // 只读：不新增任何模型或验证数据。
        assertEquals(7,jdbc.queryForObject("select count(*) from model_version",Integer.class));
        assertEquals(0,jdbc.queryForObject("select count(*) from forecast_request",Integer.class));
    }

    @Test void applicabilityJoinsLatestVerificationOnlyForSucceededPredictions(){
        UUID model=insertModel("transformer-s3-rolling-0001","PUBLISHED",manifestWithHoldout(),
                "{\"rolling\":{\"holdoutMae\":\"0.01\",\"holdoutBaselineMae\":\"0.02\",\"holdoutWindows\":79}}",NOW);
        // p1：21 根前收 10.00→10.50（+5% 强势），5 个已核验点。
        String p1=insertRequest(model,"SUCCEEDED",snapshot(21,"10.00","10.50"),NOW.plus(Duration.ofSeconds(1)));
        String vp1=UUID.randomUUID().toString();
        insertVersion(p1,vp1,evaluation(5,"0.01000000","0.01500000"));
        insertHead(p1,vp1);
        // p2：21 根前收 10.00→10.40（+4% 强势），3 个已核验点。
        String p2=insertRequest(model,"SUCCEEDED",snapshot(21,"10.00","10.40"),NOW.plus(Duration.ofSeconds(2)));
        String vp2=UUID.randomUUID().toString();
        insertVersion(p2,vp2,evaluation(3,"0.02000000","0.03000000"));
        insertHead(p2,vp2);
        // p3：21 根前收 10.00→9.70（-3% 弱势）；存在两个版本，只取 head 当前版本。
        String p3=insertRequest(model,"SUCCEEDED",snapshot(21,"10.00","9.70"),NOW.plus(Duration.ofSeconds(3)));
        String oldVersion=UUID.randomUUID().toString(),newVersion=UUID.randomUUID().toString();
        insertVersion(p3,oldVersion,evaluation(4,"9.00000000","9.00000000"));
        insertVersion(p3,newVersion,evaluation(4,"0.03000000","0.03000000"));
        insertHead(p3,newVersion);
        // p4：失败请求不参与。
        String p4=insertRequest(model,"FAILED",null,NOW.plus(Duration.ofSeconds(4)));
        String vp4=UUID.randomUUID().toString();
        insertVersion(p4,vp4,evaluation(9,"0.50000000","0.50000000"));
        insertHead(p4,vp4);
        // p5：成功请求但没有验证头，不参与。
        insertRequest(model,"SUCCEEDED",snapshot(21,"10.00","10.50"),NOW.plus(Duration.ofSeconds(5)));
        // p6：成功请求快照缺少 originDate，计入未分类原因。
        String p6=insertRequest(model,"SUCCEEDED","{}",NOW.plus(Duration.ofSeconds(6)));
        String vp6=UUID.randomUUID().toString();
        insertVersion(p6,vp6,evaluation(2,"0.02000000",null));
        insertHead(p6,vp6);

        var view=new ModelEvaluationService(jdbc,MAPPER).applicability();
        assertEquals("model-applicability-v1",view.ruleVersion());
        assertEquals(10,view.minSamples());
        assertEquals(4,view.verifiedRecords());
        assertEquals(3,view.classifiedRecords());
        assertEquals(1,view.unclassifiedRecords());
        assertEquals(java.util.Map.of("SNAPSHOT_INVALID",1),view.unclassifiedReasons());
        assertEquals(2,view.groups().size());
        ModelEvaluationRecords.ApplicabilityGroup up=view.groups().get(0);
        ModelEvaluationRecords.ApplicabilityGroup down=view.groups().get(1);
        assertEquals(model.toString(),up.modelId());
        assertEquals("transformer-s3-rolling-0001",up.artifactId());
        assertEquals("UP",up.marketState());
        assertEquals("强势",up.marketStateLabel());
        assertEquals(2,up.sampleCount());
        assertEquals(8,up.verifiedPointCount());
        assertEquals("0.01500000",up.avgNormalizedMae());
        assertEquals("0.02250000",up.avgBaselineNormalizedMae());
        assertTrue(up.insufficient());
        assertEquals("样本不足（少于10条），仅列统计，不作优劣判断",up.note());
        assertEquals("DOWN",down.marketState());
        assertEquals("弱势",down.marketStateLabel());
        assertEquals(1,down.sampleCount());
        assertEquals(4,down.verifiedPointCount());
        assertEquals("0.03000000",down.avgNormalizedMae());
        assertEquals("0.03000000",down.avgBaselineNormalizedMae());
        assertTrue(down.insufficient());
        // 只读：不写入任何表。
        assertEquals(6,jdbc.queryForObject("select count(*) from forecast_request",Integer.class));
        assertEquals(6,jdbc.queryForObject("select count(*) from forecast_verification_version",Integer.class));
    }
}
