-- H4 数据治理：证券目录市场/类型/上市退市字段 + 行业分类快照版本登记。
-- 仅补充元数据与版本表，不改变既有行情、预测、数据质量与行业读取口径。
ALTER TABLE instrument
    ADD COLUMN market VARCHAR(8) NULL,
    ADD COLUMN security_type VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN ipo_date DATE NULL,
    ADD COLUMN out_date DATE NULL,
    ADD COLUMN metadata_refreshed_at DATETIME(3) NULL;

UPDATE instrument
SET market = CASE
        WHEN instrument_id LIKE 'DEMO-%' THEN 'DEMO'
        WHEN instrument_id LIKE 'SH%' THEN 'SH'
        WHEN instrument_id LIKE 'SZ%' THEN 'SZ'
        WHEN instrument_id LIKE 'HK%' THEN 'HK'
        ELSE 'OTHER'
    END,
    security_type = CASE
        WHEN demo_only = 1 THEN 'DEMO'
        WHEN instrument_id LIKE 'SHI%' THEN 'INDEX'
        WHEN instrument_id LIKE 'SHE%' OR instrument_id LIKE 'SZE%' THEN 'ETF'
        WHEN instrument_id LIKE 'HK%' THEN 'HK_STOCK'
        WHEN instrument_id REGEXP '^(SH|SZ)[0-9]{6}$' THEN 'STOCK'
        ELSE 'OTHER'
    END;

CREATE TABLE industry_snapshot (
    snapshot_id VARCHAR(80) PRIMARY KEY,
    snapshot_date DATE NOT NULL,
    standard VARCHAR(64) NOT NULL,
    source VARCHAR(32) NOT NULL,
    content_hash CHAR(64) NOT NULL,
    row_count INT NOT NULL,
    directory_count INT NOT NULL,
    matched_count INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    imported_at DATETIME(3) NOT NULL,
    superseded_at DATETIME(3) NULL,
    UNIQUE KEY uq_industry_snapshot_hash (content_hash),
    KEY ix_industry_snapshot_date (snapshot_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE industry_snapshot_member (
    snapshot_id VARCHAR(80) NOT NULL,
    instrument_id VARCHAR(64) NOT NULL,
    effective_date DATE NOT NULL,
    industry_code VARCHAR(16) NOT NULL,
    industry_name VARCHAR(128) NOT NULL,
    standard VARCHAR(64) NOT NULL,
    PRIMARY KEY (snapshot_id, instrument_id),
    KEY ix_industry_member_instrument (instrument_id, snapshot_id),
    CONSTRAINT fk_industry_member_snapshot FOREIGN KEY (snapshot_id) REFERENCES industry_snapshot(snapshot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
