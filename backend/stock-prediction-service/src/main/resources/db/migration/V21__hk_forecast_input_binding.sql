ALTER TABLE forecast_request
    ADD COLUMN hk_input_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN hk_input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT ck_forecast_hk_binding CHECK (
        (hk_input_version_id IS NULL AND hk_input_hash IS NULL)
        OR (instrument_id = 'HK00700' AND hk_input_version_id IS NOT NULL AND hk_input_hash IS NOT NULL)
    );
