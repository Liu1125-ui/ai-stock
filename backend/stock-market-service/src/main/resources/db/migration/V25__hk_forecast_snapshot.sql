CREATE TABLE hk_forecast_snapshot (
    input_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    instrument_id VARCHAR(16) NOT NULL,
    input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    origin_date DATE NOT NULL,
    window_json JSON NOT NULL,
    calendar_json JSON NOT NULL,
    UNIQUE KEY uk_hk_forecast_content (instrument_id, input_hash)
) ENGINE=InnoDB;

CREATE TABLE hk_forecast_head (
    instrument_id VARCHAR(16) PRIMARY KEY,
    input_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    FOREIGN KEY (input_id) REFERENCES hk_forecast_snapshot(input_id)
) ENGINE=InnoDB;

INSERT INTO hk_forecast_head (instrument_id) VALUES ('HK00700');
