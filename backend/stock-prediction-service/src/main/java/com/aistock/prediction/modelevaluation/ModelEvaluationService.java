package com.aistock.prediction.modelevaluation;

import static com.aistock.prediction.modelevaluation.ModelEvaluationRecords.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** F 批 29/32 模型对照与适用范围只读服务：只读预测库既有模型登记与验证快照，不写库、不新增迁移。 */
@Service
public class ModelEvaluationService {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public ModelEvaluationService(JdbcTemplate db,ObjectMapper json){
        this.db=db;this.json=json;
    }

    public ComparisonView comparison(){
        List<ModelComparisonSupport.RawModelRow> rows=db.query(
                "SELECT model_id,artifact_id,manifest_hash,manifest_json,evaluation_json,created_at FROM model_version "
                        +"WHERE status='PUBLISHED' ORDER BY created_at,model_id",
                (rs,n)->new ModelComparisonSupport.RawModelRow(rs.getString("model_id"),rs.getString("artifact_id"),
                        rs.getString("manifest_hash"),rs.getString("manifest_json"),rs.getString("evaluation_json"),
                        rs.getTimestamp("created_at").toInstant().toString()));
        return ModelComparisonSupport.build(rows,json);
    }

    public ApplicabilityView applicability(){
        List<ModelApplicabilitySupport.VerifiedRow> rows=db.query(
                "SELECT f.prediction_id,f.model_id,m.artifact_id,f.snapshot_json,v.evaluation_json "
                        +"FROM forecast_request f "
                        +"JOIN forecast_verification_head h ON h.prediction_id=f.prediction_id "
                        +"JOIN forecast_verification_version v ON v.prediction_id=f.prediction_id AND v.version_id=h.current_version_id "
                        +"JOIN model_version m ON m.model_id=f.model_id "
                        +"WHERE f.state='SUCCEEDED' ORDER BY f.created_at DESC,f.prediction_id DESC LIMIT 500",
                (rs,n)->new ModelApplicabilitySupport.VerifiedRow(rs.getString("prediction_id"),rs.getString("model_id"),
                        rs.getString("artifact_id"),rs.getString("snapshot_json"),rs.getString("evaluation_json")));
        return ModelApplicabilitySupport.build(rows,json,MIN_SAMPLES);
    }
}
