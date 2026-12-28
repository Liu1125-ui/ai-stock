CREATE TABLE simulation_account (
 user_id CHAR(36) NOT NULL,
 initial_cash_fen BIGINT NULL,
 revision BIGINT NOT NULL DEFAULT 0,
 created_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(initial_cash_fen IS NULL OR initial_cash_fen > 0),
 CHECK(revision >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
