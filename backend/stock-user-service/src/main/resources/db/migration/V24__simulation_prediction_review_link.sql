-- Phase 1 & Phase 7: Optional review-link metadata on simulation_trade and prediction linkage on simulation_order.
-- All new columns are nullable so existing V14/V15/V23 rows remain valid without rewriting ledger history.

ALTER TABLE simulation_trade
  ADD COLUMN prediction_created_at DATETIME(3) NULL AFTER prediction_recorded_at,
  ADD COLUMN prediction_link_kind VARCHAR(16) NULL AFTER prediction_created_at,
  ADD CONSTRAINT ck_sim_trade_prediction_link_kind CHECK (
    prediction_link_kind IS NULL OR prediction_link_kind IN ('BASIS','UNCERTAIN','POST_HOC')
  );

ALTER TABLE simulation_order
  ADD COLUMN prediction_id CHAR(36) NULL AFTER rule_version,
  ADD COLUMN prediction_origin_date DATE NULL AFTER prediction_id,
  ADD COLUMN prediction_model_version_id VARCHAR(64) NULL AFTER prediction_origin_date,
  ADD COLUMN prediction_reason VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL AFTER prediction_model_version_id,
  ADD COLUMN prediction_created_at DATETIME(3) NULL AFTER prediction_reason,
  ADD COLUMN prediction_link_kind VARCHAR(16) NULL AFTER prediction_created_at,
  ADD CONSTRAINT ck_sim_order_prediction CHECK (
    (prediction_id IS NULL AND prediction_origin_date IS NULL AND prediction_model_version_id IS NULL
      AND prediction_reason IS NULL AND prediction_created_at IS NULL AND prediction_link_kind IS NULL)
    OR (prediction_id IS NOT NULL AND prediction_origin_date IS NOT NULL AND prediction_model_version_id IS NOT NULL
      AND prediction_reason IS NOT NULL AND prediction_created_at IS NOT NULL
      AND prediction_link_kind IN ('BASIS','UNCERTAIN','POST_HOC'))
  );
