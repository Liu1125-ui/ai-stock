-- H11 A 方案第二阶段：公开源独立历史表（不参与 16/22 当前证监会读取）。
CREATE TABLE public_delisted_security (
    instrument_id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    exchange VARCHAR(8) NOT NULL,
    list_date DATE NULL,
    delist_date DATE NULL,
    delist_date_column VARCHAR(32) NOT NULL,
    source VARCHAR(64) NOT NULL,
    snapshot_id VARCHAR(32) NOT NULL,
    imported_at DATETIME(3) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sw_industry_history (
    snapshot_id VARCHAR(32) NOT NULL,
    symbol VARCHAR(16) NOT NULL,
    exchange VARCHAR(8) NOT NULL,
    start_date DATE NOT NULL,
    industry_code VARCHAR(16) NOT NULL,
    update_time DATE NULL,
    imported_at DATETIME(3) NOT NULL,
    PRIMARY KEY (snapshot_id, symbol, start_date, industry_code),
    KEY ix_sw_history_symbol (symbol, start_date),
    KEY ix_sw_history_code (industry_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sw_industry_node (
    snapshot_id VARCHAR(32) NOT NULL,
    category_code VARCHAR(16) NOT NULL,
    name VARCHAR(128) NOT NULL,
    level_no INT NULL,
    parent_code VARCHAR(16) NULL,
    end_date DATE NULL,
    imported_at DATETIME(3) NOT NULL,
    PRIMARY KEY (snapshot_id, category_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sw_industry_code_map (
    snapshot_id VARCHAR(32) NOT NULL,
    history_code VARCHAR(16) NOT NULL,
    node_code VARCHAR(16) NOT NULL,
    name VARCHAR(128) NOT NULL,
    match_method VARCHAR(16) NOT NULL,
    imported_at DATETIME(3) NOT NULL,
    PRIMARY KEY (snapshot_id, history_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
