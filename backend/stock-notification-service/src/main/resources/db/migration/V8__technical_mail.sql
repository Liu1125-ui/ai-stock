ALTER TABLE technical_subscription ADD mail_account BIGINT, ADD mail_since DATE;
ALTER TABLE technical_signal ADD mail_state VARCHAR(20) NOT NULL DEFAULT 'NOT_REQUESTED',
 ADD mail_due TIMESTAMP(6), ADD mail_expiry TIMESTAMP(6), ADD mail_account BIGINT,
 ADD mail_pref BIGINT, ADD mail_rev CHAR(36), ADD mail_attempts INT NOT NULL DEFAULT 0,
 ADD INDEX ix_mail_due(mail_state,mail_due);
