ALTER TABLE akshare_watchlist_candidate ADD COLUMN version_id CHAR(36);
UPDATE akshare_watchlist_candidate SET version_id = LOWER(UUID()) WHERE version_id IS NULL;
ALTER TABLE akshare_watchlist_candidate
    MODIFY version_id CHAR(36) NOT NULL,
    ADD UNIQUE KEY uk_akshare_watchlist_candidate_version (version_id);
