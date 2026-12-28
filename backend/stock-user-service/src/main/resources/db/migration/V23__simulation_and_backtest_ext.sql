-- P2-5 & P2-6: Backward-compatible schema extensions for simulation rule_version isolation
-- and extended backtest strategy kinds/parameters.

ALTER TABLE simulation_order
  ADD COLUMN rule_version VARCHAR(32) NOT NULL DEFAULT 'sim-limit-v1' AFTER reason;

ALTER TABLE backtest_strategy
  ADD COLUMN params_ext_json LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL AFTER long_window;

-- Dynamically drop V20 unnamed CHECK constraints referencing kind/BUY_HOLD so this runs cleanly on any MySQL 8.0 DB.
SET @old_kind_chk := (
  SELECT tc.CONSTRAINT_NAME
  FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
  JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc
    ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
   AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
  WHERE tc.TABLE_SCHEMA = DATABASE()
    AND tc.TABLE_NAME = 'backtest_strategy'
    AND tc.CONSTRAINT_TYPE = 'CHECK'
    AND cc.CHECK_CLAUSE LIKE '%BUY_HOLD%'
    AND cc.CHECK_CLAUSE NOT LIKE '%short_window%'
  LIMIT 1
);
SET @drop_kind_sql := IF(@old_kind_chk IS NOT NULL,
  CONCAT('ALTER TABLE backtest_strategy DROP CHECK `', @old_kind_chk, '`'),
  'SELECT 1');
PREPARE stmt1 FROM @drop_kind_sql;
EXECUTE stmt1;
DEALLOCATE PREPARE stmt1;

SET @old_win_chk := (
  SELECT tc.CONSTRAINT_NAME
  FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
  JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc
    ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
   AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
  WHERE tc.TABLE_SCHEMA = DATABASE()
    AND tc.TABLE_NAME = 'backtest_strategy'
    AND tc.CONSTRAINT_TYPE = 'CHECK'
    AND cc.CHECK_CLAUSE LIKE '%short_window%'
  LIMIT 1
);
SET @drop_win_sql := IF(@old_win_chk IS NOT NULL,
  CONCAT('ALTER TABLE backtest_strategy DROP CHECK `', @old_win_chk, '`'),
  'SELECT 1');
PREPARE stmt2 FROM @drop_win_sql;
EXECUTE stmt2;
DEALLOCATE PREPARE stmt2;

ALTER TABLE backtest_strategy
  ADD CONSTRAINT chk_backtest_strategy_kind_v2 CHECK (
    kind IN ('BUY_HOLD', 'DUAL_MA', 'MACD_CROSS', 'RSI_REVERSION', 'BOLL_BREAK')
  ),
  ADD CONSTRAINT chk_backtest_strategy_ext_json CHECK (
    params_ext_json IS NULL OR JSON_VALID(params_ext_json)
  ),
  ADD CONSTRAINT chk_backtest_strategy_window_v2 CHECK (
    (kind = 'DUAL_MA' AND short_window IS NOT NULL AND long_window IS NOT NULL
      AND short_window BETWEEN 2 AND 120 AND long_window BETWEEN 3 AND 250 AND short_window < long_window)
    OR (kind <> 'DUAL_MA' AND short_window IS NULL AND long_window IS NULL)
  );
