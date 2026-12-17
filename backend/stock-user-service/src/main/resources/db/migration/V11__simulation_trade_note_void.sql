ALTER TABLE simulation_trade
 ADD COLUMN note VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '';

CREATE TABLE simulation_trade_void (
 user_id CHAR(36) NOT NULL,
 seq_no INT NOT NULL,
 request_id CHAR(36) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,seq_no),
 UNIQUE KEY uk_sim_void_request(user_id,request_id),
 FOREIGN KEY(user_id,seq_no) REFERENCES simulation_trade(user_id,seq_no)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
