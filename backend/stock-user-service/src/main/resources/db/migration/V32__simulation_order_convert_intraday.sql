ALTER TABLE simulation_order
    ADD COLUMN converted_from_mode VARCHAR(16) NULL,
    ADD COLUMN converted_to_intraday_at DATETIME(3) NULL,
    DROP CHECK chk_sim_intraday_sell,
    DROP CHECK chk_sim_intraday_buy,
    ADD CONSTRAINT chk_sim_converted_from_mode CHECK (
        converted_from_mode IS NULL OR (converted_from_mode = 'NEXT_OPEN' AND converted_to_intraday_at IS NOT NULL)
    ),
    ADD CONSTRAINT chk_sim_intraday_sell CHECK (
        intraday_sell = FALSE OR (
            side = -1 AND target_date IS NOT NULL AND (
                target_date = submitted_date OR (converted_from_mode = 'NEXT_OPEN' AND target_date >= submitted_date)
            )
        )
    ),
    ADD CONSTRAINT chk_sim_intraday_buy CHECK (
        intraday_buy = FALSE OR (
            side = 1 AND target_date IS NOT NULL AND (
                target_date = submitted_date OR (converted_from_mode = 'NEXT_OPEN' AND target_date >= submitted_date)
            )
        )
    );
