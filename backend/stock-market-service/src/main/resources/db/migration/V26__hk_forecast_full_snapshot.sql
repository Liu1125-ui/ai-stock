CREATE TABLE hk_forecast_full_snapshot (
    input_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    source_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_payload TEXT CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    FOREIGN KEY (input_id) REFERENCES hk_forecast_snapshot(input_id)
) ENGINE=InnoDB;