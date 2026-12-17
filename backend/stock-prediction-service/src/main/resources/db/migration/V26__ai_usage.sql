CREATE TABLE ai_usage_event (
 event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 occurred_at TIMESTAMP(3) NOT NULL,
 kind VARCHAR(32) NOT NULL,
 outcome VARCHAR(16) NOT NULL,
 external_request TINYINT(1) NOT NULL,
 cache_hit TINYINT(1) NOT NULL,
 duration_ms BIGINT NOT NULL,
 prompt_tokens INT NULL,
 completion_tokens INT NULL,
 total_tokens INT NULL,
 model VARCHAR(128) NULL,
 error_code VARCHAR(64) NULL,
 PRIMARY KEY(event_id),
 KEY ix_ai_usage_occurred(occurred_at),
 KEY ix_ai_usage_kind(occurred_at,kind),
 KEY ix_ai_usage_outcome(occurred_at,outcome),
 KEY ix_ai_usage_error(occurred_at,error_code),
 CONSTRAINT chk_ai_usage_kind CHECK(kind IN ('STOCK_ANALYSIS','PREDICTION_EXPLANATION','COMPARISON_EXPLANATION','STOCK_QUESTION','PORTFOLIO_QUESTION','QUICK_COMPARISON')),
 CONSTRAINT chk_ai_usage_outcome CHECK(outcome IN ('SUCCESS','FAILED','CACHE_HIT')),
 CONSTRAINT chk_ai_usage_flags CHECK(external_request IN (0,1) AND cache_hit IN (0,1)),
 CONSTRAINT chk_ai_usage_outcome_flags CHECK(
  (outcome='CACHE_HIT' AND cache_hit=1 AND external_request=0 AND error_code IS NULL AND prompt_tokens IS NULL AND completion_tokens IS NULL AND total_tokens IS NULL)
  OR (outcome='SUCCESS' AND cache_hit=0 AND external_request=1 AND error_code IS NULL)
  OR (outcome='FAILED' AND cache_hit=0 AND error_code IS NOT NULL)
 ),
 CONSTRAINT chk_ai_usage_duration CHECK(duration_ms>=0),
 CONSTRAINT chk_ai_usage_tokens CHECK((prompt_tokens IS NULL OR prompt_tokens>=0) AND (completion_tokens IS NULL OR completion_tokens>=0) AND (total_tokens IS NULL OR total_tokens>=0)),
 CONSTRAINT chk_ai_usage_error CHECK(error_code IS NULL OR CHAR_LENGTH(error_code) BETWEEN 1 AND 64)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
