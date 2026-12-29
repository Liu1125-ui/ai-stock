CREATE TABLE closing_preference (
 owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 enabled BOOLEAN NOT NULL, mail BOOLEAN NOT NULL, revision CHAR(36) NOT NULL,
 next_check DATETIME(3) NOT NULL, last_state VARCHAR(24) NOT NULL,
 KEY ix_closing_due(enabled,next_check)
);
CREATE TABLE closing_digest (
 owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 trade_day DATE NOT NULL, body TEXT NOT NULL, updated_at DATETIME(3) NOT NULL,
 delivery VARCHAR(20) NOT NULL DEFAULT 'NONE',
 PRIMARY KEY(owner_id,trade_day)
);
