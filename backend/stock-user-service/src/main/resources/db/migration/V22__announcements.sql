-- H 批 37 站内公告：公告与操作历史。只追加，不修改既有业务数据。
--
-- 状态机：DRAFT -> PUBLISHED -> OFFLINE -> PUBLISHED；编辑不改变状态；不提供物理删除。
-- 时间一致性：DRAFT 无 published_at；PUBLISHED/OFFLINE 必有 published_at（重新发布时更新为新的发布时间）。
-- request_id 用于创建/编辑/发布/下线幂等（同一操作者下唯一）；request_hash 是请求内容摘要（SHA-256），
-- 用于识别“同一 requestId 被挪用于不同动作/内容”，不保存请求原文。
--
-- 兼容性变更（需在验收记录与回滚说明中标注）：user_audit.target_id 在 V1 中带有指向
-- user_account(user_id) 的外键，而公告审计要求 target_id=公告编号，因此本迁移仅移除该外键
-- （保留 target_id 列、既有审计数据与 ix_audit_target 索引）。使用 information_schema 动态定位
-- 约束名，空库初始化、旧库升级与重复启动均可执行；operator_id 外键保持不变。
-- 回滚注意：旧镜像/旧库需先恢复迁移前备份；移除外键后数据库不再校验 target_id 必须是用户账号。

CREATE TABLE announcement (
 announcement_id CHAR(36) NOT NULL,
 title VARCHAR(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 body TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
 category VARCHAR(16) NOT NULL,
 status VARCHAR(12) NOT NULL,
 pinned BOOLEAN NOT NULL,
 revision BIGINT NOT NULL,
 published_at DATETIME(3) NULL,
 created_by CHAR(36) NOT NULL,
 updated_by CHAR(36) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 updated_at DATETIME(3) NOT NULL,
 PRIMARY KEY(announcement_id),
 KEY ix_announcement_status_updated(status, updated_at, announcement_id),
 KEY ix_announcement_status_pinned_published(status, pinned, published_at, announcement_id),
 KEY ix_announcement_pinned_published(pinned, published_at, announcement_id),
 CONSTRAINT fk_announcement_created_by FOREIGN KEY(created_by) REFERENCES user_account(user_id),
 CONSTRAINT fk_announcement_updated_by FOREIGN KEY(updated_by) REFERENCES user_account(user_id),
 CONSTRAINT ck_announcement_title CHECK(CHAR_LENGTH(title) BETWEEN 1 AND 120),
 CONSTRAINT ck_announcement_body CHECK(CHAR_LENGTH(body) BETWEEN 1 AND 4000),
 CONSTRAINT ck_announcement_category CHECK(category IN ('NOTICE','MAINTENANCE','UPDATE','OTHER')),
 CONSTRAINT ck_announcement_status CHECK(status IN ('DRAFT','PUBLISHED','OFFLINE')),
 CONSTRAINT ck_announcement_pinned CHECK(pinned IN (0,1)),
 CONSTRAINT ck_announcement_revision CHECK(revision >= 1),
 CONSTRAINT ck_announcement_published CHECK((status = 'DRAFT' AND published_at IS NULL) OR (status <> 'DRAFT' AND published_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

CREATE TABLE announcement_action (
 action_id CHAR(36) NOT NULL,
 announcement_id CHAR(36) NOT NULL,
 actor_id CHAR(36) NOT NULL,
 action VARCHAR(16) NOT NULL,
 from_status VARCHAR(12) NULL,
 to_status VARCHAR(12) NOT NULL,
 trace_id VARCHAR(64) NOT NULL,
 request_id CHAR(36) NOT NULL,
 request_hash CHAR(64) NOT NULL,
 created_at DATETIME(3) NOT NULL,
 PRIMARY KEY(action_id),
 UNIQUE KEY uq_announcement_action_request(actor_id, request_id),
 KEY ix_announcement_action_announcement(announcement_id, created_at, action_id),
 CONSTRAINT fk_announcement_action_announcement FOREIGN KEY(announcement_id) REFERENCES announcement(announcement_id),
 CONSTRAINT fk_announcement_action_actor FOREIGN KEY(actor_id) REFERENCES user_account(user_id),
 CONSTRAINT ck_announcement_action_action CHECK(action IN ('CREATE','UPDATE','PUBLISH','OFFLINE')),
 CONSTRAINT ck_announcement_action_to_status CHECK(to_status IN ('DRAFT','PUBLISHED','OFFLINE')),
 CONSTRAINT ck_announcement_action_from_status CHECK(from_status IS NULL OR from_status IN ('DRAFT','PUBLISHED','OFFLINE')),
 CONSTRAINT ck_announcement_action_transition CHECK(
  (action = 'CREATE' AND from_status IS NULL AND to_status = 'DRAFT')
  OR (action = 'UPDATE' AND from_status IS NOT NULL AND from_status = to_status)
  OR (action = 'PUBLISH' AND from_status IS NOT NULL AND from_status IN ('DRAFT','OFFLINE') AND to_status = 'PUBLISHED')
  OR (action = 'OFFLINE' AND from_status IS NOT NULL AND from_status = 'PUBLISHED' AND to_status = 'OFFLINE')
 ),
 CONSTRAINT ck_announcement_action_trace CHECK(CHAR_LENGTH(trace_id) BETWEEN 8 AND 64),
 CONSTRAINT ck_announcement_action_hash CHECK(CHAR_LENGTH(request_hash) = 64)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;

SET @announcement_audit_fk = (
 SELECT CONSTRAINT_NAME
   FROM information_schema.KEY_COLUMN_USAGE
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'user_audit'
    AND COLUMN_NAME = 'target_id'
    AND REFERENCED_TABLE_NAME = 'user_account'
  LIMIT 1
);
SET @announcement_audit_drop = IF(
 @announcement_audit_fk IS NULL,
 'SELECT 1',
 CONCAT('ALTER TABLE user_audit DROP FOREIGN KEY `', @announcement_audit_fk, '`')
);
PREPARE announcement_audit_drop_stmt FROM @announcement_audit_drop;
EXECUTE announcement_audit_drop_stmt;
DEALLOCATE PREPARE announcement_audit_drop_stmt;
