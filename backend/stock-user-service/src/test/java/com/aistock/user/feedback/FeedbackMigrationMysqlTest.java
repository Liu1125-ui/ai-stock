package com.aistock.user.feedback;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** G 批 V20→V21：保留既有账号、自选、偏好、学习与回测数据；反馈三表可用；约束拒绝非法记录；重复启动 0 迁移。 */
@Tag("mysql")
class FeedbackMigrationMysqlTest {
    private static final String[] G_TABLES = {"feedback_ticket", "feedback_message", "feedback_action"};

    private static void insertTicket(JdbcTemplate jdbc, String ticketId, String ownerId, String subject, String category, String status, long revision, boolean closed) {
        if (closed) {
            jdbc.update("INSERT INTO feedback_ticket(ticket_id,owner_id,subject,category,status,revision,created_at,updated_at,closed_at) VALUES (?,?,?,?,?,?,now(3),now(3),now(3))",
                    ticketId, ownerId, subject, category, status, revision);
        } else {
            jdbc.update("INSERT INTO feedback_ticket(ticket_id,owner_id,subject,category,status,revision,created_at,updated_at) VALUES (?,?,?,?,?,?,now(3),now(3))",
                    ticketId, ownerId, subject, category, status, revision);
        }
    }

    private static void insertMessage(JdbcTemplate jdbc, String messageId, String ticketId, String authorId, String authorRole, String body) {
        jdbc.update("INSERT INTO feedback_message(message_id,ticket_id,author_id,author_role,body,created_at) VALUES (?,?,?,?,?,now(3))",
                messageId, ticketId, authorId, authorRole, body);
    }

    private static void insertAction(JdbcTemplate jdbc, String actionId, String ticketId, String actorId, String actorRole,
                                     String action, String fromStatus, String toStatus, String traceId, String requestId) {
        jdbc.update("INSERT INTO feedback_action(action_id,ticket_id,actor_id,actor_role,action,from_status,to_status,trace_id,request_id,created_at) VALUES (?,?,?,?,?,?,?,?,?,now(3))",
                actionId, ticketId, actorId, actorRole, action, fromStatus, toStatus, traceId, requestId);
    }

    @Test void upgradesV20ToV21PreservingExistingDataAndEnforcesConstraints() {
        var f = new AuthDatabaseFixture();
        var jdbc = f.jdbc();
        assertEquals("stock_user_test", jdbc.queryForObject("select database()", String.class));
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("20").load().migrate();

        // V20 既有数据：账号、自选、偏好、学习收藏、F 批回测策略。
        UUID owner = UUID.fromString("99999999-9999-9999-9999-999999999999");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                owner.toString(), owner + "@example.com", owner + "@example.com");
        jdbc.update("INSERT INTO watchlist(user_id,instrument_id,created_at) VALUES (?,?,now(3))", owner.toString(), "SZ000002");
        jdbc.update("INSERT INTO user_preference(user_id,home_mode,explanation_style,onboarding_state,revision,updated_at) VALUES (?,?,?,?,?,now(3))",
                owner.toString(), "HOLDINGS", "PRO", "SAVED", 1);
        jdbc.update("INSERT INTO learning_favorite(user_id,article_id,created_at) VALUES (?,?,now(3))", owner.toString(), "indicator-ma");
        String oldStrategy = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(), oldStrategy, "双均线策略", "DUAL_MA", "SH600030", java.sql.Date.valueOf("2026-01-05"), java.sql.Date.valueOf("2026-01-09"),
                1_000_000L, 100, 500, 1000, 20, 10, 2, 3);
        for (String table : G_TABLES) {
            assertEquals(0, jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?", Integer.class, table), table + " should not exist before V21");
        }
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='20'", Integer.class));

        // V20→V21：只执行 1 个迁移。
        var latest = Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(2, latest.migrate().migrationsExecuted);
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='21'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='22'", Integer.class));
        for (String table : G_TABLES) {
            assertEquals(1, jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?", Integer.class, table), table + " should exist after V21");
        }
        // 既有数据保留。
        assertEquals(1, jdbc.queryForObject("select count(*) from user_account where user_id=?", Integer.class, owner.toString()));
        assertEquals(1, jdbc.queryForObject("select count(*) from watchlist where user_id=? and instrument_id='SZ000002'", Integer.class, owner.toString()));
        assertEquals("HOLDINGS", jdbc.queryForObject("select home_mode from user_preference where user_id=?", String.class, owner.toString()));
        assertEquals(1, jdbc.queryForObject("select count(*) from learning_favorite where user_id=?", Integer.class, owner.toString()));
        assertEquals("双均线策略", jdbc.queryForObject("select name from backtest_strategy where user_id=? and strategy_id=?", String.class, owner.toString(), oldStrategy));

        // 新表可写入中文主题/正文（含换行）与合法动作。
        String openTicket = UUID.randomUUID().toString(), closedTicket = UUID.randomUUID().toString();
        String request1 = UUID.randomUUID().toString(), request2 = UUID.randomUUID().toString();
        insertTicket(jdbc, openTicket, owner.toString(), "无法查看自选列表", "BUG", "OPEN", 1L, false);
        insertMessage(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "第一行\n第二行");
        insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "CREATE", null, "OPEN", "trace-v21-0001", request1);
        insertTicket(jdbc, closedTicket, owner.toString(), "希望增加导出", "SUGGESTION", "CLOSED", 2L, true);
        insertAction(jdbc, UUID.randomUUID().toString(), closedTicket, owner.toString(), "USER", "CLOSE", "OPEN", "CLOSED", "trace-v21-0002", request2);

        assertEquals("无法查看自选列表", jdbc.queryForObject("select subject from feedback_ticket where ticket_id=?", String.class, openTicket));
        assertEquals("第一行\n第二行", jdbc.queryForObject("select body from feedback_message where ticket_id=?", String.class, openTicket));
        assertEquals("希望增加导出", jdbc.queryForObject("select subject from feedback_ticket where ticket_id=?", String.class, closedTicket));
        assertEquals(1, jdbc.queryForObject("select count(*) from feedback_action where ticket_id=? and action='CREATE' and from_status is null and to_status='OPEN'", Integer.class, openTicket));
        assertEquals(1, jdbc.queryForObject("select count(*) from feedback_action where ticket_id=? and action='CLOSE' and from_status='OPEN' and to_status='CLOSED'", Integer.class, closedTicket));
        assertEquals("trace-v21-0001", jdbc.queryForObject("select trace_id from feedback_action where ticket_id=? and action='CREATE'", String.class, openTicket));

        // 约束拒绝非法枚举、长度、状态/关闭时间一致性、动作形状、追踪长度与外键。
        // 工单：非法状态、非法分类、revision=0、CLOSED 缺 closed_at、非 CLOSED 带 closed_at、主题超长、未知账号。
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), owner.toString(), "主题", "BUG", "PENDING", 1L, false));
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), owner.toString(), "主题", "COMPLAINT", "OPEN", 1L, false));
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), owner.toString(), "主题", "BUG", "OPEN", 0L, false));
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), owner.toString(), "主题", "BUG", "CLOSED", 2L, false));
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), owner.toString(), "主题", "BUG", "OPEN", 2L, true));
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), owner.toString(), "问".repeat(121), "BUG", "OPEN", 1L, false));
        assertThrows(Exception.class, () -> insertTicket(jdbc, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "主题", "BUG", "OPEN", 1L, false));
        // 消息：非法角色、正文超 2000、未知工单、未知作者。
        assertThrows(Exception.class, () -> insertMessage(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "ROOT", "正文"));
        assertThrows(Exception.class, () -> insertMessage(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "文".repeat(2001)));
        assertThrows(Exception.class, () -> insertMessage(jdbc, UUID.randomUUID().toString(), UUID.randomUUID().toString(), owner.toString(), "USER", "正文"));
        assertThrows(Exception.class, () -> insertMessage(jdbc, UUID.randomUUID().toString(), openTicket, UUID.randomUUID().toString(), "USER", "正文"));
        // 动作：重复 (actor, requestId)、非法动作/角色/状态、CREATE 带 from_status、非 CREATE 缺 from_status、追踪过短/过长、未知工单/操作者。
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "CREATE", null, "OPEN", "trace-v21-0001", request1));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "DELETE", null, "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "ROOT", "REPLY", "OPEN", "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "REPLY", "OPEN", "PENDING", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "CREATE", "OPEN", "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "REPLY", null, "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "REPLY", "PENDING", "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "REPLY", "OPEN", "OPEN", "short", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, owner.toString(), "USER", "REPLY", "OPEN", "OPEN", "x".repeat(65), UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), UUID.randomUUID().toString(), owner.toString(), "USER", "REPLY", "OPEN", "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        assertThrows(Exception.class, () -> insertAction(jdbc, UUID.randomUUID().toString(), openTicket, UUID.randomUUID().toString(), "USER", "REPLY", "OPEN", "OPEN", "trace-v21-0003", UUID.randomUUID().toString()));
        // 被拒绝的插入未留下脏数据。
        assertEquals(2, jdbc.queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
        assertEquals(1, jdbc.queryForObject("select count(*) from feedback_message where ticket_id=?", Integer.class, openTicket));
        assertEquals(2, jdbc.queryForObject("select count(*) from feedback_action where ticket_id in (?,?)", Integer.class, openTicket, closedTicket));

        // 重复 migrate 不重复执行，旧数据与反馈数据保留。
        assertEquals(0, latest.migrate().migrationsExecuted);
        assertEquals(2, jdbc.queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
        assertEquals(1, jdbc.queryForObject("select count(*) from feedback_action where ticket_id=? and action='CREATE'", Integer.class, openTicket));
        assertEquals(1, jdbc.queryForObject("select count(*) from watchlist where user_id=? and instrument_id='SZ000002'", Integer.class, owner.toString()));
        assertEquals("双均线策略", jdbc.queryForObject("select name from backtest_strategy where user_id=? and strategy_id=?", String.class, owner.toString(), oldStrategy));
        assertEquals("HOLDINGS", jdbc.queryForObject("select home_mode from user_preference where user_id=?", String.class, owner.toString()));
    }
}
