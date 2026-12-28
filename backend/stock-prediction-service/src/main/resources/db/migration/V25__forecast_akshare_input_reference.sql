ALTER TABLE forecast_request
    ADD COLUMN akshare_candidate_version_id CHAR(36) NULL,
    ADD COLUMN akshare_source_payload_hash CHAR(64) NULL,
    ADD CONSTRAINT ck_forecast_akshare_reference_pair
        CHECK ((akshare_candidate_version_id IS NULL) = (akshare_source_payload_hash IS NULL));
