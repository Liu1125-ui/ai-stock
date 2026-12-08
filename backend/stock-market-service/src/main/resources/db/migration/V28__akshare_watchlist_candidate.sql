CREATE TABLE akshare_watchlist_candidate (
    instrument_id VARCHAR(64) NOT NULL,
    target_date DATE NOT NULL,
    operation_id VARCHAR(128) NOT NULL,
    source_hash CHAR(64) NOT NULL,
    candidate_json JSON NOT NULL,
    prepared_at DATETIME(3) NOT NULL,
    PRIMARY KEY(instrument_id,target_date),
    UNIQUE KEY uk_akshare_watchlist_candidate_operation(operation_id)
);
