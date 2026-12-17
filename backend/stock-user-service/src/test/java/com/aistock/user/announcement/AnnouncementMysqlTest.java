package com.aistock.user.announcement;

import static com.aistock.user.announcement.AnnouncementPolicy.*;
import static com.aistock.user.announcement.AnnouncementRecords.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import com.aistock.user.admin.AdminUserService;
import com.aistock.user.admin.AuditView;
import com.aistock.user.support.AuthDatabaseFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * H 批 37 隔离 MySQL（127.0.0.1:13316/stock_user_test）：公告状态机、用户/管理员隔离、requestId 幂等与
 * 内容冲突、revision 并发、审计（target=公告编号，旧 user_audit 外键已移除）、列表排序上限、边界与响应白名单。
 */
@Tag("mysql")
class AnnouncementMysqlTest {
    private static final String TRACE = "trace-create-0001";
    private final AuthDatabaseFixture f = new AuthDatabaseFixture();
    private final PlatformTransactionManager tx = new DataSourceTransactionManager(f.jdbc().getDataSource());
    private final AnnouncementService announcements = new AnnouncementService(f.jdbc(), tx, f.clock());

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

    private AnnouncementDetail create(UUID admin, UUID requestId, String traceHeader, String title, String body, String category, boolean pinned) {
        return announcements.create(admin, new CreateInput(requestId, title, body, category, pinned), traceHeader);
    }
    private AnnouncementDetail create(UUID admin) {
        return create(admin, UUID.randomUUID(), TRACE, "系统维护通知", "第一行\n第二行", "MAINTENANCE", true);
    }
    private static UpdateInput update(UUID requestId, String title, String body, String category, boolean pinned, long revision) {
        return new UpdateInput(requestId, title, body, category, pinned, revision);
    }
    private static ActionInput action(UUID requestId, String action, long revision) {
        return new ActionInput(requestId, action, revision);
    }
    private int actions(UUID announcementId) {
        return f.jdbc().queryForObject("select count(*) from announcement_action where announcement_id=?", Integer.class, announcementId.toString());
    }
    private int auditCount(String action, UUID target, UUID operator) {
        return f.jdbc().queryForObject("select count(*) from user_audit where action=? and target_id=? and operator_id=?",
                Integer.class, action, target.toString(), operator.toString());
    }
    private int auditCountFor(UUID target) {
        return f.jdbc().queryForObject("select count(*) from user_audit where target_id=?", Integer.class, target.toString());
    }
    private UUID seed(UUID admin, String title, String status, boolean pinned, Instant publishedAt, Instant at) {
        UUID id = UUID.randomUUID();
        f.jdbc().update("INSERT INTO announcement(announcement_id,title,body,category,status,pinned,revision,published_at,created_by,updated_by,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                id.toString(), title, "正文", "NOTICE", status, pinned, 1L,
                publishedAt == null ? null : Timestamp.from(publishedAt), admin.toString(), admin.toString(), Timestamp.from(at), Timestamp.from(at));
        return id;
    }

    // ---------- 创建、审计、幂等重放与输入校验 ----------

    @Test void createPersistsAnnouncementActionAndAuditWithIdempotentReplayAndTraceFallback() {
        UUID admin = admin();
        UUID requestId = UUID.randomUUID();
        Instant t0 = f.clock().instant();
        AnnouncementDetail created = create(admin, requestId, "trace-create-0001", "  系统维护通知  ", "第一行\n第二行", "MAINTENANCE", true);
        Announcement a = created.announcement();
        assertEquals(admin, a.createdBy());
        assertEquals(admin, a.updatedBy());
        assertEquals("系统维护通知", a.title());
        assertEquals("第一行\n第二行", a.body());
        assertEquals("MAINTENANCE", a.category());
        assertEquals(DRAFT, a.status());
        assertTrue(a.pinned());
        assertEquals(1L, a.revision());
        assertNull(a.publishedAt());
        assertEquals(t0, a.createdAt());
        assertEquals(t0, a.updatedAt());
        assertEquals(1, created.actions().size());
        AnnouncementAction first = created.actions().get(0);
        assertEquals(a.announcementId(), first.announcementId());
        assertEquals(admin, first.actorId());
        assertEquals(ACTION_CREATE, first.action());
        assertNull(first.fromStatus());
        assertEquals(DRAFT, first.toStatus());
        assertEquals("trace-create-0001", first.traceId());
        assertEquals(requestId, first.requestId());
        assertEquals(t0, first.createdAt());
        // 库内 announcement / announcement_action 各一行；request_hash 为 64 位摘要，不保存请求原文。
        assertEquals(1, f.jdbc().queryForObject("select count(*) from announcement where created_by=?", Integer.class, admin.toString()));
        assertEquals(1, actions(a.announcementId()));
        assertEquals("trace-create-0001", f.jdbc().queryForObject("select trace_id from announcement_action where announcement_id=? and action='CREATE'", String.class, a.announcementId().toString()));
        assertEquals(64, f.jdbc().queryForObject("select char_length(request_hash) from announcement_action where announcement_id=?", Integer.class, a.announcementId().toString()));
        assertFalse(f.jdbc().queryForObject("select request_hash from announcement_action where announcement_id=?", String.class, a.announcementId().toString()).contains("系统维护通知"));
        // 审计：target=公告编号、operator=管理员、trace=合法 X-Trace-Id、result=SUCCESS（旧 user_audit.target_id 外键已移除）。
        assertEquals(1, f.jdbc().queryForObject("select count(*) from user_audit where action='ANNOUNCEMENT_CREATE' and target_id=? and operator_id=? and trace_id='trace-create-0001' and result='SUCCESS'",
                Integer.class, a.announcementId().toString(), admin.toString()));
        assertEquals(t0, f.jdbc().queryForObject("select occurred_at from user_audit where target_id=? and action='ANNOUNCEMENT_CREATE'", Timestamp.class, a.announcementId().toString()).toInstant());
        // 既有 40 审计只读接口按 trace 可查到，target 展示公告编号，不依赖 user_account 中是否存在该 ID。
        List<AuditView> auditRows = new AdminUserService(f.jdbc(), f.clock()).audits(admin, "trace-create-0001", 20);
        assertEquals(1, auditRows.size());
        assertEquals("ANNOUNCEMENT_CREATE", auditRows.get(0).action());
        assertEquals(a.announcementId().toString(), auditRows.get(0).targetId());
        assertEquals(admin.toString(), auditRows.get(0).operatorId());
        assertEquals("trace-create-0001", auditRows.get(0).traceId());
        assertEquals("USER", auditRows.get(0).source());
        assertEquals("SUCCESS", auditRows.get(0).result());

        // 重复 requestId + 同内容：时间推进、trace 头不同也返回当前结果，不重复写公告/动作/审计，原 trace 保持。
        f.clock().advance(Duration.ofSeconds(5));
        AnnouncementDetail replay = create(admin, requestId, "trace-other-0001", "系统维护通知", "第一行\n第二行", "MAINTENANCE", true);
        assertEquals(created, replay);
        assertEquals(1, f.jdbc().queryForObject("select count(*) from announcement where created_by=?", Integer.class, admin.toString()));
        assertEquals(1, actions(a.announcementId()));
        assertEquals(1, auditCountFor(a.announcementId()));
        assertEquals("trace-create-0001", f.jdbc().queryForObject("select trace_id from announcement_action where announcement_id=? and action='CREATE'", String.class, a.announcementId().toString()));
        assertEquals("trace-create-0001", f.jdbc().queryForObject("select trace_id from user_audit where target_id=? and action='ANNOUNCEMENT_CREATE'", String.class, a.announcementId().toString()));

        // 同号不同内容（标题/正文/分类/置顶任一变化）或挪用于编辑/发布：409 REQUEST_CONFLICT，不写库。
        error(() -> create(admin, requestId, null, "另一个标题", "第一行\n第二行", "MAINTENANCE", true), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> create(admin, requestId, null, "系统维护通知", "另一段正文", "MAINTENANCE", true), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> create(admin, requestId, null, "系统维护通知", "第一行\n第二行", "NOTICE", true), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> create(admin, requestId, null, "系统维护通知", "第一行\n第二行", "MAINTENANCE", false), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.update(admin, a.announcementId(), update(requestId, "系统维护通知", "第一行\n第二行", "MAINTENANCE", true, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.act(admin, a.announcementId(), action(requestId, ACTION_PUBLISH, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        assertEquals(1, actions(a.announcementId()));
        assertEquals(1, auditCountFor(a.announcementId()));
        assertEquals(1L, announcements.getAdmin(admin, a.announcementId()).announcement().revision());

        // 缺省/非法 X-Trace-Id 回退为 requestId，动作与审计记录一致。
        UUID admin2 = admin();
        UUID fallbackReq = UUID.randomUUID();
        AnnouncementDetail fallback = create(admin2, fallbackReq, null, "公告", "正文", "NOTICE", false);
        assertEquals(fallbackReq.toString(), f.jdbc().queryForObject("select trace_id from announcement_action where announcement_id=? and action='CREATE'", String.class, fallback.announcement().announcementId().toString()));
        assertEquals(1, f.jdbc().queryForObject("select count(*) from user_audit where action='ANNOUNCEMENT_CREATE' and target_id=? and trace_id=?", Integer.class, fallback.announcement().announcementId().toString(), fallbackReq.toString()));
        UUID invalidReq = UUID.randomUUID();
        AnnouncementDetail invalidHeader = create(admin2, invalidReq, "bad trace!", "公告二", "正文", "NOTICE", false);
        assertEquals(invalidReq.toString(), f.jdbc().queryForObject("select trace_id from announcement_action where announcement_id=? and action='CREATE'", String.class, invalidHeader.announcement().announcementId().toString()));
        UUID longReq = UUID.randomUUID();
        AnnouncementDetail longHeader = create(admin2, longReq, "x".repeat(65), "公告三", "正文", "NOTICE", false);
        assertEquals(longReq.toString(), f.jdbc().queryForObject("select trace_id from announcement_action where announcement_id=? and action='CREATE'", String.class, longHeader.announcement().announcementId().toString()));

        // 字段校验（422）与角色/格式错误均不落库。
        UUID admin3 = admin();
        UUID badReq = UUID.randomUUID();
        for (String bad : new String[]{null, "", "   ", "公".repeat(121), "公告\n第二行", "公告\u0000"}) {
            error(() -> create(admin3, badReq, null, bad, "正文", "NOTICE", false), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        for (String bad : new String[]{null, "", "   ", "文".repeat(4001), "含\r回车", "含\t制表", "含\u0000", "含\u001b"}) {
            error(() -> create(admin3, badReq, null, "公告", bad, "NOTICE", false), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        for (String bad : new String[]{null, "", "notice", "NEWS"}) {
            error(() -> create(admin3, badReq, null, "公告", "正文", bad, false), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        error(() -> announcements.create(admin3, new CreateInput(badReq, "公告", "正文", "NOTICE", null), null), "ANNOUNCEMENT_INPUT_INVALID", 422);
        error(() -> announcements.create(admin3, null, null), "VALIDATION_FAILED", 400);
        error(() -> announcements.create(admin3, new CreateInput(null, "公告", "正文", "NOTICE", false), null), "VALIDATION_FAILED", 400);
        error(() -> announcements.create(UUID.randomUUID(), new CreateInput(badReq, "公告", "正文", "NOTICE", false), null), "ACCESS_DENIED", 403);
        error(() -> announcements.create(user(), new CreateInput(badReq, "公告", "正文", "NOTICE", false), null), "ACCESS_DENIED", 403);
        error(() -> announcements.create(null, new CreateInput(badReq, "公告", "正文", "NOTICE", false), null), "AUTH_REQUIRED", 401);
        assertEquals(0, f.jdbc().queryForObject("select count(*) from announcement where created_by=?", Integer.class, admin3.toString()));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from announcement_action where request_id=?", Integer.class, badReq.toString()));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from user_audit where operator_id=?", Integer.class, admin3.toString()));
    }

    // ---------- 状态机、编辑、版本、幂等与用户可见性 ----------

    @Test void lifecycleEnforcesStateMachineRevisionUpdateAndIdempotency() {
        UUID admin = admin(), member = user();
        Instant t0 = f.clock().instant();
        UUID createReq = UUID.randomUUID();
        AnnouncementDetail created = create(admin, createReq, "trace-create-0001", "系统维护通知", "第一行\n第二行", "MAINTENANCE", true);
        UUID id = created.announcement().announcementId();
        // 草稿对用户不可见，管理员可按状态筛选。
        assertTrue(announcements.listPublished(member).items().isEmpty());
        assertTrue(announcements.listAll(admin, PUBLISHED).items().isEmpty());
        assertEquals(List.of(id), announcements.listAll(admin, DRAFT).items().stream().map(Announcement::announcementId).toList());

        // 编辑草稿：状态/发布时间不变，版本+1，写 UPDATE 动作与审计。
        f.clock().advance(Duration.ofSeconds(1));
        UUID updateReq = UUID.randomUUID();
        AnnouncementDetail edited = announcements.update(admin, id, update(updateReq, "  系统维护通知（更新）  ", "更新后的正文", "UPDATE", false, 1L), "trace-update-0001");
        assertEquals("系统维护通知（更新）", edited.announcement().title());
        assertEquals("更新后的正文", edited.announcement().body());
        assertEquals("UPDATE", edited.announcement().category());
        assertFalse(edited.announcement().pinned());
        assertEquals(DRAFT, edited.announcement().status());
        assertNull(edited.announcement().publishedAt());
        assertEquals(2L, edited.announcement().revision());
        assertEquals(t0, edited.announcement().createdAt());
        assertEquals(f.clock().instant(), edited.announcement().updatedAt());
        assertEquals(2, edited.actions().size());
        AnnouncementAction updateAction = edited.actions().get(1);
        assertEquals(ACTION_UPDATE, updateAction.action());
        assertEquals(DRAFT, updateAction.fromStatus());
        assertEquals(DRAFT, updateAction.toStatus());
        assertEquals("trace-update-0001", updateAction.traceId());
        assertEquals(updateReq, updateAction.requestId());
        assertEquals(f.clock().instant(), updateAction.createdAt());
        assertEquals(1, auditCount("ANNOUNCEMENT_UPDATE", id, admin));

        // 版本不符：409，不写入新动作/审计。
        f.clock().advance(Duration.ofSeconds(1));
        error(() -> announcements.update(admin, id, update(UUID.randomUUID(), "过期编辑", "正文", "NOTICE", false, 1L), null), "ANNOUNCEMENT_REVISION_CONFLICT", 409);
        assertEquals(2, actions(id));
        assertEquals(2, auditCountFor(id));
        assertEquals(2L, announcements.getAdmin(admin, id).announcement().revision());
        assertEquals("系统维护通知（更新）", announcements.getAdmin(admin, id).announcement().title());

        // 同 requestId 同内容重放（旧 expectedRevision）：返回当前结果，不新增动作/审计/审计 trace 保持。
        f.clock().advance(Duration.ofSeconds(1));
        AnnouncementDetail replayEdit = announcements.update(admin, id, update(updateReq, "系统维护通知（更新）", "更新后的正文", "UPDATE", false, 1L), "trace-replay-0001");
        assertEquals(edited, replayEdit);
        assertEquals(2, actions(id));
        assertEquals(2, auditCountFor(id));
        assertEquals("trace-update-0001", f.jdbc().queryForObject("select trace_id from announcement_action where announcement_id=? and action='UPDATE'", String.class, id.toString()));
        // 同号不同内容：409 REQUEST_CONFLICT。
        error(() -> announcements.update(admin, id, update(updateReq, "另一个标题", "更新后的正文", "UPDATE", false, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        assertEquals(2, actions(id));

        // 首次发布：DRAFT→PUBLISHED，published_at=本次发布时间，写 PUBLISH 动作与审计。
        f.clock().advance(Duration.ofSeconds(1));
        Instant publishedAt = f.clock().instant();
        UUID publishReq = UUID.randomUUID();
        AnnouncementDetail published = announcements.act(admin, id, action(publishReq, ACTION_PUBLISH, 2L), "trace-publish-0001");
        assertEquals(PUBLISHED, published.announcement().status());
        assertEquals(3L, published.announcement().revision());
        assertEquals(publishedAt, published.announcement().publishedAt());
        assertEquals(publishedAt, published.announcement().updatedAt());
        AnnouncementAction publishAction = published.actions().get(2);
        assertEquals(ACTION_PUBLISH, publishAction.action());
        assertEquals(DRAFT, publishAction.fromStatus());
        assertEquals(PUBLISHED, publishAction.toStatus());
        assertEquals("trace-publish-0001", publishAction.traceId());
        assertEquals(publishedAt, publishAction.createdAt());
        assertEquals(1, auditCount("ANNOUNCEMENT_PUBLISH", id, admin));
        assertEquals(publishedAt, f.jdbc().queryForObject("select published_at from announcement where announcement_id=?", Timestamp.class, id.toString()).toInstant());

        // 发布后用户可见且只返回已发布投影；管理员列表含 PUBLISHED。
        List<PublishedAnnouncement> visible = announcements.listPublished(member).items();
        assertEquals(1, visible.size());
        PublishedAnnouncement view = visible.get(0);
        assertEquals(id, view.announcementId());
        assertEquals("系统维护通知（更新）", view.title());
        assertEquals("更新后的正文", view.body());
        assertEquals("UPDATE", view.category());
        assertFalse(view.pinned());
        assertEquals(publishedAt, view.publishedAt());
        assertEquals(t0, view.createdAt());
        assertEquals(publishedAt, view.updatedAt());
        assertEquals(List.of(id), announcements.listAll(admin, PUBLISHED).items().stream().map(Announcement::announcementId).toList());

        // 已发布不可再次 PUBLISH；非法动作不写库。
        error(() -> announcements.act(admin, id, action(UUID.randomUUID(), ACTION_PUBLISH, 3L), null), "ANNOUNCEMENT_STATUS_INVALID", 422);
        assertEquals(3, actions(id));
        assertEquals(3, auditCountFor(id));

        // 发布状态下编辑：状态与 published_at 不变，版本+1；用户列表反映新标题。
        f.clock().advance(Duration.ofSeconds(1));
        UUID editPublishedReq = UUID.randomUUID();
        AnnouncementDetail editPublished = announcements.update(admin, id, update(editPublishedReq, "系统维护通知（已发布修订）", "修订正文", "NOTICE", true, 3L), "trace-update-0002");
        assertEquals(PUBLISHED, editPublished.announcement().status());
        assertEquals(4L, editPublished.announcement().revision());
        assertEquals(publishedAt, editPublished.announcement().publishedAt());
        assertEquals("系统维护通知（已发布修订）", announcements.listPublished(member).items().get(0).title());

        // 下线：PUBLISHED→OFFLINE，保留最近发布时间；用户不可见，管理员可按状态查到。
        f.clock().advance(Duration.ofSeconds(1));
        Instant offlineAt = f.clock().instant();
        UUID offlineReq = UUID.randomUUID();
        AnnouncementDetail offline = announcements.act(admin, id, action(offlineReq, ACTION_OFFLINE, 4L), "trace-offline-0001");
        assertEquals(OFFLINE, offline.announcement().status());
        assertEquals(5L, offline.announcement().revision());
        assertEquals(publishedAt, offline.announcement().publishedAt());
        assertEquals(offlineAt, offline.announcement().updatedAt());
        AnnouncementAction offlineAction = offline.actions().get(4);
        assertEquals(ACTION_OFFLINE, offlineAction.action());
        assertEquals(PUBLISHED, offlineAction.fromStatus());
        assertEquals(OFFLINE, offlineAction.toStatus());
        assertEquals(1, auditCount("ANNOUNCEMENT_OFFLINE", id, admin));
        assertTrue(announcements.listPublished(member).items().isEmpty());
        assertEquals(List.of(id), announcements.listAll(admin, OFFLINE).items().stream().map(Announcement::announcementId).toList());
        // 已下线不可再次下线，也不可重复“发布”跳过状态（已是 OFFLINE 时可重新发布，下文验证）。
        error(() -> announcements.act(admin, id, action(UUID.randomUUID(), ACTION_OFFLINE, 5L), null), "ANNOUNCEMENT_STATUS_INVALID", 422);
        assertEquals(5, actions(id));

        // 下线状态下编辑：仍为 OFFLINE，发布时间保留。
        f.clock().advance(Duration.ofSeconds(1));
        AnnouncementDetail editOffline = announcements.update(admin, id, update(UUID.randomUUID(), "下线后修订", "修订正文二", "OTHER", false, 5L), null);
        assertEquals(OFFLINE, editOffline.announcement().status());
        assertEquals(6L, editOffline.announcement().revision());
        assertEquals(publishedAt, editOffline.announcement().publishedAt());
        assertTrue(announcements.listPublished(member).items().isEmpty());
        assertEquals(3, auditCount("ANNOUNCEMENT_UPDATE", id, admin));

        // 重新发布：OFFLINE→PUBLISHED，published_at 更新为本次发布时间，用户重新可见。
        f.clock().advance(Duration.ofSeconds(1));
        Instant republishedAt = f.clock().instant();
        UUID republishReq = UUID.randomUUID();
        AnnouncementDetail republished = announcements.act(admin, id, action(republishReq, ACTION_PUBLISH, 6L), "trace-publish-0002");
        assertEquals(PUBLISHED, republished.announcement().status());
        assertEquals(7L, republished.announcement().revision());
        assertEquals(republishedAt, republished.announcement().publishedAt());
        assertEquals(republishedAt, f.jdbc().queryForObject("select published_at from announcement where announcement_id=?", Timestamp.class, id.toString()).toInstant());
        assertEquals(2, auditCount("ANNOUNCEMENT_PUBLISH", id, admin));
        PublishedAnnouncement republishedView = announcements.listPublished(member).items().get(0);
        assertEquals(id, republishedView.announcementId());
        assertEquals("下线后修订", republishedView.title());
        assertEquals(republishedAt, republishedView.publishedAt());

        // 创建/编辑/发布编号在后续状态变化后重放：按原内容摘要幂等返回当前最新结果，不新增动作/审计。
        f.clock().advance(Duration.ofSeconds(1));
        AnnouncementDetail replayCreateAfter = announcements.create(admin, new CreateInput(createReq, "系统维护通知", "第一行\n第二行", "MAINTENANCE", true), "trace-replay-create");
        assertEquals(republished, replayCreateAfter);
        AnnouncementDetail replayUpdateAfter = announcements.update(admin, id, update(updateReq, "系统维护通知（更新）", "更新后的正文", "UPDATE", false, 1L), null);
        assertEquals(republished, replayUpdateAfter);
        assertEquals(7, actions(id));
        assertEquals(7, auditCountFor(id));
        AnnouncementDetail replayPublish = announcements.act(admin, id, action(publishReq, ACTION_PUBLISH, 2L), null);
        assertEquals(republished, replayPublish);
        assertEquals(7, actions(id));
        assertEquals(7, auditCountFor(id));
        error(() -> announcements.act(admin, id, action(publishReq, ACTION_OFFLINE, 6L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.act(admin, id, action(publishReq, ACTION_PUBLISH, 7L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.create(admin, new CreateInput(publishReq, "主题", "正文", "NOTICE", false), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.update(admin, id, update(offlineReq, "标题", "正文", "NOTICE", false, 7L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);

        // 未知/非状态转换动作 422；动作与编辑的版本冲突、未知公告 404，均不写库。
        for (String bad : new String[]{"UPDATE", "CREATE", "DELETE", "publish", ""}) {
            error(() -> announcements.act(admin, id, action(UUID.randomUUID(), bad, 7L), null), "ANNOUNCEMENT_STATUS_INVALID", 422);
        }
        error(() -> announcements.act(admin, id, action(UUID.randomUUID(), ACTION_PUBLISH, 6L), null), "ANNOUNCEMENT_REVISION_CONFLICT", 409);
        error(() -> announcements.act(admin, UUID.randomUUID(), action(UUID.randomUUID(), ACTION_PUBLISH, 1L), null), "ANNOUNCEMENT_NOT_FOUND", 404);
        error(() -> announcements.update(admin, UUID.randomUUID(), update(UUID.randomUUID(), "主题", "正文", "NOTICE", false, 1L), null), "ANNOUNCEMENT_NOT_FOUND", 404);
        error(() -> announcements.getAdmin(admin, UUID.randomUUID()), "ANNOUNCEMENT_NOT_FOUND", 404);
        error(() -> announcements.update(admin, id, update(UUID.randomUUID(), "标题", "正文", "NOTICE", false, 6L), null), "ANNOUNCEMENT_REVISION_CONFLICT", 409);
        assertEquals(7, actions(id));
        assertEquals(7, auditCountFor(id));
        assertEquals(7L, announcements.getAdmin(admin, id).announcement().revision());
    }

    // ---------- 排序、上限与角色/筛选 ----------

    @Test void publishedListIsPinnedFirstThenNewestPublishedAndBoundedTo50() {
        UUID admin = admin(), member = user();
        Instant base = f.clock().instant();
        // 置顶优先；置顶组内与普通组内均按发布时间倒序；草稿/下线永不出现。
        UUID pinnedOlder = seed(admin, "置顶旧公告", PUBLISHED, true, base.plusSeconds(1000), base.plusSeconds(1000));
        UUID plainNewest = seed(admin, "普通最新公告", PUBLISHED, false, base.plusSeconds(30), base.plusSeconds(30));
        UUID pinnedNewer = seed(admin, "置顶新公告", PUBLISHED, true, base.plusSeconds(1001), base.plusSeconds(1001));
        seed(admin, "草稿公告", DRAFT, true, null, base.plusSeconds(40));
        seed(admin, "下线公告", OFFLINE, true, base.plusSeconds(2000), base.plusSeconds(2000));
        List<UUID> ordered = announcements.listPublished(member).items().stream().map(PublishedAnnouncement::announcementId).toList();
        assertEquals(List.of(pinnedNewer, pinnedOlder, plainNewest), ordered);

        // 追加 55 条非置顶已发布公告：只返回前 50 条，置顶两条仍在最前，其余按发布时间倒序。
        List<UUID> extra = new ArrayList<>();
        for (int i = 0; i < 55; i++) extra.add(seed(admin, "已发布公告 " + i, PUBLISHED, false, base.plusSeconds(100 + i), base.plusSeconds(100 + i)));
        List<PublishedAnnouncement> page = announcements.listPublished(member).items();
        assertEquals(50, page.size());
        assertEquals(List.of(pinnedNewer, pinnedOlder), page.subList(0, 2).stream().map(PublishedAnnouncement::announcementId).toList());
        assertEquals(extra.get(54), page.get(2).announcementId());
        assertEquals(extra.get(7), page.get(49).announcementId());
        Set<UUID> ids = new HashSet<>(page.stream().map(PublishedAnnouncement::announcementId).toList());
        for (int i = 0; i < 7; i++) assertFalse(ids.contains(extra.get(i)));
        assertFalse(ids.contains(plainNewest));
        // 置顶组内部与普通组内部均按 publishedAt 倒序。
        for (int i = 1; i < 2; i++) assertFalse(page.get(i).publishedAt().isAfter(page.get(i - 1).publishedAt()));
        for (int i = 3; i < page.size(); i++) assertFalse(page.get(i).publishedAt().isAfter(page.get(i - 1).publishedAt()));
        for (PublishedAnnouncement item : page) {
            assertNotNull(item.publishedAt());
            assertEquals("NOTICE", item.category());
        }
        error(() -> announcements.listPublished(null), "AUTH_REQUIRED", 401);
    }

    @Test void adminListIsBoundedOrderedAndFilterableAndRoleChecked() {
        UUID admin = admin(), member = user(), disabledAdmin = account("ADMIN", "DISABLED");
        Instant base = f.clock().instant();
        // 101 条草稿：管理员列表最多最近 100 条（按 updated_at 倒序），状态筛选精确匹配。
        List<UUID> drafts = new ArrayList<>();
        for (int i = 0; i < 101; i++) drafts.add(seed(admin, "草稿 " + i, DRAFT, false, null, base.plusSeconds(i)));
        UUID published = seed(admin, "已发布公告", PUBLISHED, true, base.plusSeconds(3000), base.plusSeconds(3000));
        UUID offline = seed(admin, "已下线公告", OFFLINE, false, base.plusSeconds(3001), base.plusSeconds(3001));

        AnnouncementList all = announcements.listAll(admin, null);
        assertEquals(100, all.items().size());
        assertEquals(offline, all.items().get(0).announcementId());
        assertEquals(published, all.items().get(1).announcementId());
        assertEquals(drafts.get(100), all.items().get(2).announcementId());
        assertEquals(drafts.get(3), all.items().get(99).announcementId());
        for (int i = 1; i < all.items().size(); i++) assertFalse(all.items().get(i).updatedAt().isAfter(all.items().get(i - 1).updatedAt()));

        List<Announcement> filteredDrafts = announcements.listAll(admin, DRAFT).items();
        assertEquals(100, filteredDrafts.size());
        assertTrue(filteredDrafts.stream().allMatch(a -> DRAFT.equals(a.status())));
        assertEquals(drafts.get(100), filteredDrafts.get(0).announcementId());
        assertEquals(drafts.get(1), filteredDrafts.get(99).announcementId());
        assertEquals(List.of(published), announcements.listAll(admin, PUBLISHED).items().stream().map(Announcement::announcementId).toList());
        assertEquals(List.of(offline), announcements.listAll(admin, OFFLINE).items().stream().map(Announcement::announcementId).toList());
        error(() -> announcements.listAll(admin, "ARCHIVED"), "VALIDATION_FAILED", 400);
        error(() -> announcements.listAll(admin, "draft"), "VALIDATION_FAILED", 400);
        error(() -> announcements.listAll(admin, ""), "VALIDATION_FAILED", 400);

        // 角色：普通用户、禁用管理员、未知账号均 403；未登录 401；被拒绝的写不改库。
        error(() -> announcements.listAll(member, null), "ACCESS_DENIED", 403);
        error(() -> announcements.listAll(disabledAdmin, null), "ACCESS_DENIED", 403);
        error(() -> announcements.listAll(UUID.randomUUID(), null), "ACCESS_DENIED", 403);
        error(() -> announcements.listAll(null, null), "AUTH_REQUIRED", 401);
        error(() -> announcements.getAdmin(member, published), "ACCESS_DENIED", 403);
        error(() -> announcements.getAdmin(disabledAdmin, published), "ACCESS_DENIED", 403);
        error(() -> announcements.create(disabledAdmin, new CreateInput(UUID.randomUUID(), "主题", "正文", "NOTICE", false), null), "ACCESS_DENIED", 403);
        error(() -> announcements.create(member, new CreateInput(UUID.randomUUID(), "主题", "正文", "NOTICE", false), null), "ACCESS_DENIED", 403);
        error(() -> announcements.update(disabledAdmin, published, update(UUID.randomUUID(), "主题", "正文", "NOTICE", false, 1L), null), "ACCESS_DENIED", 403);
        error(() -> announcements.update(member, published, update(UUID.randomUUID(), "主题", "正文", "NOTICE", false, 1L), null), "ACCESS_DENIED", 403);
        error(() -> announcements.act(disabledAdmin, published, action(UUID.randomUUID(), ACTION_OFFLINE, 1L), null), "ACCESS_DENIED", 403);
        error(() -> announcements.act(member, published, action(UUID.randomUUID(), ACTION_OFFLINE, 1L), null), "ACCESS_DENIED", 403);
        assertEquals(PUBLISHED, announcements.getAdmin(admin, published).announcement().status());
        assertEquals(1L, announcements.getAdmin(admin, published).announcement().revision());
        assertEquals(0, actions(published));

        // 管理员列表按最近更新时间排序：更新最旧草稿后移到列表首位。
        f.clock().advance(Duration.ofSeconds(4000));
        announcements.update(admin, drafts.get(0), update(UUID.randomUUID(), "草稿 0 更新", "正文", "NOTICE", false, 1L), null);
        assertEquals(drafts.get(0), announcements.listAll(admin, DRAFT).items().get(0).announcementId());
        assertEquals(2L, announcements.getAdmin(admin, drafts.get(0)).announcement().revision());
    }

    // ---------- requestId 作用域与冲突 ----------

    @Test void requestIdsAreScopedByActorAndRejectMisuse() {
        UUID adminA = admin(), adminB = admin();
        UUID r1 = UUID.randomUUID(), r2 = UUID.randomUUID(), r3 = UUID.randomUUID();
        AnnouncementDetail a1 = create(adminA, r1, "trace-a-0001", "公告一", "正文一", "NOTICE", false);
        AnnouncementDetail a2 = create(adminA, r2, "trace-a-0002", "公告二", "正文二", "OTHER", true);
        UUID id1 = a1.announcement().announcementId(), id2 = a2.announcement().announcementId();

        // 创建编号不能挪作编辑/发布；编辑编号不能挪作创建/发布；不能跨公告复用。
        error(() -> announcements.update(adminA, id1, update(r1, "公告一", "正文一", "NOTICE", false, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.act(adminA, id1, action(r1, ACTION_PUBLISH, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.create(adminA, new CreateInput(r2, "新公告", "正文", "NOTICE", false), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.update(adminA, id2, update(r2, "公告二改", "正文二", "OTHER", true, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.act(adminA, id2, action(r2, ACTION_PUBLISH, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);

        // 创建 r1 同内容重放返回当前结果；不同内容冲突。
        f.clock().advance(Duration.ofSeconds(1));
        assertEquals(a1, create(adminA, r1, null, "公告一", "正文一", "NOTICE", false));
        error(() -> create(adminA, r1, null, "公告一", "正文一", "NOTICE", true), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);

        // 编辑 r3 作用在 id2；同一编号用于 id1 冲突；同内容重放返回当前结果。
        f.clock().advance(Duration.ofSeconds(1));
        AnnouncementDetail updated2 = announcements.update(adminA, id2, update(r3, "公告二修订", "正文二修订", "UPDATE", false, 1L), "trace-a-0003");
        assertEquals(2L, updated2.announcement().revision());
        error(() -> announcements.update(adminA, id1, update(r3, "公告二修订", "正文二修订", "UPDATE", false, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        assertEquals(updated2, announcements.update(adminA, id2, update(r3, "公告二修订", "正文二修订", "UPDATE", false, 1L), null));

        // 发布编号 r4 只能用于该公告的 PUBLISH；跨公告/换动作/挪作创建均冲突。
        f.clock().advance(Duration.ofSeconds(1));
        UUID r4 = UUID.randomUUID();
        AnnouncementDetail published2 = announcements.act(adminA, id2, action(r4, ACTION_PUBLISH, 2L), "trace-a-0004");
        assertEquals(3L, published2.announcement().revision());
        error(() -> announcements.act(adminA, id1, action(r4, ACTION_PUBLISH, 1L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.act(adminA, id2, action(r4, ACTION_OFFLINE, 3L), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        error(() -> announcements.create(adminA, new CreateInput(r4, "新公告", "正文", "NOTICE", false), null), "ANNOUNCEMENT_REQUEST_CONFLICT", 409);
        assertEquals(published2, announcements.act(adminA, id2, action(r4, ACTION_PUBLISH, 2L), null));

        // 同一 requestId 在不同管理员之间互相独立；各管理员仅一条幂等动作。
        AnnouncementDetail b1 = create(adminB, r1, "trace-b-0001", "另一位管理员的公告", "正文", "NOTICE", true);
        assertEquals(adminB, b1.announcement().createdBy());
        assertEquals(2, f.jdbc().queryForObject("select count(*) from announcement_action where request_id=?", Integer.class, r1.toString()));
        assertEquals(1, actions(id1));
        assertEquals(3, actions(id2));
        assertEquals(1, actions(b1.announcement().announcementId()));
    }

    // ---------- 并发：幂等重放、内容冲突与同版本竞争 ----------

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

    @Test void concurrentReplaysConflictAndSameRevisionRacesAreSerialized() throws Exception {
        UUID admin = admin();
        // 1) 同 requestId 同内容并发创建：只写一条公告/动作/审计，两者都成功。
        UUID createReq = UUID.randomUUID();
        List<Object> created = runConcurrently(2, i -> create(admin, createReq, "trace-create-0001", "并发公告", "正文", "NOTICE", false));
        for (Object outcome : created) {
            assertTrue(outcome instanceof AnnouncementDetail, "unexpected concurrent outcome: " + outcome);
            assertEquals(1L, ((AnnouncementDetail) outcome).announcement().revision());
        }
        assertEquals(1, f.jdbc().queryForObject("select count(*) from announcement where created_by=?", Integer.class, admin.toString()));
        assertEquals(1, f.jdbc().queryForObject("select count(*) from announcement_action where actor_id=? and request_id=?", Integer.class, admin.toString(), createReq.toString()));
        assertEquals(1, f.jdbc().queryForObject("select count(*) from user_audit where action='ANNOUNCEMENT_CREATE' and operator_id=?", Integer.class, admin.toString()));
        UUID id = announcements.listAll(admin, null).items().get(0).announcementId();

        // 2) 同 requestId 不同内容并发创建：恰好一个成功、一个 409 REQUEST_CONFLICT，只写一条。
        UUID clashReq = UUID.randomUUID();
        List<Object> clash = runConcurrently(2, i -> create(admin, clashReq, null, "并发公告" + i, "正文", "NOTICE", false));
        long createdCount = clash.stream().filter(o -> o instanceof AnnouncementDetail).count();
        long conflictCount = clash.stream().filter(o -> o instanceof BusinessException e && "ANNOUNCEMENT_REQUEST_CONFLICT".equals(e.code())).count();
        assertEquals(1, createdCount, "exactly one create must win: " + clash);
        assertEquals(1, conflictCount, "exactly one create must conflict: " + clash);
        assertEquals(2, f.jdbc().queryForObject("select count(*) from announcement where created_by=?", Integer.class, admin.toString()));

        // 3) 两个不同 requestId 争用同一 expectedRevision 编辑：恰好一个成功、一个 409 REVISION_CONFLICT；只追加一条动作/审计。
        List<Object> updateRace = runConcurrently(2, i -> announcements.update(admin, id,
                update(UUID.randomUUID(), "并发编辑 " + i, "正文", "NOTICE", false, 1L), null));
        long updated = updateRace.stream().filter(o -> o instanceof AnnouncementDetail).count();
        long revisionConflicts = updateRace.stream().filter(o -> o instanceof BusinessException e && "ANNOUNCEMENT_REVISION_CONFLICT".equals(e.code())).count();
        assertEquals(1, updated, "exactly one update must win: " + updateRace);
        assertEquals(1, revisionConflicts, "exactly one update must conflict: " + updateRace);
        assertEquals(2L, announcements.getAdmin(admin, id).announcement().revision());
        assertEquals(2, actions(id));

        // 4) 同一 PUBLISH requestId 并发重放：只执行一次发布，版本只 +1，两者都拿到 PUBLISHED。
        UUID publishReq = UUID.randomUUID();
        List<Object> publishRace = runConcurrently(2, i -> announcements.act(admin, id, action(publishReq, ACTION_PUBLISH, 2L), "trace-publish-0001"));
        for (Object outcome : publishRace) {
            assertTrue(outcome instanceof AnnouncementDetail, "unexpected concurrent outcome: " + outcome);
            AnnouncementDetail detail = (AnnouncementDetail) outcome;
            assertEquals(PUBLISHED, detail.announcement().status());
            assertEquals(3L, detail.announcement().revision());
        }
        assertEquals(3, actions(id));
        assertEquals(1, auditCount("ANNOUNCEMENT_PUBLISH", id, admin));

        // 5) 两个不同 requestId 争用同一 expectedRevision 下线：恰好一个成功、一个 409。
        List<Object> offlineRace = runConcurrently(2, i -> announcements.act(admin, id, action(UUID.randomUUID(), ACTION_OFFLINE, 3L), null));
        long offlineOk = offlineRace.stream().filter(o -> o instanceof AnnouncementDetail).count();
        long offlineConflicts = offlineRace.stream().filter(o -> o instanceof BusinessException e && "ANNOUNCEMENT_REVISION_CONFLICT".equals(e.code())).count();
        assertEquals(1, offlineOk, "exactly one offline must win: " + offlineRace);
        assertEquals(1, offlineConflicts, "exactly one offline must conflict: " + offlineRace);
        assertEquals(4L, announcements.getAdmin(admin, id).announcement().revision());
        assertEquals(OFFLINE, announcements.getAdmin(admin, id).announcement().status());
        assertEquals(4, actions(id));
        assertEquals(4, auditCountFor(id));
    }

    // ---------- 字段边界、响应白名单与审计原子性 ----------

    @SuppressWarnings("unchecked")
    private static Set<String> keys(Map<?, ?> map) {
        Set<String> keys = new HashSet<>();
        for (Object key : map.keySet()) keys.add(String.valueOf(key));
        return keys;
    }

    @SuppressWarnings("unchecked")
    @Test void boundariesWhitelistAndAuditAtomicity() throws Exception {
        UUID admin = admin();
        // 标题 120 / 正文 4000 边界可接受并完整保存；NFC 归一化；全部分类可用。
        String title120 = "公".repeat(120);
        String body4000 = "第一行\n" + "文".repeat(3996);
        AnnouncementDetail boundary = create(admin, UUID.randomUUID(), null, title120, body4000, "NOTICE", false);
        assertEquals(title120, boundary.announcement().title());
        assertEquals(body4000, boundary.announcement().body());
        assertEquals(title120, f.jdbc().queryForObject("select title from announcement where announcement_id=?", String.class, boundary.announcement().announcementId().toString()));
        assertEquals(body4000, f.jdbc().queryForObject("select body from announcement where announcement_id=?", String.class, boundary.announcement().announcementId().toString()));
        assertEquals("é", create(admin, UUID.randomUUID(), null, "e\u0301", "e\u0301", "NOTICE", false).announcement().title());
        for (String category : new String[]{"NOTICE", "MAINTENANCE", "UPDATE", "OTHER"}) {
            f.clock().advance(Duration.ofSeconds(1));
            assertEquals(category, create(admin, UUID.randomUUID(), null, "分类 " + category, "正文", category, false).announcement().category());
        }
        int announcementsBefore = f.jdbc().queryForObject("select count(*) from announcement", Integer.class);
        int actionsBefore = f.jdbc().queryForObject("select count(*) from announcement_action", Integer.class);
        int auditsBefore = f.jdbc().queryForObject("select count(*) from user_audit", Integer.class);
        UUID badReq = UUID.randomUUID();
        for (Object[] bad : new Object[][]{
                {"x".repeat(121), "NOTICE", "正文"},
                {"主题\n第二行", "NOTICE", "正文"},
                {"主题", "NOTICE", "x".repeat(4001)},
                {"主题", "NOTICE", "含\r回车"},
                {"主题", "NOTICE", "含\t制表"},
                {"主题", "NOTICE", "含\u0000"},
                {"主题", "NOTICE", "含\u0085"},
                {"坏\uD800字符", "NOTICE", "正文"},
                {"主题", "NOTICE", "坏\uDC00字符"},
                {"主题", "UNKNOWN", "正文"},
                {"   ", "NOTICE", "正文"},
                {"主题", "NOTICE", "   "},
        }) {
            error(() -> create(admin, badReq, null, (String) bad[0], (String) bad[2], (String) bad[1], false), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        error(() -> announcements.create(admin, new CreateInput(badReq, "主题", "正文", "NOTICE", null), null), "ANNOUNCEMENT_INPUT_INVALID", 422);
        assertEquals(announcementsBefore, f.jdbc().queryForObject("select count(*) from announcement", Integer.class));
        assertEquals(actionsBefore, f.jdbc().queryForObject("select count(*) from announcement_action", Integer.class));
        assertEquals(auditsBefore, f.jdbc().queryForObject("select count(*) from user_audit", Integer.class));

        // 发布后检查响应白名单：不暴露请求摘要、邮箱、密码、会话、密钥等字段。
        UUID detailId = boundary.announcement().announcementId();
        f.clock().advance(Duration.ofSeconds(1));
        announcements.act(admin, detailId, action(UUID.randomUUID(), ACTION_PUBLISH, 1L), "trace-whitelist-0001");
        AnnouncementDetail detail = announcements.getAdmin(admin, detailId);
        AnnouncementList adminList = announcements.listAll(admin, null);
        PublishedAnnouncementList published = announcements.listPublished(admin);
        ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        Map<String, Object> adminMap = json.readValue(json.writeValueAsString(detail), Map.class);
        assertEquals(Set.of("announcement", "actions"), keys(adminMap));
        Map<String, Object> announcementMap = (Map<String, Object>) adminMap.get("announcement");
        assertEquals(Set.of("announcementId", "title", "body", "category", "status", "pinned", "revision", "publishedAt", "createdBy", "updatedBy", "createdAt", "updatedAt"), keys(announcementMap));
        Map<String, Object> actionMap = (Map<String, Object>) ((List<?>) adminMap.get("actions")).get(0);
        assertEquals(Set.of("actionId", "announcementId", "actorId", "action", "fromStatus", "toStatus", "traceId", "requestId", "createdAt"), keys(actionMap));
        Map<String, Object> listMap = json.readValue(json.writeValueAsString(adminList), Map.class);
        assertEquals(Set.of("items"), keys(listMap));
        assertEquals(Set.of("announcementId", "title", "body", "category", "status", "pinned", "revision", "publishedAt", "createdBy", "updatedBy", "createdAt", "updatedAt"),
                keys((Map<String, Object>) ((List<?>) listMap.get("items")).get(0)));
        Map<String, Object> userMap = json.readValue(json.writeValueAsString(published), Map.class);
        assertEquals(Set.of("items"), keys(userMap));
        assertEquals(Set.of("announcementId", "title", "body", "category", "pinned", "publishedAt", "createdAt", "updatedAt"),
                keys((Map<String, Object>) ((List<?>) userMap.get("items")).get(0)));
        String adminJson = json.writeValueAsString(detail);
        String adminListJson = json.writeValueAsString(adminList);
        String userJson = json.writeValueAsString(published);
        for (String sensitive : new String[]{"password", "passwordHash", "email", "session", "secret", "token", "credential", "requestHash"}) {
            assertFalse(adminJson.contains(sensitive), "admin detail leaked " + sensitive + ": " + adminJson);
            assertFalse(adminListJson.contains(sensitive), "admin list leaked " + sensitive + ": " + adminListJson);
            assertFalse(userJson.contains(sensitive), "user list leaked " + sensitive + ": " + userJson);
        }
        assertTrue(adminJson.contains(admin.toString()));
        assertTrue(adminJson.contains("trace-whitelist-0001"));
        assertFalse(userJson.contains(admin.toString()));
        assertFalse(userJson.contains("trace-whitelist-0001"));

        // 审计写入失败时整笔回滚：公告、动作、审计均不落库。
        UUID failingAdmin = admin();
        JdbcTemplate brokenJdbc = new JdbcTemplate(f.jdbc().getDataSource()) {
            @Override public int update(String sql, Object... args) {
                if (sql.startsWith("insert into user_audit")) throw new IllegalStateException("isolated audit failure");
                return super.update(sql, args);
            }
        };
        AnnouncementService broken = new AnnouncementService(brokenJdbc, tx, f.clock());
        UUID failReq = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> broken.create(failingAdmin, new CreateInput(failReq, "审计失败公告", "正文", "NOTICE", false), null));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from announcement where created_by=?", Integer.class, failingAdmin.toString()));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from announcement_action where actor_id=? and request_id=?", Integer.class, failingAdmin.toString(), failReq.toString()));
        assertEquals(0, f.jdbc().queryForObject("select count(*) from user_audit where operator_id=?", Integer.class, failingAdmin.toString()));
        // 失败的审计不阻塞后续正常创建（同一 requestId 未落库，可重新使用）。
        AnnouncementDetail retried = create(failingAdmin, failReq, null, "审计失败公告", "正文", "NOTICE", false);
        assertEquals(DRAFT, retried.announcement().status());
        assertEquals(1, auditCount("ANNOUNCEMENT_CREATE", retried.announcement().announcementId(), failingAdmin));
    }
}
