ALTER TABLE simulation_trade
 ADD COLUMN prediction_id CHAR(36) NULL,
 ADD COLUMN prediction_origin_date DATE NULL,
 ADD COLUMN prediction_model_version_id VARCHAR(64) NULL,
 ADD COLUMN prediction_reason VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
 ADD COLUMN prediction_recorded_at DATETIME(3) NULL,
 ADD CONSTRAINT ck_sim_trade_prediction CHECK (
  (prediction_id IS NULL AND prediction_origin_date IS NULL AND prediction_model_version_id IS NULL AND prediction_reason IS NULL AND prediction_recorded_at IS NULL)
  OR (prediction_id IS NOT NULL AND prediction_origin_date IS NOT NULL AND prediction_model_version_id IS NOT NULL AND prediction_reason IS NOT NULL AND prediction_recorded_at IS NOT NULL)
 )
