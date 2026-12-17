package com.aistock.user.feedback;

import static com.aistock.user.feedback.FeedbackPolicy.*;
import static com.aistock.user.feedback.FeedbackRecords.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import com.aistock.user.support.AuthDatabaseFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * G 批 36 隔离 MySQL（127.0.0.1:13316/stock_user_test）：反馈状态机、本人隔离、requestId 幂等、
 * revision 冲突、管理员追踪、并发串行化、字段边界与响应白名单。
 */
@Tag("mysql")
class FeedbackMysqlTest {
    private static final String TRACE = "trace-create-0001";
    private final AuthDatabaseFixture f = new AuthDatabaseFixture();
    private final PlatformTransactionManager tx = new DataSourceTransactionManager(f.jdbc().getDataSource());
    private final FeedbackService feedback = new FeedbackService(f.jdbc(), tx, f.clock());

    private UUID account(String role, String status) {
        UUID id = UUID.randomUUID();
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture',?,?,?,1,now(3))",
                id.toString(), id + "@example.com", id + "@example.com", role, status, "fixture");
        return id;
    }
    private UUID user() { return account("USER", "ENABLED"); }
    private UUID admin() { return account("ADMIN", "ENABLED"); }

    private static BusinessException error(Runnable action, String code, int status) {
        BusinessException error = assertThrows(BusinessException.class, action::run);
        assertEquals(code, error.code());
        assertEquals(status, error.status().value());
        return error;
    }

    private FeedbackDetail create(UUID owner, UUID requestId, String traceHeader) {
        return feedback.create(owner, new CreateInput(requestId, "无法查看自选列表", "BUG", "列表为空\n请检查"), traceHeader);
    }
    private FeedbackDetail create(UUID owner) { return create(owner, UUID.randomUUID(), TRACE); }
    private static ActionInput action(UUID requestId, String action, String body, long revision) {
        return new ActionInput(requestId, action, body, revision);
    }
    private static ActionInput noBody(UUID requestId, String action, long revision) {
        return new ActionInput(requestId, action, null, revision);
    }
    private int messages(UUID ticketId) {
        return f.jdbc().queryForObject("select count(*) from feedback_message where ticket_id=?", Integer.class, ticketId.toString());
    }
    private int actions(UUID ticketId) {
        return f.jdbc().queryForObject("select count(*) from feedback_action where ticket_id=?", Integer.class, ticketId.toString());
    }

    // ---------- 创建、追踪回退、幂等重放与输入校验 ----------

    @Test void createPersistsTicketMessageAndActionWithIdempotentReplayAndTraceFallback() {
        UUID owner = user();
        UUID requestId = UUID.randomUUID();
        Instant t0 = f.clock().instant();
        FeedbackDetail created = feedback.create(owner, new CreateInput(requestId, "  无法查看自选列表  ", "BUG", "列表为空\n请检查"), "trace-create-0001");
        FeedbackTicket ticket = created.ticket();
        assertEquals(owner, ticket.ownerId());
        assertEquals("无法查看自选列表", ticket.subject());
        assertEquals("BUG", ticket.category());
        assertEquals(OPEN, ticket.status());
        assertEquals(1L, ticket.revision());
        assertEquals(t0, ticket.createdAt());
        assertEquals(t0, ticket.updatedAt());
        assertNull(ticket.closedAt());
        assertEquals(1, created.messages().size());
        FeedbackMessage first = created.messages().get(0);
        assertEquals(ticket.ticketId(), first.ticketId());
        assertEquals(owner, first.authorId());
        assertEquals(ROLE_USER, first.authorRole());
        assertEquals("列表为空\n请检查", first.body());
        assertEquals(t0, first.createdAt());
        // 库内三表各一行；CREATE 动作记录合法 X-Trace-Id，from_status 为空。
        assertEquals(1, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
        assertEquals(1, messages(ticket.ticketId()));
        assertEquals(1, actions(ticket.ticketId()));
        assertEquals(owner.toString(), f.jdbc().queryForObject("select actor_id from feedback_action where ticket_id=? and action='CREATE'", String.class, ticket.ticketId().toString()));
        assertEquals("USER", f.jdbc().queryForObject("select actor_role from feedback_action where ticket_id=? and action='CREATE'", String.class, ticket.ticketId().toString()));
        assertEquals("OPEN", f.jdbc().queryForObject("select to_status from feedback_action where ticket_id=? and action='CREATE'", String.class, ticket.ticketId().toString()));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from feedback_action where ticket_id=? and from_status is not null", Integer.class, ticket.ticketId().toString()));
        assertEquals("trace-create-0001", f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='CREATE'", String.class, ticket.ticketId().toString()));
        assertEquals(requestId.toString(), f.jdbc().queryForObject("select request_id from feedback_action where ticket_id=? and action='CREATE'", String.class, ticket.ticketId().toString()));

        // 重复 requestId：即使内容不同、时间推进，也返回当前工单且不重复追加消息/动作，原追踪与原主题保持。
        f.clock().advance(Duration.ofSeconds(5));
        FeedbackDetail replay = feedback.create(owner, new CreateInput(requestId, "另一个主题", "OTHER", "另一个正文"), "trace-other-0001");
        assertEquals(created, replay);
        assertEquals(1, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
        assertEquals(1, messages(ticket.ticketId()));
        assertEquals(1, actions(ticket.ticketId()));
        assertEquals("无法查看自选列表", f.jdbc().queryForObject("select subject from feedback_ticket where ticket_id=?", String.class, ticket.ticketId().toString()));
        assertEquals("trace-create-0001", f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='CREATE'", String.class, ticket.ticketId().toString()));

        // 工单被管理员受理后重放创建：返回当前状态（ACCEPTED/revision 2），仍不新增行。
        UUID admin = admin();
        f.clock().advance(Duration.ofSeconds(1));
        AdminFeedbackDetail accepted = feedback.adminAction(admin, ticket.ticketId(), noBody(UUID.randomUUID(), "ACCEPT", 1L), "trace-accept-0001");
        assertEquals(ACCEPTED, accepted.ticket().status());
        assertEquals(2L, accepted.ticket().revision());
        FeedbackDetail replayAfter = feedback.create(owner, new CreateInput(requestId, "任意主题", "OTHER", "任意正文"), null);
        assertEquals(ACCEPTED, replayAfter.ticket().status());
        assertEquals(2L, replayAfter.ticket().revision());
        assertEquals(1, replayAfter.messages().size());
        assertEquals(2, actions(ticket.ticketId()));
        assertEquals(1, messages(ticket.ticketId()));

        // 缺省 X-Trace-Id 与非法 X-Trace-Id 均回退为 requestId。
        UUID owner2 = user();
        UUID fallbackReq = UUID.randomUUID();
        FeedbackDetail fallback = create(owner2, fallbackReq, null);
        assertEquals(fallbackReq.toString(), f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='CREATE'", String.class, fallback.ticket().ticketId().toString()));
        UUID invalidReq = UUID.randomUUID();
        FeedbackDetail invalidHeader = create(owner2, invalidReq, "bad trace!");
        assertEquals(invalidReq.toString(), f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='CREATE'", String.class, invalidHeader.ticket().ticketId().toString()));
        UUID longHeader = UUID.randomUUID();
        FeedbackDetail tooLongHeader = create(owner2, longHeader, "x".repeat(65));
        assertEquals(longHeader.toString(), f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='CREATE'", String.class, tooLongHeader.ticket().ticketId().toString()));

        // 字段校验（422）与未知账号（401）均不落库。
        UUID owner3 = user();
        UUID badReq = UUID.randomUUID();
        for (String bad : new String[]{null, "", "   ", "问".repeat(121), "主题\u0000", "主题\n第二行"}) {
            error(() -> feedback.create(owner3, new CreateInput(badReq, bad, "BUG", "正文"), null), "FEEDBACK_INPUT_INVALID", 422);
        }
        for (String bad : new String[]{null, "", "   ", "文".repeat(2001), "含\r回车", "含\t制表", "含\u0000", "含\u001b"}) {
            error(() -> feedback.create(owner3, new CreateInput(badReq, "主题", "BUG", bad), null), "FEEDBACK_INPUT_INVALID", 422);
        }
        for (String bad : new String[]{null, "", "bug", "BUG ", "COMPLAINT"}) {
            error(() -> feedback.create(owner3, new CreateInput(badReq, "主题", bad, "正文"), null), "FEEDBACK_INPUT_INVALID", 422);
        }
        assertEquals(0, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner3.toString()));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from feedback_message where author_id=?", Integer.class, owner3.toString()));
        error(() -> feedback.create(UUID.randomUUID(), new CreateInput(UUID.randomUUID(), "主题", "BUG", "正文"), null), "AUTH_REQUIRED", 401);
        assertEquals(0, f.jdbc().queryForObject("select count(*) from feedback_action where action='CREATE' and request_id=?", Integer.class, badReq.toString()));
    }

    // ---------- 用户生命周期、版本、幂等与本人隔离 ----------

    @Test void userLifecycleEnforcesStateMachineRevisionIdempotencyAndOwnership() {
        UUID owner = user(), other = user(), admin = admin();
        Instant t0 = f.clock().instant();
        UUID createReq = UUID.randomUUID();
        FeedbackDetail created = create(owner, createReq, "trace-create-0001");
        UUID ticketId = created.ticket().ticketId();

        // 用户回复（OPEN→OPEN）：版本+1、追加 USER 消息。
        f.clock().advance(Duration.ofSeconds(1));
        UUID replyReq = UUID.randomUUID();
        FeedbackDetail replied = feedback.userAction(owner, ticketId, action(replyReq, "REPLY", "补充：已重启仍为空", 1L), "trace-reply-0001");
        assertEquals(OPEN, replied.ticket().status());
        assertEquals(2L, replied.ticket().revision());
        assertEquals(t0, replied.ticket().createdAt());
        assertEquals(f.clock().instant(), replied.ticket().updatedAt());
        assertEquals(2, replied.messages().size());
        FeedbackMessage userMsg = replied.messages().get(1);
        assertEquals("补充：已重启仍为空", userMsg.body());
        assertEquals(owner, userMsg.authorId());
        assertEquals(ROLE_USER, userMsg.authorRole());
        assertEquals(f.clock().instant(), userMsg.createdAt());

        // 重复 requestId（即使 expectedRevision 已过期）：幂等返回当前工单，不追加消息/动作、不覆盖追踪。
        f.clock().advance(Duration.ofSeconds(1));
        FeedbackDetail replay = feedback.userAction(owner, ticketId, action(replyReq, "REPLY", "补充：已重启仍为空", 1L), "trace-replay-0001");
        assertEquals(replied, replay);
        assertEquals(2, messages(ticketId));
        assertEquals(2, actions(ticketId));
        assertEquals("trace-reply-0001", f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='REPLY'", String.class, ticketId.toString()));

        // 版本不符：409 FEEDBACK_REVISION_CONFLICT，且不写入、不改版本。
        f.clock().advance(Duration.ofSeconds(1));
        UUID closeReq = UUID.randomUUID();
        error(() -> feedback.userAction(owner, ticketId, noBody(closeReq, "CLOSE", 1L), null), "FEEDBACK_REVISION_CONFLICT", 409);
        assertEquals(2, messages(ticketId));
        assertEquals(2, actions(ticketId));
        assertEquals(2L, feedback.getMine(owner, ticketId).ticket().revision());
        assertEquals(OPEN, feedback.getMine(owner, ticketId).ticket().status());

        // 版本正确：OPEN→CLOSED，closed_at 写入；缺省 trace 回退 requestId。
        f.clock().advance(Duration.ofSeconds(1));
        Instant closedAt = f.clock().instant();
        FeedbackDetail closed = feedback.userAction(owner, ticketId, noBody(closeReq, "CLOSE", 2L), null);
        assertEquals(CLOSED, closed.ticket().status());
        assertEquals(3L, closed.ticket().revision());
        assertEquals(closedAt, closed.ticket().closedAt());
        assertEquals(closedAt, closed.ticket().updatedAt());
        assertEquals(closedAt, f.jdbc().queryForObject("select closed_at from feedback_ticket where ticket_id=?", java.sql.Timestamp.class, ticketId.toString()).toInstant());
        assertEquals(closeReq.toString(), f.jdbc().queryForObject("select trace_id from feedback_action where ticket_id=? and action='CLOSE'", String.class, ticketId.toString()));
        // 重复 CLOSE 请求（同一 requestId、旧版本）仍幂等返回当前工单。
        f.clock().advance(Duration.ofSeconds(1));
        assertEquals(closed, feedback.userAction(owner, ticketId, noBody(closeReq, "CLOSE", 2L), null));
        assertEquals(2, messages(ticketId));
        assertEquals(3, actions(ticketId));

        // 关闭后：用户不可回复/再次关闭；管理员不可受理/回复/再关闭。
        f.clock().advance(Duration.ofSeconds(1));
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "关后回复", 3L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, noBody(UUID.randomUUID(), "CLOSE", 3L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.adminAction(admin, ticketId, action(UUID.randomUUID(), "REPLY", "关后管理员回复", 3L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "ACCEPT", 3L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "CLOSE", 3L), null), "FEEDBACK_STATUS_INVALID", 422);
        assertEquals(2, messages(ticketId));
        assertEquals(3, actions(ticketId));

        // 重新反馈：CLOSED→OPEN，closed_at 清空，reopen 动作。
        f.clock().advance(Duration.ofSeconds(1));
        UUID reopenReq = UUID.randomUUID();
        FeedbackDetail reopened = feedback.userAction(owner, ticketId, noBody(reopenReq, "REOPEN", 3L), "trace-reopen-0001");
        assertEquals(OPEN, reopened.ticket().status());
        assertEquals(4L, reopened.ticket().revision());
        assertNull(reopened.ticket().closedAt());
        assertNull(f.jdbc().queryForObject("select closed_at from feedback_ticket where ticket_id=?", java.sql.Timestamp.class, ticketId.toString()));
        // 非关闭状态不可重开。
        error(() -> feedback.userAction(owner, ticketId, noBody(UUID.randomUUID(), "REOPEN", 4L), null), "FEEDBACK_STATUS_INVALID", 422);

        // 管理员受理 OPEN→ACCEPTED，不追加消息。
        f.clock().advance(Duration.ofSeconds(1));
        UUID acceptReq = UUID.randomUUID();
        AdminFeedbackDetail accepted = feedback.adminAction(admin, ticketId, noBody(acceptReq, "ACCEPT", 4L), "trace-accept-0001");
        assertEquals(ACCEPTED, accepted.ticket().status());
        assertEquals(5L, accepted.ticket().revision());
        assertEquals(2, accepted.messages().size());
        assertEquals(5, accepted.actions().size());
        // 管理员不可重复受理；用户从 ACCEPTED 回复 → OPEN。
        error(() -> feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "ACCEPT", 5L), null), "FEEDBACK_STATUS_INVALID", 422);
        f.clock().advance(Duration.ofSeconds(1));
        UUID userAfterAcceptReq = UUID.randomUUID();
        FeedbackDetail userAfterAccept = feedback.userAction(owner, ticketId, action(userAfterAcceptReq, "REPLY", "补充截图说明", 5L), null);
        assertEquals(OPEN, userAfterAccept.ticket().status());
        assertEquals(6L, userAfterAccept.ticket().revision());
        assertEquals(3, userAfterAccept.messages().size());

        // 管理员回复 OPEN→REPLIED，写入 ADMIN 消息；管理员可连续回复（REPLIED→REPLIED）。
        f.clock().advance(Duration.ofSeconds(1));
        UUID adminReplyReq = UUID.randomUUID();
        AdminFeedbackDetail adminReplied = feedback.adminAction(admin, ticketId, action(adminReplyReq, "REPLY", "已定位为缓存问题，正在修复", 6L), "trace-admin-reply-0001");
        assertEquals(REPLIED, adminReplied.ticket().status());
        assertEquals(7L, adminReplied.ticket().revision());
        assertEquals(4, adminReplied.messages().size());
        FeedbackMessage adminMsg = adminReplied.messages().get(3);
        assertEquals(admin, adminMsg.authorId());
        assertEquals(ROLE_ADMIN, adminMsg.authorRole());
        assertEquals("已定位为缓存问题，正在修复", adminMsg.body());
        f.clock().advance(Duration.ofSeconds(1));
        UUID adminReplyAgainReq = UUID.randomUUID();
        AdminFeedbackDetail repliedAgain = feedback.adminAction(admin, ticketId, action(adminReplyAgainReq, "REPLY", "修复已发布，请刷新确认", 7L), null);
        assertEquals(REPLIED, repliedAgain.ticket().status());
        assertEquals(8L, repliedAgain.ticket().revision());
        assertEquals(5, repliedAgain.messages().size());

        // 用户从 REPLIED 回复 → OPEN；管理员关闭 → CLOSED；管理员不可重开。
        f.clock().advance(Duration.ofSeconds(1));
        UUID userFollowReq = UUID.randomUUID();
        FeedbackDetail userFollow = feedback.userAction(owner, ticketId, action(userFollowReq, "REPLY", "已恢复，但标题仍错", 8L), null);
        assertEquals(OPEN, userFollow.ticket().status());
        assertEquals(9L, userFollow.ticket().revision());
        assertEquals(6, userFollow.messages().size());
        error(() -> feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "REOPEN", 9L), null), "FEEDBACK_STATUS_INVALID", 422);
        f.clock().advance(Duration.ofSeconds(1));
        UUID adminCloseReq = UUID.randomUUID();
        AdminFeedbackDetail adminClosed = feedback.adminAction(admin, ticketId, noBody(adminCloseReq, "CLOSE", 9L), "trace-close-0001");
        assertEquals(CLOSED, adminClosed.ticket().status());
        assertEquals(10L, adminClosed.ticket().revision());
        assertNotNull(adminClosed.ticket().closedAt());

        // 角色越权与正文规则：用户不可受理/关闭外动作；REPLY 必填正文；非 REPLY 不接受正文；非法动作 422。
        error(() -> feedback.userAction(owner, ticketId, noBody(UUID.randomUUID(), "ACCEPT", 10L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, noBody(UUID.randomUUID(), "DELETE", 10L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", null, 10L), null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "   ", 10L), null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> feedback.adminAction(admin, ticketId, action(UUID.randomUUID(), "REPLY", null, 10L), null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "CLOSE", 10L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "REOPEN", 10L), null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "x", 10L), null), "FEEDBACK_STATUS_INVALID", 422);
        // 以上非法请求都不改库。
        assertEquals(CLOSED, feedback.getMine(owner, ticketId).ticket().status());
        assertEquals(10L, feedback.getMine(owner, ticketId).ticket().revision());
        assertEquals(6, messages(ticketId));
        assertEquals(10, actions(ticketId));

        // 非本人：查询/动作统一 404 FEEDBACK_NOT_FOUND，不泄露存在性、不写库；不存在工单同样 404。
        error(() -> feedback.getMine(other, ticketId), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.userAction(other, ticketId, noBody(UUID.randomUUID(), "REOPEN", 10L), null), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.userAction(other, ticketId, action(UUID.randomUUID(), "REPLY", "越权回复", 10L), null), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.getMine(other, ticketId), "FEEDBACK_NOT_FOUND", 404);
        assertTrue(feedback.listMine(other).items().isEmpty());
        error(() -> feedback.getMine(owner, UUID.randomUUID()), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.userAction(owner, UUID.randomUUID(), action(UUID.randomUUID(), "REPLY", "x", 1L), null), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.getAdmin(admin, UUID.randomUUID()), "FEEDBACK_NOT_FOUND", 404);
        assertEquals(6, messages(ticketId));
        assertEquals(10, actions(ticketId));

        // 用户列表仅本人；管理员列表/详情含全量并可追踪操作历史（操作者、动作、前后状态、追踪编号、时间）。
        List<FeedbackTicket> mine = feedback.listMine(owner).items();
        assertEquals(1, mine.size());
        assertEquals(ticketId, mine.get(0).ticketId());
        assertEquals(10L, mine.get(0).revision());
        assertEquals(CLOSED, mine.get(0).status());
        assertEquals(1, feedback.listAll(admin, null).items().size());
        assertEquals(List.of(ticketId), feedback.listAll(admin, CLOSED).items().stream().map(FeedbackTicket::ticketId).toList());
        assertTrue(feedback.listAll(admin, OPEN).items().isEmpty());
        assertTrue(feedback.listAll(admin, ACCEPTED).items().isEmpty());
        assertTrue(feedback.listAll(admin, REPLIED).items().isEmpty());

        AdminFeedbackDetail adminView = feedback.getAdmin(admin, ticketId);
        assertEquals(CLOSED, adminView.ticket().status());
        assertEquals(10L, adminView.ticket().revision());
        assertEquals(6, adminView.messages().size());
        List<FeedbackAction> history = adminView.actions();
        assertEquals(List.of("CREATE", "REPLY", "CLOSE", "REOPEN", "ACCEPT", "REPLY", "REPLY", "REPLY", "REPLY", "CLOSE"),
                history.stream().map(FeedbackAction::action).toList());
        assertEquals(List.of(owner, owner, owner, owner, admin, owner, admin, admin, owner, admin),
                history.stream().map(FeedbackAction::actorId).toList());
        assertEquals(List.of("USER", "USER", "USER", "USER", "ADMIN", "USER", "ADMIN", "ADMIN", "USER", "ADMIN"),
                history.stream().map(FeedbackAction::actorRole).toList());
        assertEquals(Arrays.asList(null, OPEN, OPEN, CLOSED, OPEN, ACCEPTED, OPEN, REPLIED, REPLIED, OPEN),
                history.stream().map(FeedbackAction::fromStatus).toList());
        assertEquals(List.of(OPEN, OPEN, CLOSED, OPEN, ACCEPTED, OPEN, REPLIED, REPLIED, OPEN, CLOSED),
                history.stream().map(FeedbackAction::toStatus).toList());
        assertEquals(List.of("trace-create-0001", "trace-reply-0001", closeReq.toString(), "trace-reopen-0001", "trace-accept-0001",
                        userAfterAcceptReq.toString(), "trace-admin-reply-0001", adminReplyAgainReq.toString(), userFollowReq.toString(), "trace-close-0001"),
                history.stream().map(FeedbackAction::traceId).toList());
        assertEquals(List.of(createReq, replyReq, closeReq, reopenReq, acceptReq, userAfterAcceptReq, adminReplyReq, adminReplyAgainReq, userFollowReq, adminCloseReq),
                history.stream().map(FeedbackAction::requestId).toList());
        // 时间严格递增：CREATE 在 t0；回复在 t0+1，关闭在 t0+4，重开在 t0+7，之后依次 +1 秒至 t0+13。
        assertEquals(t0, history.get(0).createdAt());
        assertEquals(t0.plusSeconds(1), history.get(1).createdAt());
        assertEquals(t0.plusSeconds(4), history.get(2).createdAt());
        assertEquals(t0.plusSeconds(7), history.get(3).createdAt());
        assertEquals(t0.plusSeconds(13), history.get(9).createdAt());
        for (int i = 1; i < history.size(); i++) assertTrue(history.get(i).createdAt().isAfter(history.get(i - 1).createdAt()));
        for (FeedbackAction entry : history) {
            assertEquals(ticketId, entry.ticketId());
            assertNotNull(entry.actionId());
            assertNotNull(entry.createdAt());
        }
    }

    // ---------- 管理员角色、列表筛选与普通用户隔离 ----------

    @Test void adminRoleChecksListsAndUserIsolation() {
        UUID admin = admin(), userA = user(), userB = user();
        UUID disabledAdmin = account("ADMIN", "DISABLED");
        FeedbackDetail a = create(userA, UUID.randomUUID(), null);
        FeedbackDetail b = create(userB, UUID.randomUUID(), null);

        // 非管理员（普通用户、已禁用管理员、随机账号）不能访问管理员读写接口。
        error(() -> feedback.listAll(userA, null), "ACCESS_DENIED", 403);
        error(() -> feedback.getAdmin(userA, a.ticket().ticketId()), "ACCESS_DENIED", 403);
        error(() -> feedback.adminAction(userA, b.ticket().ticketId(), noBody(UUID.randomUUID(), "ACCEPT", 1L), null), "ACCESS_DENIED", 403);
        error(() -> feedback.listAll(disabledAdmin, null), "ACCESS_DENIED", 403);
        error(() -> feedback.getAdmin(disabledAdmin, a.ticket().ticketId()), "ACCESS_DENIED", 403);
        error(() -> feedback.adminAction(disabledAdmin, a.ticket().ticketId(), noBody(UUID.randomUUID(), "CLOSE", 1L), null), "ACCESS_DENIED", 403);
        error(() -> feedback.listAll(UUID.randomUUID(), null), "ACCESS_DENIED", 403);
        error(() -> feedback.getAdmin(UUID.randomUUID(), a.ticket().ticketId()), "ACCESS_DENIED", 403);
        // 被拒绝的管理员动作没有修改工单。
        AdminFeedbackDetail untouched = feedback.getAdmin(admin, b.ticket().ticketId());
        assertEquals(OPEN, untouched.ticket().status());
        assertEquals(1L, untouched.ticket().revision());
        assertEquals(1, untouched.actions().size());
        assertEquals(1, untouched.messages().size());
        // 管理员可读全部并筛选。
        assertEquals(2, feedback.listAll(admin, null).items().size());
        assertEquals(2, feedback.listAll(admin, OPEN).items().size());
        assertTrue(feedback.listAll(admin, ACCEPTED).items().isEmpty());
        error(() -> feedback.listAll(admin, "PENDING"), "VALIDATION_FAILED", 400);
        error(() -> feedback.listAll(admin, "open"), "VALIDATION_FAILED", 400);

        // 普通用户仅见本人；跨账号详情 404，动作 404 且不写库。
        assertEquals(List.of(a.ticket().ticketId()), feedback.listMine(userA).items().stream().map(FeedbackTicket::ticketId).toList());
        assertEquals(List.of(b.ticket().ticketId()), feedback.listMine(userB).items().stream().map(FeedbackTicket::ticketId).toList());
        error(() -> feedback.getMine(userA, b.ticket().ticketId()), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.getMine(userB, a.ticket().ticketId()), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.userAction(userA, b.ticket().ticketId(), noBody(UUID.randomUUID(), "CLOSE", 1L), null), "FEEDBACK_NOT_FOUND", 404);
        error(() -> feedback.userAction(userB, a.ticket().ticketId(), noBody(UUID.randomUUID(), "CLOSE", 1L), null), "FEEDBACK_NOT_FOUND", 404);
        assertEquals(OPEN, feedback.getAdmin(admin, b.ticket().ticketId()).ticket().status());
        assertEquals(1L, feedback.getAdmin(admin, b.ticket().ticketId()).ticket().revision());
        // 管理员可操作任意工单：受理 a；b 保持 OPEN；筛选随之变化。
        AdminFeedbackDetail acceptedA = feedback.adminAction(admin, a.ticket().ticketId(), noBody(UUID.randomUUID(), "ACCEPT", 1L), "trace-accept-0001");
        assertEquals(ACCEPTED, acceptedA.ticket().status());
        assertEquals(2, acceptedA.actions().size());
        assertEquals(List.of(a.ticket().ticketId()), feedback.listAll(admin, ACCEPTED).items().stream().map(FeedbackTicket::ticketId).toList());
        assertEquals(List.of(b.ticket().ticketId()), feedback.listAll(admin, OPEN).items().stream().map(FeedbackTicket::ticketId).toList());
        // 管理员自己的反馈也只进入自己的 listMine，同时管理员列表可见。
        FeedbackDetail own = create(admin, UUID.randomUUID(), null);
        assertEquals(List.of(own.ticket().ticketId()), feedback.listMine(admin).items().stream().map(FeedbackTicket::ticketId).toList());
        assertEquals(3, feedback.listAll(admin, null).items().size());
        error(() -> feedback.getMine(userA, own.ticket().ticketId()), "FEEDBACK_NOT_FOUND", 404);
    }

    // ---------- 列表上限、排序与状态过滤 ----------

    @Test void listsAreBoundedOrderedAndFiltered() {
        UUID admin = admin(), many = user(), bulk = user(), filterUser = user();
        // 管理员筛选样本：ACCEPTED 工单不应出现在 OPEN 结果中。
        FeedbackDetail accepted = create(filterUser, UUID.randomUUID(), null);
        f.clock().advance(Duration.ofSeconds(1));
        feedback.adminAction(admin, accepted.ticket().ticketId(), noBody(UUID.randomUUID(), "ACCEPT", 1L), null);

        // 用户 55 条：列表仅返回最近 50 条（按 updated_at 倒序）。
        List<UUID> manyIds = new ArrayList<>();
        for (int i = 0; i < 55; i++) {
            f.clock().advance(Duration.ofMillis(2));
            manyIds.add(create(many).ticket().ticketId());
        }
        List<FeedbackTicket> mine = feedback.listMine(many).items();
        assertEquals(50, mine.size());
        assertEquals(manyIds.get(54), mine.get(0).ticketId());
        assertEquals(manyIds.get(5), mine.get(49).ticketId());
        Set<UUID> mineIds = new java.util.HashSet<>(mine.stream().map(FeedbackTicket::ticketId).toList());
        for (int i = 0; i < 5; i++) assertFalse(mineIds.contains(manyIds.get(i)));
        for (int i = 1; i < mine.size(); i++) assertFalse(mine.get(i).updatedAt().isAfter(mine.get(i - 1).updatedAt()));

        // 更新最旧一条（回复）后应移动到列表首位，且最旧的 5 条中仅它进入前 50。
        f.clock().advance(Duration.ofMillis(2));
        FeedbackDetail touched = feedback.userAction(many, manyIds.get(0), action(UUID.randomUUID(), "REPLY", "补充说明", 1L), null);
        assertEquals(2L, touched.ticket().revision());
        List<FeedbackTicket> afterTouch = feedback.listMine(many).items();
        assertEquals(50, afterTouch.size());
        assertEquals(manyIds.get(0), afterTouch.get(0).ticketId());
        assertEquals(2L, afterTouch.get(0).revision());
        assertEquals(manyIds.get(6), afterTouch.get(49).ticketId());
        Set<UUID> afterIds = new java.util.HashSet<>(afterTouch.stream().map(FeedbackTicket::ticketId).toList());
        for (int i = 1; i <= 5; i++) assertFalse(afterIds.contains(manyIds.get(i)));

        // 管理员列表：101 条 OPEN + 之前的工单 → 最近 100 条，按 updated_at 倒序。
        List<UUID> bulkIds = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            f.clock().advance(Duration.ofMillis(2));
            bulkIds.add(create(bulk).ticket().ticketId());
        }
        List<FeedbackTicket> all = feedback.listAll(admin, null).items();
        assertEquals(100, all.size());
        assertEquals(bulkIds.get(100), all.get(0).ticketId());
        assertEquals(bulkIds.get(1), all.get(99).ticketId());
        for (int i = 1; i < all.size(); i++) assertFalse(all.get(i).updatedAt().isAfter(all.get(i - 1).updatedAt()));
        List<FeedbackTicket> open = feedback.listAll(admin, OPEN).items();
        assertEquals(100, open.size());
        assertTrue(open.stream().allMatch(t -> OPEN.equals(t.status())));
        assertEquals(bulkIds.get(100), open.get(0).ticketId());
        assertEquals(bulkIds.get(1), open.get(99).ticketId());
        assertEquals(List.of(accepted.ticket().ticketId()), feedback.listAll(admin, ACCEPTED).items().stream().map(FeedbackTicket::ticketId).toList());
        assertTrue(feedback.listAll(admin, CLOSED).items().isEmpty());
        assertTrue(feedback.listAll(admin, REPLIED).items().isEmpty());
        // 用户仍只看到自己的 50 条，不因管理员列表看到全量而扩大范围。
        assertEquals(50, feedback.listMine(many).items().size());
        assertEquals(50, feedback.listMine(bulk).items().size());
        assertEquals(bulkIds.get(100), feedback.listMine(bulk).items().get(0).ticketId());
        assertEquals(1, feedback.listMine(filterUser).items().size());
        assertEquals(accepted.ticket().ticketId(), feedback.listMine(filterUser).items().get(0).ticketId());
    }

    // ---------- requestId 作用域与冲突 ----------

    @Test void requestIdsAreScopedByActorAndRejectMisuse() {
        UUID owner = user(), admin = admin();
        UUID r1 = UUID.randomUUID(), r2 = UUID.randomUUID();
        FeedbackDetail t1 = create(owner, r1, "trace-create-0001");
        FeedbackDetail t2 = create(owner, r2, "trace-create-0002");
        UUID t1Id = t1.ticket().ticketId(), t2Id = t2.ticket().ticketId();

        // 创建编号不能挪作动作；动作编号不能挪作创建；也不能跨工单复用。
        error(() -> feedback.userAction(owner, t1Id, action(r1, "REPLY", "x", 1L), null), "FEEDBACK_REQUEST_CONFLICT", 409);
        error(() -> feedback.userAction(owner, t2Id, action(r1, "REPLY", "x", 1L), null), "FEEDBACK_REQUEST_CONFLICT", 409);
        error(() -> feedback.userAction(owner, t1Id, action(r2, "REPLY", "x", 1L), null), "FEEDBACK_REQUEST_CONFLICT", 409);
        // 用 r1 重放创建：命中 CREATE 幂等，返回 t1 且不新增工单/消息/动作。
        FeedbackDetail replayCreate = feedback.create(owner, new CreateInput(r1, "另一个主题", "OTHER", "另一个正文"), null);
        assertEquals(t1Id, replayCreate.ticket().ticketId());
        assertEquals(1, replayCreate.messages().size());
        assertEquals(2, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
        assertEquals(2, actions(t1Id) + actions(t2Id));

        // 同一 requestId 不能用于不同动作（先 REPLY 后 CLOSE）。
        f.clock().advance(Duration.ofSeconds(1));
        UUID r3 = UUID.randomUUID();
        FeedbackDetail replied = feedback.userAction(owner, t1Id, action(r3, "REPLY", "补充", 1L), null);
        assertEquals(2L, replied.ticket().revision());
        f.clock().advance(Duration.ofSeconds(1));
        error(() -> feedback.userAction(owner, t1Id, noBody(r3, "CLOSE", 2L), null), "FEEDBACK_REQUEST_CONFLICT", 409);
        assertEquals(OPEN, feedback.getMine(owner, t1Id).ticket().status());
        assertEquals(2L, feedback.getMine(owner, t1Id).ticket().revision());
        // 动作编号也不能用于创建。
        error(() -> feedback.create(owner, new CreateInput(r3, "新反馈", "OTHER", "正文"), null), "FEEDBACK_REQUEST_CONFLICT", 409);
        assertEquals(2, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));

        // 同一 requestId 在不同操作者之间互相独立：用户 REPLY 与管理员 ACCEPT 均可使用同一编号。
        f.clock().advance(Duration.ofSeconds(1));
        UUID shared = UUID.randomUUID();
        FeedbackDetail userShared = feedback.userAction(owner, t2Id, action(shared, "REPLY", "用户补充", 1L), null);
        assertEquals(2L, userShared.ticket().revision());
        f.clock().advance(Duration.ofSeconds(1));
        AdminFeedbackDetail adminShared = feedback.adminAction(admin, t2Id, noBody(shared, "ACCEPT", 2L), "trace-accept-0002");
        assertEquals(ACCEPTED, adminShared.ticket().status());
        assertEquals(3L, adminShared.ticket().revision());
        assertEquals(2, f.jdbc().queryForObject("select count(*) from feedback_action where ticket_id=? and request_id=?", Integer.class, t2Id.toString(), shared.toString()));
        // 但同一操作者（管理员）再拿该编号做其他动作仍冲突。
        error(() -> feedback.adminAction(admin, t2Id, noBody(shared, "CLOSE", 3L), null), "FEEDBACK_REQUEST_CONFLICT", 409);
        assertEquals(ACCEPTED, feedback.getAdmin(admin, t2Id).ticket().status());
        assertEquals(2, actions(t1Id));
        assertEquals(3, actions(t2Id));
        assertEquals(2, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
    }

    // ---------- 并发：重复请求幂等、同版本竞争只成功一个 ----------

    private interface ConcurrentCall { Object run(int index) throws Exception; }

    private static List<Object> runConcurrently(int threads, ConcurrentCall call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start barrier timeout");
                    try {
                        return call.run(index);
                    } catch (Exception error) {
                        return error;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "workers ready");
            go.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void concurrentReplaysAndRevisionConflictsAreSerialized() throws Exception {
        UUID owner = user();
        FeedbackDetail created = create(owner, UUID.randomUUID(), TRACE);
        UUID ticketId = created.ticket().ticketId();

        // 两个并发请求携带同一 requestId 与同一 expectedRevision：只追加一次消息/动作，两者都拿到当前工单。
        UUID replayReq = UUID.randomUUID();
        List<Object> outcomes = runConcurrently(2, i -> feedback.userAction(owner, ticketId, action(replayReq, "REPLY", "并发补充", 1L), null));
        for (Object outcome : outcomes) {
            assertTrue(outcome instanceof FeedbackDetail, "unexpected concurrent outcome: " + outcome);
            assertEquals(2L, ((FeedbackDetail) outcome).ticket().revision());
        }
        FeedbackDetail afterReplay = feedback.getMine(owner, ticketId);
        assertEquals(OPEN, afterReplay.ticket().status());
        assertEquals(2L, afterReplay.ticket().revision());
        assertEquals(2, afterReplay.messages().size());
        assertEquals(2, actions(ticketId));
        assertEquals(1, f.jdbc().queryForObject("select count(*) from feedback_action where ticket_id=? and action='REPLY'", Integer.class, ticketId.toString()));
        assertEquals(2, f.jdbc().queryForObject("select count(*) from feedback_message where ticket_id=? and author_id=?", Integer.class, ticketId.toString(), owner.toString()));

        // 两个不同 requestId 争用同一 expectedRevision：恰好一个成功、一个 409；只追加一条消息/动作。
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        List<Object> raced = runConcurrently(2, i -> feedback.userAction(owner, ticketId, action(i == 0 ? first : second, "REPLY", "竞争" + i, 2L), null));
        long succeeded = raced.stream().filter(o -> o instanceof FeedbackDetail).count();
        long conflicts = raced.stream().filter(o -> o instanceof BusinessException e && "FEEDBACK_REVISION_CONFLICT".equals(e.code())).count();
        assertEquals(1, succeeded, "exactly one request must win: " + raced);
        assertEquals(1, conflicts, "exactly one request must conflict: " + raced);
        FeedbackDetail afterRace = feedback.getMine(owner, ticketId);
        assertEquals(3L, afterRace.ticket().revision());
        assertEquals(3, afterRace.messages().size());
        assertEquals(3, actions(ticketId));
    }

    // ---------- 字段边界、响应白名单与不泄露 ----------

    private static Set<String> keys(Map<?, ?> map) {
        Set<String> keys = new java.util.HashSet<>();
        for (Object key : map.keySet()) keys.add(String.valueOf(key));
        return keys;
    }

    @Test void validationBoundariesAndResponseWhitelist() throws Exception {
        UUID owner = user();
        String ownerEmail = owner + "@example.com";
        UUID admin = admin();

        // 主题 120 / 正文 2000 边界可接受并完整保存；正文换行与 NFC 归一化保留。
        UUID createReq = UUID.randomUUID();
        String subject120 = "问".repeat(120);
        String body2000 = "第一行\n" + "文".repeat(1996);
        FeedbackDetail boundary = feedback.create(owner, new CreateInput(createReq, subject120, "SUGGESTION", body2000), null);
        assertEquals(subject120, boundary.ticket().subject());
        assertEquals(body2000, boundary.messages().get(0).body());
        assertEquals(subject120, f.jdbc().queryForObject("select subject from feedback_ticket where ticket_id=?", String.class, boundary.ticket().ticketId().toString()));
        assertEquals(body2000, f.jdbc().queryForObject("select body from feedback_message where ticket_id=?", String.class, boundary.ticket().ticketId().toString()));

        // 全部分类可用；未知分类 422。
        UUID ticketId = boundary.ticket().ticketId();
        for (String category : new String[]{"BUG", "SUGGESTION", "DATA", "ACCOUNT", "OTHER"}) {
            f.clock().advance(Duration.ofSeconds(1));
            FeedbackDetail extra = feedback.create(owner, new CreateInput(UUID.randomUUID(), "分类 " + category, category, "正文"), null);
            assertEquals(category, extra.ticket().category());
        }
        String before = f.jdbc().queryForObject("select ticket_id from feedback_ticket where ticket_id=?", String.class, ticketId.toString());
        assertEquals(ticketId.toString(), before);
        // 各种非法输入均 422 且不新增行。
        int ticketsBefore = f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString());
        int messagesBefore = f.jdbc().queryForObject("select count(*) from feedback_message where author_id=?", Integer.class, owner.toString());
        for (Object[] bad : new Object[][]{
                {"x".repeat(121), "BUG", "正文"},
                {"主题", "BUG", "x".repeat(2001)},
                {"主题", "BUG", "含\r回车"},
                {"主题", "BUG", "含\t制表"},
                {"主题", "BUG", "含\u0000"},
                {"主题", "BUG", "含\u001b"},
                {"主题", "BUG", "含\u0085"},
                {"坏\uD800字符", "BUG", "正文"},
                {"主题", "BUG", "坏\uDC00字符"},
                {"主题", "UNKNOWN", "正文"},
                {"   ", "BUG", "正文"},
                {"主题", "BUG", "   "},
        }) {
            error(() -> feedback.create(owner, new CreateInput(UUID.randomUUID(), (String) bad[0], (String) bad[1], (String) bad[2]), null), "FEEDBACK_INPUT_INVALID", 422);
        }
        assertEquals(ticketsBefore, f.jdbc().queryForObject("select count(*) from feedback_ticket where owner_id=?", Integer.class, owner.toString()));
        assertEquals(messagesBefore, f.jdbc().queryForObject("select count(*) from feedback_message where author_id=?", Integer.class, owner.toString()));

        // 动作边界：正文 2000 可接受，2001/控制字符 422；非 REPLY 携带正文 400。
        f.clock().advance(Duration.ofSeconds(1));
        FeedbackDetail longReply = feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "回".repeat(2000), 1L), null);
        assertEquals(2L, longReply.ticket().revision());
        assertEquals("回".repeat(2000), longReply.messages().get(1).body());
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "回".repeat(2001), 2L), null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "含\u0000", 2L), null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REPLY", "含\r", 2L), null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "CLOSE", "不应携带", 2L), null), "VALIDATION_FAILED", 400);
        error(() -> feedback.userAction(owner, ticketId, action(UUID.randomUUID(), "REOPEN", "不应携带", 2L), null), "VALIDATION_FAILED", 400);
        error(() -> feedback.adminAction(admin, ticketId, action(UUID.randomUUID(), "ACCEPT", "不应携带", 2L), null), "VALIDATION_FAILED", 400);
        error(() -> feedback.adminAction(admin, ticketId, action(UUID.randomUUID(), "CLOSE", "不应携带", 2L), null), "VALIDATION_FAILED", 400);
        assertEquals(2L, feedback.getMine(owner, ticketId).ticket().revision());
        assertEquals(2, messages(ticketId));

        // 响应白名单：用户详情仅 ticket/messages；管理员详情附 actions；不存在邮箱、密码、会话、密钥等字段。
        f.clock().advance(Duration.ofSeconds(1));
        AdminFeedbackDetail adminDetail = feedback.adminAction(admin, ticketId, noBody(UUID.randomUUID(), "ACCEPT", 2L), "trace-accept-0003");
        FeedbackDetail userDetail = feedback.getMine(owner, ticketId);
        ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String userJson = json.writeValueAsString(userDetail);
        String adminJson = json.writeValueAsString(adminDetail);
        @SuppressWarnings("unchecked") Map<String, Object> userMap = json.readValue(userJson, Map.class);
        @SuppressWarnings("unchecked") Map<String, Object> adminMap = json.readValue(adminJson, Map.class);
        assertEquals(Set.of("ticket", "messages"), keys(userMap));
        assertEquals(Set.of("ticket", "messages", "actions"), keys(adminMap));
        @SuppressWarnings("unchecked") Map<String, Object> userTicket = (Map<String, Object>) userMap.get("ticket");
        @SuppressWarnings("unchecked") List<Map<String, Object>> userMessages = (List<Map<String, Object>>) userMap.get("messages");
        @SuppressWarnings("unchecked") Map<String, Object> adminAction = (Map<String, Object>) ((List<?>) adminMap.get("actions")).get(0);
        assertEquals(Set.of("ticketId", "ownerId", "subject", "category", "status", "revision", "createdAt", "updatedAt", "closedAt"), keys(userTicket));
        assertEquals(Set.of("messageId", "ticketId", "authorId", "authorRole", "body", "createdAt"), keys(userMessages.get(0)));
        assertEquals(Set.of("actionId", "ticketId", "actorId", "actorRole", "action", "fromStatus", "toStatus", "traceId", "requestId", "createdAt"), keys(adminAction));
        for (String sensitive : new String[]{"password", "passwordHash", "email", "session", "secret", "token", "credential"}) {
            assertFalse(userJson.contains(sensitive), "user detail leaked " + sensitive + ": " + userJson);
            assertFalse(adminJson.contains(sensitive), "admin detail leaked " + sensitive + ": " + adminJson);
        }
        assertFalse(userJson.contains(ownerEmail), "user detail leaked owner email");
        assertFalse(adminJson.contains(ownerEmail), "admin detail leaked owner email");
        assertTrue(adminJson.contains(owner.toString()));
        assertTrue(adminJson.contains("trace-accept-0003"));
    }
}
