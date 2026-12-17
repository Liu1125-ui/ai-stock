CREATE TABLE simulation_order (
 order_id CHAR(36) NOT NULL,
 user_id CHAR(36) NOT NULL,
 instrument_id CHAR(8) NOT NULL,
 side TINYINT NOT NULL,
 qty INT NOT NULL,
 limit_price_fen INT NOT NULL,
 fee_upper_fen INT NOT NULL DEFAULT 0,
 reserve_cash_fen BIGINT NOT NULL DEFAULT 0,
 status VARCHAR(16) NOT NULL,
 reason_code VARCHAR(32) NULL,
 reason VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
 submitted_date DATE NOT NULL,
 target_date DATE NULL,
 filled_trade_seq INT NULL,
 filled_price_fen INT NULL,
 filled_fee_fen INT NULL,
 filled_at DATETIME(3) NULL,
 created_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 PRIMARY KEY(order_id),
 KEY ix_sim_order_user(user_id,created_at),
 KEY ix_sim_order_due(status,target_date),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(side IN (1,-1)),
 CHECK(qty > 0),
 CHECK(limit_price_fen > 0),
 CHECK(status IN ('PENDING','FILLED','CANCELLED','EXPIRED','NEEDS_REVIEW')),
 CHECK((side=1 AND reserve_cash_fen > 0 AND fee_upper_fen >= 0) OR (side=-1 AND reserve_cash_fen = 0 AND fee_upper_fen = 0)),
 CHECK(
  (status='FILLED' AND filled_trade_seq IS NOT NULL AND filled_price_fen IS NOT NULL AND filled_fee_fen IS NOT NULL AND filled_at IS NOT NULL)
  OR (status<>'FILLED' AND filled_trade_seq IS NULL AND filled_price_fen IS NULL AND filled_fee_fen IS NULL AND filled_at IS NULL)
 )
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
