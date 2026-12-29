CREATE TABLE account_notice (
 notice_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 notice_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(32) NOT NULL,
 prediction_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 instrument_id VARCHAR(16) NOT NULL,
 title VARCHAR(120) NOT NULL,
 body VARCHAR(500) NOT NULL,
 details_json LONGTEXT NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 read_at TIMESTAMP(6) NULL,
 UNIQUE KEY uq_account_notice_key(notice_key),
 KEY ix_account_notice_owner(owner_id,created_at,notice_id),
 KEY ix_account_notice_unread(owner_id,read_at,created_at,notice_id),
 CONSTRAINT chk_account_notice_kind CHECK(kind IN ('PREDICTION_COMPLETED','VERIFICATION_UPDATED')),
 CONSTRAINT chk_account_notice_details CHECK(JSON_VALID(details_json))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
