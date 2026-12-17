package com.aistock.user.announcement;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.user.support.AuthDatabaseFixture;
import java.sql.Timestamp;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * H 批 V21→V22：保留既有账号、自选、反馈与旧审计数据；新增通知/操作两表；旧 user_audit 的 target_id 外键被移除
 * （保留列、数据与 ix_audit_target 索引），operator_id 外键保留；公告审计 target=公告编号可写；约束拒绝非法记录；
 * 重复启动 0 迁移。
 */
@Tag("mysql")
class AnnouncementMigrationMysqlTest {
    private static final String HASH = "a".repeat(64);

    private static void insertAnnouncement(JdbcTemplate jdbc, String id, String title, String body, String category, String status,
                                           int pinned, long revision, Timestamp publishedAt, String createdBy, String updatedBy) {
        jdbc.update("INSERT INTO announcement(announcement_id,title,body,category,status,pinned,revision,published_at,created_by,updated_by,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,now(3),now(3))",
                id, title, body, category, status, pinned, revision, publishedAt, createdBy, updatedBy);
    }

    private static void insertAction(JdbcTemplate jdbc, String actionId, String announcementId, String actorId, String action,
                                     String fromStatus, String toStatus, String traceId, String requestId, String requestHash) {
        jdbc.update("INSERT INTO announcement_action(action_id,announcement_id,actor_id,action,from_status,to_status,trace_id,request_id,request_hash,created_at) VALUES (?,?,?,?,?,?,?,?,?,now(3))",
                actionId, announcementId, actorId, action, fromStatus, toStatus, traceId, requestId, requestHash);
    }

    private static int count(JdbcTemplate jdbc, String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    @Test void upgradesV21ToV22PreservingDataDroppingAuditTargetFkAndEnforcingConstraints() {
        var f = new AuthDatabaseFixture();
        var jdbc = f.jdbc();
        assertEquals("stock_user_test", jdbc.queryForObject("select database()", String.class));
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("21").load().migrate();

        // V21 既有数据：账号、自选、反馈工单/消息/动作与 target=用户的历史审计行。
        UUID owner = UUID.fromString("99999999-9999-9999-9999-999999999999");
        UUID admin = UUID.fromString("88888888-8888-8888-8888-888888888888");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                owner.toString(), owner + "@example.com", owner + "@example.com");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','ADMIN','ENABLED','fixture',1,now(3))",
                admin.toString(), admin + "@example.com", admin + "@example.com");
        jdbc.update("INSERT INTO watchlist(user_id,instrument_id,created_at) VALUES (?,?,now(3))", owner.toString(), "SZ000002");
        String ticketId = UUID.randomUUID().toString();
        String feedbackRequest = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO feedback_ticket(ticket_id,owner_id,subject,category,status,revision,created_at,updated_at) VALUES (?,?,?,?,?,?,now(3),now(3))",
                ticketId, owner.toString(), "无法查看自选列表", "BUG", "OPEN", 1L);
        jdbc.update("INSERT INTO feedback_message(message_id,ticket_id,author_id,author_role,body,created_at) VALUES (?,?,?,'USER',?,now(3))",
                UUID.randomUUID().toString(), ticketId, owner.toString(), "列表为空\n请检查");
        jdbc.update("INSERT INTO feedback_action(action_id,ticket_id,actor_id,actor_role,action,from_status,to_status,trace_id,request_id,created_at) VALUES (?,?,?,'USER','CREATE',NULL,'OPEN','trace-old-0001',?,now(3))",
                UUID.randomUUID().toString(), ticketId, owner.toString(), feedbackRequest);
        String oldAuditId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) VALUES (?,?,?,'ACCOUNT_STATUS','SUCCESS','trace-old-0001',now(3))",
                oldAuditId, admin.toString(), owner.toString());

        for (String table : new String[]{"announcement", "announcement_action"}) {
            assertEquals(0, count(jdbc, "select count(*) from information_schema.tables where table_schema=database() and table_name=?", table), table + " should not exist before V22");
        }
        assertEquals(1, count(jdbc, "select count(*) from information_schema.KEY_COLUMN_USAGE where table_schema=database() and table_name='user_audit' and column_name='target_id' and referenced_table_name='user_account'"));
        assertEquals(1, count(jdbc, "select count(*) from flyway_schema_history where success=1 and version='21'"));

        // V21→V22：只执行 1 个迁移。
        var latest = Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(1, latest.migrate().migrationsExecuted);
        assertEquals(1, count(jdbc, "select count(*) from flyway_schema_history where success=1 and version='22'"));
        for (String table : new String[]{"announcement", "announcement_action"}) {
            assertEquals(1, count(jdbc, "select count(*) from information_schema.tables where table_schema=database() and table_name=?", table), table + " should exist after V22");
        }
        // 既有数据保留。
        assertEquals(1, count(jdbc, "select count(*) from user_account where user_id=?", owner.toString()));
        assertEquals(1, count(jdbc, "select count(*) from watchlist where user_id=? and instrument_id='SZ000002'", owner.toString()));
        assertEquals(1, count(jdbc, "select count(*) from feedback_ticket where ticket_id=?", ticketId));
        assertEquals(1, count(jdbc, "select count(*) from feedback_message where ticket_id=?", ticketId));
        assertEquals(1, count(jdbc, "select count(*) from feedback_action where ticket_id=? and action='CREATE'", ticketId));
        assertEquals(1, count(jdbc, "select count(*) from user_audit where audit_id=? and target_id=? and trace_id='trace-old-0001'", oldAuditId, owner.toString()));

        // 兼容性变更：user_audit.target_id 外键已移除；operator_id 外键与 ix_audit_target 索引保留。
        assertEquals(0, count(jdbc, "select count(*) from information_schema.KEY_COLUMN_USAGE where table_schema=database() and table_name='user_audit' and column_name='target_id' and referenced_table_name is not null"));
        assertEquals(1, count(jdbc, "select count(*) from information_schema.KEY_COLUMN_USAGE where table_schema=database() and table_name='user_audit' and column_name='operator_id' and referenced_table_name='user_account'"));
        assertEquals(1, count(jdbc, "select count(distinct index_name) from information_schema.STATISTICS where table_schema=database() and table_name='user_audit' and index_name='ix_audit_target'"));

        // 公告审计 target=公告编号（不在 user_account 中）可写入；旧审计行仍在。
        String announcementId = UUID.randomUUID().toString();
        insertAnnouncement(jdbc, announcementId, "系统维护通知", "第一行\n第二行", "MAINTENANCE", "DRAFT", 1, 1L, null, admin.toString(), admin.toString());
        String auditId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) VALUES (?,?,?,'ANNOUNCEMENT_CREATE','SUCCESS','trace-audit-0001',now(3))",
                auditId, admin.toString(), announcementId);
        assertEquals(1, count(jdbc, "select count(*) from user_audit where target_id=? and action='ANNOUNCEMENT_CREATE' and operator_id=?", announcementId, admin.toString()));
        assertEquals(2, count(jdbc, "select count(*) from user_audit"));
        // operator_id 外键仍生效：未知操作者被拒绝，且不留下脏数据。
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) VALUES (?,?,?,'ANNOUNCEMENT_CREATE','SUCCESS','trace-audit-0002',now(3))",
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), announcementId));
        assertEquals(2, count(jdbc, "select count(*) from user_audit"));

        // 新表可写入中文标题/正文（含换行）与合法动作（CREATE/UPDATE/PUBLISH/OFFLINE 形状）。
        String publishedId = UUID.randomUUID().toString();
        Timestamp publishedAt = Timestamp.from(java.time.Instant.parse("2026-12-17T00:00:00Z"));
        insertAnnouncement(jdbc, publishedId, "已发布公告", "正文\n第二行", "NOTICE", "PUBLISHED", 0, 3L, publishedAt, admin.toString(), admin.toString());
        insertAction(jdbc, UUID.randomUUID().toString(), announcementId, admin.toString(), "CREATE", null, "DRAFT", "trace-create-0001", UUID.randomUUID().toString(), HASH);
        insertAction(jdbc, UUID.randomUUID().toString(), announcementId, admin.toString(), "UPDATE", "DRAFT", "DRAFT", "trace-update-0001", UUID.randomUUID().toString(), HASH);
        insertAction(jdbc, UUID.randomUUID().toString(), announcementId, admin.toString(), "PUBLISH", "DRAFT", "PUBLISHED", "trace-publish-0001", UUID.randomUUID().toString(), HASH);
        insertAction(jdbc, UUID.randomUUID().toString(), publishedId, admin.toString(), "OFFLINE", "PUBLISHED", "OFFLINE", "trace-offline-0001", UUID.randomUUID().toString(), HASH);
        assertEquals("第一行\n第二行", jdbc.queryForObject("select body from announcement where announcement_id=?", String.class, announcementId));
        assertEquals(publishedAt, jdbc.queryForObject("select published_at from announcement where announcement_id=?", Timestamp.class, publishedId));
        assertEquals(4, count(jdbc, "select count(*) from announcement_action where announcement_id in (?,?)", announcementId, publishedId));

        // 约束拒绝非法公告：状态/分类/标题/正文/版本/置顶/发布时间一致性/外键/主键重复。
        String goodId = UUID.randomUUID().toString();
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "ARCHIVED", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NEWS", "DRAFT", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "", "正文", "NOTICE", "DRAFT", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "公".repeat(121), "正文", "NOTICE", "DRAFT", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "", "NOTICE", "DRAFT", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "文".repeat(4001), "NOTICE", "DRAFT", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "DRAFT", 0, 0L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "DRAFT", 0, 1L, publishedAt, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "PUBLISHED", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "OFFLINE", 0, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "DRAFT", 2, 1L, null, admin.toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "DRAFT", 0, 1L, null, UUID.randomUUID().toString(), admin.toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, goodId, "主题", "正文", "NOTICE", "DRAFT", 0, 1L, null, admin.toString(), UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAnnouncement(jdbc, publishedId, "重复主键", "正文", "NOTICE", "DRAFT", 0, 1L, null, admin.toString(), admin.toString()));

        // 约束拒绝非法动作：重复 (actor, requestId)、枚举、状态转换形状、追踪/摘要长度、外键。
        String actorId = admin.toString();
        String existingRequest = jdbc.queryForObject("select request_id from announcement_action where trace_id='trace-create-0001'", String.class);
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "CREATE", null, "DRAFT", "trace-dup-0001", existingRequest, HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "DELETE", null, "DRAFT", "trace-bad-0001", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "PUBLISH", "DRAFT", "OFFLINE", "trace-bad-0002", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "PUBLISH", "PUBLISHED", "PUBLISHED", "trace-bad-0003", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "PUBLISH", null, "PUBLISHED", "trace-bad-0003", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "UPDATE", "DRAFT", "PUBLISHED", "trace-bad-0004", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "CREATE", "DRAFT", "DRAFT", "trace-bad-0005", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "UPDATE", null, "DRAFT", "trace-bad-0006", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "OFFLINE", "DRAFT", "OFFLINE", "trace-bad-0007", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "OFFLINE", null, "OFFLINE", "trace-bad-0007", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "UPDATE", "ARCHIVED", "ARCHIVED", "trace-bad-0008", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "UPDATE", "DRAFT", "DRAFT", "short", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "UPDATE", "DRAFT", "DRAFT", "x".repeat(65), UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, actorId, "UPDATE", "DRAFT", "DRAFT", "trace-bad-0009", UUID.randomUUID().toString(), "a".repeat(63)));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), UUID.randomUUID().toString(), actorId, "CREATE", null, "DRAFT", "trace-bad-0010", UUID.randomUUID().toString(), HASH));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), announcementId, UUID.randomUUID().toString(), "CREATE", null, "DRAFT", "trace-bad-0011", UUID.randomUUID().toString(), HASH));
        // 被拒绝的插入未留下脏数据。
        assertEquals(2, count(jdbc, "select count(*) from announcement"));
        assertEquals(4, count(jdbc, "select count(*) from announcement_action"));

        // 重复 migrate 不重复执行，旧数据、公告与审计保留。
        assertEquals(0, latest.migrate().migrationsExecuted);
        assertEquals(2, count(jdbc, "select count(*) from announcement"));
        assertEquals(4, count(jdbc, "select count(*) from announcement_action"));
        assertEquals(2, count(jdbc, "select count(*) from user_audit"));
        assertEquals(1, count(jdbc, "select count(*) from watchlist where user_id=? and instrument_id='SZ000002'", owner.toString()));
        assertEquals(1, count(jdbc, "select count(*) from feedback_ticket where ticket_id=?", ticketId));
        assertEquals(1, count(jdbc, "select count(*) from user_audit where audit_id=? and target_id=?", oldAuditId, owner.toString()));
        // 再次执行 V22 的“动态外键移除”逻辑等价操作仍安全：已无 target 外键时 info_schema 查询为空（migrate 已 0，直接验证元数据）。
        assertEquals(0, count(jdbc, "select count(*) from information_schema.KEY_COLUMN_USAGE where table_schema=database() and table_name='user_audit' and column_name='target_id' and referenced_table_name is not null"));
    }
}
