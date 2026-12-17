CREATE TABLE simulation_archive (
 archive_id CHAR(36) NOT NULL,
 user_id CHAR(36) NOT NULL,
 request_id CHAR(36) NOT NULL,
 request_hash CHAR(64) NOT NULL,
 initial_cash_fen BIGINT NULL,
 trade_count INT NOT NULL,
 effective_trade_count INT NOT NULL,
 snapshot_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(archive_id),
 UNIQUE KEY uk_sim_archive_request(user_id,request_id),
 KEY ix_sim_archive_user(user_id,created_at),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(trade_count>=0),
 CHECK(effective_trade_count>=0),
 CHECK(effective_trade_count<=trade_count)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
