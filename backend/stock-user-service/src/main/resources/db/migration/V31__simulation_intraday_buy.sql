ALTER TABLE simulation_order
    ADD COLUMN intraday_buy BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_sim_intraday_buy CHECK (
        intraday_buy = FALSE OR (side = 1 AND target_date IS NOT NULL AND target_date = submitted_date)
    ),
    ADD INDEX ix_sim_intraday_buy_due (intraday_buy, status, target_date);
