CREATE TABLE user_preference (
 user_id CHAR(36) NOT NULL,
 home_mode VARCHAR(16) NOT NULL DEFAULT 'BEGINNER',
 explanation_style VARCHAR(12) NOT NULL DEFAULT 'PLAIN',
 onboarding_state VARCHAR(12) NOT NULL DEFAULT 'PENDING',
 revision BIGINT NOT NULL DEFAULT 0,
 updated_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(home_mode IN ('BEGINNER','PRO','HOLDINGS','RESEARCH')),
 CHECK(explanation_style IN ('PLAIN','PRO')),
 CHECK(onboarding_state IN ('PENDING','SAVED','SKIPPED')),
 CHECK(revision>=0)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE risk_quiz_attempt (
 user_id CHAR(36) NOT NULL,
 attempt_id CHAR(36) NOT NULL,
 quiz_version VARCHAR(24) NOT NULL,
 score INT NOT NULL,
 level VARCHAR(16) NOT NULL,
 answers_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,attempt_id),
 KEY ix_risk_quiz_history(user_id,created_at),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(score BETWEEN 0 AND 100),
 CHECK(level IN ('CONSERVATIVE','BALANCED','AGGRESSIVE'))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE learning_favorite (
 user_id CHAR(36) NOT NULL,
 article_id VARCHAR(64) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,article_id),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE learning_quiz_attempt (
 user_id CHAR(36) NOT NULL,
 attempt_id CHAR(36) NOT NULL,
 quiz_version VARCHAR(24) NOT NULL,
 total INT NOT NULL,
 correct_count INT NOT NULL,
 answers_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(user_id,attempt_id),
 KEY ix_learning_quiz_history(user_id,created_at),
 FOREIGN KEY(user_id) REFERENCES user_account(user_id),
 CHECK(total>0),
 CHECK(correct_count BETWEEN 0 AND total)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
