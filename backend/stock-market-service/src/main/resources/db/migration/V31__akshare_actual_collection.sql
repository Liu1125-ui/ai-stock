CREATE TABLE akshare_actual_collection (
    instrument_id VARCHAR(64) NOT NULL,
    target_date DATE NOT NULL,
    lease_token CHAR(36) NOT NULL,
    lease_until DATETIME(3) NOT NULL,
    PRIMARY KEY (instrument_id, target_date)
);
