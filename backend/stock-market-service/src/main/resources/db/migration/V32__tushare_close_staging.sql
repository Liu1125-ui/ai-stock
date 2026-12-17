CREATE TABLE tushare_close_stage (
    trade_date DATE PRIMARY KEY,
    state VARCHAR(16) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    attempt_id CHAR(36) NULL,
    lease_until DATETIME(3) NULL,
    next_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    error_code VARCHAR(48) NULL,
    content_hash CHAR(64) NULL,
    row_count INT NULL,
    candidate_json JSON NULL,
    CHECK (state IN ('RUNNING','RETRY_WAIT','STAGED','FAILED')),
    CHECK (attempts BETWEEN 0 AND 3)
);
