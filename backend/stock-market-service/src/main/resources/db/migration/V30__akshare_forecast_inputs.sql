CREATE TABLE akshare_forecast_input (
    input_version_id CHAR(36) NOT NULL PRIMARY KEY,
    candidate_version_id CHAR(36) NOT NULL,
    source_payload_hash CHAR(64) NOT NULL,
    UNIQUE KEY uk_akshare_forecast_input_candidate (candidate_version_id),
    CONSTRAINT fk_akshare_forecast_input_candidate
        FOREIGN KEY (candidate_version_id) REFERENCES akshare_watchlist_candidate(version_id)
);
