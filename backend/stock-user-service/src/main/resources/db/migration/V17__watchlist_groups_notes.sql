CREATE TABLE watchlist_group_member (
 user_id CHAR(36) NOT NULL,
 group_name VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 instrument_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,group_name,instrument_id),
 KEY ix_watchlist_group_member_stock(user_id,instrument_id),
 CONSTRAINT fk_watchlist_group_member_entry FOREIGN KEY(user_id,instrument_id)
  REFERENCES watchlist(user_id,instrument_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

INSERT INTO watchlist_group_member(user_id,group_name,instrument_id,created_at)
SELECT user_id,label,instrument_id,NOW(3) FROM watchlist_label WHERE label IS NOT NULL AND label <> '';

CREATE TABLE watchlist_note (
 id BIGINT NOT NULL AUTO_INCREMENT,
 user_id CHAR(36) NOT NULL,
 note_id CHAR(36) NOT NULL,
 instrument_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 body VARCHAR(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 prediction_id CHAR(36) NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(id),
 UNIQUE KEY uk_watchlist_note_request(user_id,note_id),
 KEY ix_watchlist_note_stock(user_id,instrument_id,id),
 CONSTRAINT fk_watchlist_note_user FOREIGN KEY(user_id) REFERENCES user_account(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
