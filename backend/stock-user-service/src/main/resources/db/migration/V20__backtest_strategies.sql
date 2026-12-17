CREATE TABLE backtest_strategy (
 user_id CHAR(36) NOT NULL,
 strategy_id CHAR(36) NOT NULL,
 name VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 kind VARCHAR(16) NOT NULL,
 instrument_id VARCHAR(16) NOT NULL,
 start_date DATE NOT NULL,
 end_date DATE NOT NULL,
 initial_capital_fen BIGINT NOT NULL,
 commission_ppm INT NOT NULL,
 min_commission_fen INT NOT NULL,
 stamp_ppm INT NOT NULL,
 transfer_ppm INT NOT NULL,
 slippage_ppm INT NOT NULL,
 short_window INT NULL,
 long_window INT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id, strategy_id),
 KEY ix_backtest_strategy_created(user_id, created_at),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(kind IN ('BUY_HOLD','DUAL_MA')),
 CHECK(initial_capital_fen > 0),
 CHECK(commission_ppm BETWEEN 0 AND 10000),
 CHECK(min_commission_fen BETWEEN 0 AND 100000),
 CHECK(stamp_ppm BETWEEN 0 AND 10000),
 CHECK(transfer_ppm BETWEEN 0 AND 10000),
 CHECK(slippage_ppm BETWEEN 0 AND 10000),
 CHECK((kind='BUY_HOLD' AND short_window IS NULL AND long_window IS NULL)
   OR (kind='DUAL_MA' AND short_window IS NOT NULL AND long_window IS NOT NULL
       AND short_window BETWEEN 2 AND 120 AND long_window BETWEEN 3 AND 250 AND short_window < long_window))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE backtest_run (
 user_id CHAR(36) NOT NULL,
 run_id CHAR(36) NOT NULL,
 strategy_id CHAR(36) NOT NULL,
 request_hash CHAR(64) NOT NULL,
 strategy_json JSON NOT NULL,
 result_json LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id, run_id),
 KEY ix_backtest_run_created(user_id, created_at),
 CONSTRAINT fk_backtest_run_strategy FOREIGN KEY(user_id, strategy_id) REFERENCES backtest_strategy(user_id, strategy_id),
 CONSTRAINT ck_backtest_run_result_json CHECK(JSON_VALID(result_json))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
