-- G 批 34/35：收盘复盘偏好开关、结构化指标与每周汇总所需字段。仅追加列，旧行按默认值兼容。
ALTER TABLE closing_preference
 ADD COLUMN simulation BOOLEAN NOT NULL DEFAULT FALSE,
 ADD COLUMN verification BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE closing_digest
 ADD COLUMN covered INT NULL,
 ADD COLUMN total INT NULL,
 ADD COLUMN up_count INT NULL,
 ADD COLUMN down_count INT NULL,
 ADD COLUMN flat_count INT NULL,
 ADD COLUMN alerts INT NULL,
 ADD COLUMN verification_state VARCHAR(24) NULL,
 ADD COLUMN verified_points INT NULL,
 ADD COLUMN verified_full INT NULL,
 ADD COLUMN verified_partial INT NULL,
 ADD COLUMN verified_unverified INT NULL,
 ADD COLUMN simulation_state VARCHAR(24) NULL,
 ADD COLUMN simulation_reason VARCHAR(200) NULL,
 ADD COLUMN simulation_equity_fen BIGINT NULL,
 ADD COLUMN simulation_return_percent DECIMAL(18,6) NULL,
 ADD COLUMN simulation_realized_fen BIGINT NULL,
 ADD COLUMN simulation_net_flow_fen BIGINT NULL;
