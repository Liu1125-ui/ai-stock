-- P2-4: Extend alert_rule condition_code check constraint and add cost-basis/trailing snapshot columns.
-- All new columns are nullable so existing 4-condition rules and trigger histories stay 100% intact.

ALTER TABLE alert_rule
  ADD COLUMN reference_price DECIMAL(20,6) NULL AFTER threshold_value,
  ADD COLUMN peak_close DECIMAL(20,6) NULL AFTER reference_price,
  ADD COLUMN peak_trade_date DATE NULL AFTER peak_close;

-- Safely locate and drop the unnamed V2 CHECK constraint on condition_code without hardcoding MySQL's auto name.
SET @old_chk := (
  SELECT tc.CONSTRAINT_NAME
  FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
  JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc
    ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
   AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
  WHERE tc.TABLE_SCHEMA = DATABASE()
    AND tc.TABLE_NAME = 'alert_rule'
    AND tc.CONSTRAINT_TYPE = 'CHECK'
    AND cc.CHECK_CLAUSE LIKE '%PRICE_ABOVE%'
  LIMIT 1
);
SET @drop_sql := IF(@old_chk IS NOT NULL,
  CONCAT('ALTER TABLE alert_rule DROP CHECK `', @old_chk, '`'),
  'SELECT 1');
PREPARE stmt FROM @drop_sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE alert_rule
  ADD CONSTRAINT chk_alert_rule_condition_v2 CHECK (
    condition_code IN (
      'PRICE_ABOVE', 'PRICE_BELOW', 'DAILY_RISE', 'DAILY_FALL',
      'ABOVE_MA20', 'BELOW_MA20', 'ABOVE_MA60', 'BELOW_MA60',
      'AMOUNT_SURGE', 'COST_GAIN_PCT', 'COST_LOSS_PCT'
    )
  ),
  ADD CONSTRAINT chk_alert_rule_ref_price CHECK (reference_price IS NULL OR reference_price > 0),
  ADD CONSTRAINT chk_alert_rule_peak_close CHECK (peak_close IS NULL OR peak_close > 0);
