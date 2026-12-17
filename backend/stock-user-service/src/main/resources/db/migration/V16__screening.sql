CREATE TABLE screening_plan (
 user_id CHAR(36) NOT NULL,
 plan_id CHAR(36) NOT NULL,
 name VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 rules_json VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 model_only BOOLEAN NOT NULL DEFAULT FALSE,
 created_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,plan_id),
 UNIQUE KEY uk_screening_plan_name(user_id,name),
 CONSTRAINT fk_screening_plan_user FOREIGN KEY(user_id) REFERENCES user_account(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE screening_run (
 user_id CHAR(36) NOT NULL,
 run_id CHAR(36) NOT NULL,
 plan_id CHAR(36) NULL,
 plan_name VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
 rules_json VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 model_only BOOLEAN NOT NULL DEFAULT FALSE,
 trade_date DATE NOT NULL,
 scanned INT NOT NULL,
 participated INT NOT NULL,
 missing INT NOT NULL,
 failed INT NOT NULL DEFAULT 0,
 hit_count INT NOT NULL,
 hits_json MEDIUMTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,run_id),
 KEY ix_screening_run_owner_date(user_id,created_at,run_id),
 KEY ix_screening_run_plan(user_id,plan_id),
 CONSTRAINT fk_screening_run_user FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CONSTRAINT ck_screening_run_counts CHECK (scanned >= 0 AND participated >= 0 AND missing >= 0 AND failed >= 0 AND hit_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
