ALTER TABLE simulation_order
  ADD COLUMN strategy_id CHAR(36) NULL,
  ADD COLUMN strategy_version INT NULL,
  ADD COLUMN strategy_signal_id CHAR(36) NULL,
  ADD KEY ix_sim_order_strategy(user_id, strategy_id);

ALTER TABLE strategy_execution
  ADD COLUMN instrument_id VARCHAR(16) NULL,
  ADD COLUMN tier_key VARCHAR(40) NULL,
  ADD KEY ix_strat_exec_inst(user_id, strategy_id, instrument_id, trade_date);

ALTER TABLE backtest_strategy
  DROP CHECK chk_backtest_strategy_kind_v2;

ALTER TABLE backtest_strategy
  ADD CONSTRAINT chk_backtest_strategy_kind_v3 CHECK (
    kind IN ('BUY_HOLD', 'DUAL_MA', 'MACD_CROSS', 'RSI_REVERSION', 'BOLL_BREAK', 'CUSTOM_STRATEGY')
  );

