CREATE INDEX ix_task_claim_priority ON scheduled_task(state, next_at, daily_priority);
