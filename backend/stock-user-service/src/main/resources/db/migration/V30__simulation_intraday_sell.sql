ALTER TABLE simulation_order
    ADD COLUMN intraday_sell BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_sim_intraday_sell CHECK (
        intraday_sell = FALSE OR (side = -1 AND target_date = submitted_date)
    ),
    ADD INDEX ix_sim_intraday_due (intraday_sell, status, target_date);
