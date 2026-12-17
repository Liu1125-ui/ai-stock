CREATE TABLE portfolio_ledger (
 user_id CHAR(36) NOT NULL,
 start_date DATE NOT NULL,
 opening_json JSON NOT NULL,
 revision BIGINT NOT NULL DEFAULT 0,
 opened_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(revision>=0)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE portfolio_tx (
 user_id CHAR(36) NOT NULL,
 seq_no INT NOT NULL,
 tx_id CHAR(36) NOT NULL,
 type VARCHAR(12) NOT NULL,
 instrument_id VARCHAR(8) NULL,
 trade_date DATE NOT NULL,
 quantity BIGINT NULL,
 price_fen INT NULL,
 fee_fen BIGINT NOT NULL DEFAULT 0,
 amount_fen BIGINT NOT NULL,
 note VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
 payload_hash CHAR(64) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,seq_no),
 UNIQUE KEY uk_portfolio_tx_id(user_id,tx_id),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(type IN ('BUY','SELL','DIVIDEND','FEE','DEPOSIT','WITHDRAW','CORRECTION')),
 CHECK(seq_no>=1),
 CHECK(amount_fen BETWEEN -100000000000 AND 100000000000),
 CHECK(fee_fen>=0),
 CHECK(quantity IS NULL OR quantity BETWEEN -1000000000 AND 1000000000)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE portfolio_valuation (
 user_id CHAR(36) NOT NULL,
 valuation_date DATE NOT NULL,
 state VARCHAR(12) NOT NULL,
 cash_fen BIGINT NOT NULL,
 market_value_fen BIGINT NULL,
 equity_fen BIGINT NULL,
 positions_json JSON NOT NULL,
 missing_json JSON NOT NULL,
 computed_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,valuation_date),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(state IN ('COMPLETE','INCOMPLETE')),
 CHECK((state='COMPLETE' AND market_value_fen IS NOT NULL AND equity_fen IS NOT NULL)
    OR (state='INCOMPLETE' AND market_value_fen IS NULL AND equity_fen IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
