CREATE TABLE technical_subscription (
 owner_id CHAR(36) NOT NULL, stock CHAR(8) NOT NULL, revision CHAR(36) NOT NULL,
 since_day DATE NOT NULL, checked_at DATETIME(3), trade_day DATE, result_code VARCHAR(24) NOT NULL,
 PRIMARY KEY(owner_id,stock), KEY ix_due(checked_at,stock)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
CREATE TABLE technical_signal (
 owner_id CHAR(36) NOT NULL, stock CHAR(8) NOT NULL, trade_day DATE NOT NULL,
 result_code VARCHAR(24) NOT NULL, source_version VARCHAR(128) NOT NULL,
 PRIMARY KEY(owner_id,stock,trade_day), KEY ix_signals(owner_id,trade_day)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
