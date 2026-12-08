CREATE TABLE expanded_daily_version (
    version_id CHAR(36) PRIMARY KEY,
    instrument_id VARCHAR(64) NOT NULL,
    content_hash CHAR(64) NOT NULL,
    fetched_at DATETIME(3) NOT NULL,
    first_trade_date DATE NOT NULL,
    last_trade_date DATE NOT NULL,
    close_price DECIMAL(20,6) NOT NULL,
    bars JSON NOT NULL,
    UNIQUE KEY uk_expanded_daily_content(instrument_id, content_hash)
);
CREATE TABLE expanded_daily_head (
    instrument_id VARCHAR(64) PRIMARY KEY,
    version_id CHAR(36),
    checked_at DATETIME(3),
    last_error_code VARCHAR(64),
    FOREIGN KEY (version_id) REFERENCES expanded_daily_version(version_id)
);
