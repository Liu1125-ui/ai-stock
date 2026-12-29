-- Phase 2 Remediation (H06, E07, C06, F09, G05): additive, preserves all historical V26-V28 rows without guessing attribution or fabricating 0.

-- H06 + E07: distinguish legacy unrecorded eligible counts from true 0, and add per-user batch summaries.
ALTER TABLE strategy_eval_batch
 ADD COLUMN owner_user_id CHAR(36) NULL AFTER trigger_source,
 ADD COLUMN eligible_recorded TINYINT(1) NOT NULL DEFAULT 0 AFTER locked_until,
 ADD COLUMN eligible_strategy_count INT NULL AFTER eligible_recorded,
 ADD COLUMN skip_reason VARCHAR(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL AFTER error_summary,
 ADD COLUMN failure_unit VARCHAR(24) NOT NULL DEFAULT 'USER' AFTER skip_reason,
 ADD COLUMN metrics_version VARCHAR(32) NOT NULL DEFAULT 'legacy-pre-v29' AFTER failure_unit;

CREATE TABLE strategy_eval_user_summary (
 batch_id CHAR(36) NOT NULL,
 user_id CHAR(36) NOT NULL,
 trigger_source VARCHAR(24) NOT NULL,
 trade_date DATE NOT NULL,
 state VARCHAR(16) NOT NULL,
 eligible_recorded TINYINT(1) NOT NULL DEFAULT 1,
 eligible_strategy_count INT NULL,
 checked_pair_count INT NOT NULL DEFAULT 0,
 triggered_count INT NOT NULL DEFAULT 0,
 pending_data_count INT NOT NULL DEFAULT 0,
 failed_count INT NOT NULL DEFAULT 0,
 failure_unit VARCHAR(24) NOT NULL DEFAULT 'STRATEGY_PAIR',
 skip_reason VARCHAR(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
 error_summary_safe VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
 duration_ms BIGINT NOT NULL DEFAULT 0,
 metrics_version VARCHAR(32) NOT NULL DEFAULT 'batch-v2',
 started_at DATETIME(3) NOT NULL,
 finished_at DATETIME(3) NULL,
 PRIMARY KEY(batch_id, user_id),
 KEY ix_strat_eval_user_started(user_id, started_at, batch_id),
 CONSTRAINT fk_strat_eval_sum_batch FOREIGN KEY(batch_id) REFERENCES strategy_eval_batch(batch_id),
 CONSTRAINT fk_strat_eval_sum_user FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(state IN ('RUNNING','PENDING_DATA','DONE','PARTIAL','FAILED')),
 CHECK(checked_pair_count >= 0 AND triggered_count >= 0 AND pending_data_count >= 0 AND failed_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

-- C06: track LEFT/RIGHT budget side on orders and executions (NULL on legacy/non-hybrid records; never guessed 50/50).
ALTER TABLE simulation_order
 ADD COLUMN budget_side VARCHAR(12) NULL AFTER strategy_signal_id;

ALTER TABLE strategy_execution
 ADD COLUMN budget_side VARCHAR(12) NULL AFTER tier_key;

-- F09: immutable daily strategy review snapshots (append-only revisions, never overwrite prior snapshot).
CREATE TABLE strategy_daily_review_snapshot (
 snapshot_id CHAR(36) PRIMARY KEY,
 user_id CHAR(36) NOT NULL,
 ledger_scope VARCHAR(12) NOT NULL DEFAULT 'SIM',
 strategy_id CHAR(36) NOT NULL,
 strategy_version INT NOT NULL,
 review_date DATE NOT NULL,
 revision_no INT NOT NULL,
 previous_snapshot_id CHAR(36) NULL,
 revision_reason VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
 state VARCHAR(24) NOT NULL,
 calc_version VARCHAR(32) NOT NULL DEFAULT 'daily-review-v1',
 input_hash CHAR(64) NOT NULL,
 market_version_id VARCHAR(64) NULL,
 summary_json LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 created_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_strat_daily_review(user_id, ledger_scope, strategy_id, strategy_version, review_date, revision_no),
 KEY ix_strat_daily_review_lookup(user_id, strategy_id, review_date, revision_no),
 CONSTRAINT fk_strat_daily_review_strat FOREIGN KEY(user_id, strategy_id, strategy_version)
  REFERENCES investment_strategy_version(user_id, strategy_id, version_no),
 CHECK(ledger_scope IN ('SIM','REAL_READONLY')),
 CHECK(state IN ('WAITING_SETTLEMENT','WAITING_MARKET','PARTIAL_VALUATION','COMPLETE')),
 CHECK(revision_no >= 1),
 CHECK(JSON_VALID(summary_json))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

-- G05: snapshot-bound AI review explanations with idempotency key per user.
CREATE TABLE strategy_ai_explanation (
 explanation_id CHAR(36) PRIMARY KEY,
 user_id CHAR(36) NOT NULL,
 snapshot_id CHAR(36) NOT NULL,
 revision_no INT NOT NULL,
 idempotency_key VARCHAR(128) NOT NULL,
 model_version VARCHAR(64) NULL,
 prompt_version VARCHAR(32) NOT NULL DEFAULT 'review-explain-v1',
 status VARCHAR(24) NOT NULL,
 fact_summary VARCHAR(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 paragraphs_json LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 message VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
 created_at DATETIME(3) NOT NULL,
 UNIQUE KEY uk_strat_ai_exp_idem(user_id, idempotency_key),
 KEY ix_strat_ai_exp_snap(user_id, snapshot_id, created_at),
 CONSTRAINT fk_strat_ai_exp_snap FOREIGN KEY(snapshot_id) REFERENCES strategy_daily_review_snapshot(snapshot_id),
 CHECK(revision_no >= 1),
 CHECK(JSON_VALID(paragraphs_json))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
