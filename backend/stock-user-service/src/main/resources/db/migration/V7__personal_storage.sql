CREATE TABLE watchlist_label (
 user_id CHAR(36) NOT NULL, instrument_id VARCHAR(64) NOT NULL,
 label VARCHAR(16) CHARACTER SET utf8mb4 NOT NULL DEFAULT '', pinned BOOLEAN NOT NULL DEFAULT FALSE,
 PRIMARY KEY(user_id,instrument_id),
 FOREIGN KEY(user_id,instrument_id) REFERENCES watchlist(user_id,instrument_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
CREATE TABLE simulation_trade (
 user_id CHAR(36) NOT NULL, seq_no INT NOT NULL, request_id CHAR(36) NOT NULL,
 instrument_id CHAR(8) NOT NULL, trade_date DATE NOT NULL, qty INT NOT NULL,
 price_fen INT NOT NULL, fee_fen INT NOT NULL,
 PRIMARY KEY(user_id,seq_no), KEY ix_sim_request(user_id,request_id),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
