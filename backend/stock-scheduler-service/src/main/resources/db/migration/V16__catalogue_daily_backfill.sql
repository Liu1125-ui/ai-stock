CREATE TABLE catalogue_daily_backfill (
    scan_id TINYINT PRIMARY KEY,
    after_id VARCHAR(8) NOT NULL,
    revision BIGINT NOT NULL,
    next_scan_at DATETIME(3) NOT NULL
);

INSERT INTO catalogue_daily_backfill (scan_id, after_id, revision, next_scan_at)
VALUES (1, '', 0, '1970-01-01 00:00:00');
