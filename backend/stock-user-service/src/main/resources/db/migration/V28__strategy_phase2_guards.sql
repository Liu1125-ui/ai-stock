-- Phase 2 guards: DB-level idempotency for strategy-linked simulation orders & executions, plus eligible_count monitoring.
ALTER TABLE simulation_order
 ADD UNIQUE KEY uk_sim_order_strategy_signal(user_id, strategy_signal_id);

ALTER TABLE strategy_execution
 ADD UNIQUE KEY uk_strategy_exec_order_seq(user_id, order_id, trade_seq);

ALTER TABLE strategy_eval_batch
 ADD COLUMN eligible_count INT NOT NULL DEFAULT 0 AFTER locked_until;
