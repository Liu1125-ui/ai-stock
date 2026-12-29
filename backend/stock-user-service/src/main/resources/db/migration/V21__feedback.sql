-- G 批 36 用户反馈：工单、消息与管理员可追踪操作。只追加，不修改既有表。
-- 状态机：OPEN -> ACCEPTED -> REPLIED -> CLOSED，用户可回复/关闭/重开，管理员可受理/回复/关闭。
-- request_id 用于创建与动作幂等（同一操作者下唯一）；trace_id 记录操作追踪编号。
CREATE TABLE feedback_ticket (
 ticket_id CHAR(36) NOT NULL,
 owner_id CHAR(36) NOT NULL,
 subject VARCHAR(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 category VARCHAR(16) NOT NULL,
 status VARCHAR(12) NOT NULL,
 revision BIGINT NOT NULL,
 created_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 closed_at DATETIME(3) NULL,
 PRIMARY KEY(ticket_id),
 KEY ix_feedback_ticket_owner(owner_id, updated_at, ticket_id),
 KEY ix_feedback_ticket_status(status, updated_at, ticket_id),
 CONSTRAINT fk_feedback_ticket_owner FOREIGN KEY(owner_id) REFERENCES user_account(user_id),
 CONSTRAINT ck_feedback_ticket_subject CHECK(CHAR_LENGTH(subject) BETWEEN 1 AND 120),
 CONSTRAINT ck_feedback_ticket_category CHECK(category IN ('BUG','SUGGESTION','DATA','ACCOUNT','OTHER')),
 CONSTRAINT ck_feedback_ticket_status CHECK(status IN ('OPEN','ACCEPTED','REPLIED','CLOSED')),
 CONSTRAINT ck_feedback_ticket_revision CHECK(revision >= 1),
 CONSTRAINT ck_feedback_ticket_closed CHECK((status = 'CLOSED' AND closed_at IS NOT NULL) OR (status <> 'CLOSED' AND closed_at IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE feedback_message (
 message_id CHAR(36) NOT NULL,
 ticket_id CHAR(36) NOT NULL,
 author_id CHAR(36) NOT NULL,
 author_role VARCHAR(8) NOT NULL,
 body TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(message_id),
 KEY ix_feedback_message_ticket(ticket_id, created_at, message_id),
 CONSTRAINT fk_feedback_message_ticket FOREIGN KEY(ticket_id) REFERENCES feedback_ticket(ticket_id),
 CONSTRAINT fk_feedback_message_author FOREIGN KEY(author_id) REFERENCES user_account(user_id),
 CONSTRAINT ck_feedback_message_role CHECK(author_role IN ('USER','ADMIN')),
 CONSTRAINT ck_feedback_message_body CHECK(CHAR_LENGTH(body) BETWEEN 1 AND 2000)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE feedback_action (
 action_id CHAR(36) NOT NULL,
 ticket_id CHAR(36) NOT NULL,
 actor_id CHAR(36) NOT NULL,
 actor_role VARCHAR(8) NOT NULL,
 action VARCHAR(12) NOT NULL,
 from_status VARCHAR(12) NULL,
 to_status VARCHAR(12) NOT NULL,
 trace_id VARCHAR(64) NOT NULL,
 request_id CHAR(36) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(action_id),
 UNIQUE KEY uq_feedback_action_request(actor_id, request_id),
 KEY ix_feedback_action_ticket(ticket_id, created_at, action_id),
 CONSTRAINT fk_feedback_action_ticket FOREIGN KEY(ticket_id) REFERENCES feedback_ticket(ticket_id),
 CONSTRAINT fk_feedback_action_actor FOREIGN KEY(actor_id) REFERENCES user_account(user_id),
 CONSTRAINT ck_feedback_action_actor_role CHECK(actor_role IN ('USER','ADMIN')),
 CONSTRAINT ck_feedback_action_action CHECK(action IN ('CREATE','REPLY','CLOSE','REOPEN','ACCEPT')),
 CONSTRAINT ck_feedback_action_to_status CHECK(to_status IN ('OPEN','ACCEPTED','REPLIED','CLOSED')),
 CONSTRAINT ck_feedback_action_from_status CHECK(from_status IS NULL OR from_status IN ('OPEN','ACCEPTED','REPLIED','CLOSED')),
 CONSTRAINT ck_feedback_action_from_shape CHECK((action = 'CREATE' AND from_status IS NULL) OR (action <> 'CREATE' AND from_status IS NOT NULL)),
 CONSTRAINT ck_feedback_action_trace CHECK(CHAR_LENGTH(trace_id) BETWEEN 8 AND 64)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
