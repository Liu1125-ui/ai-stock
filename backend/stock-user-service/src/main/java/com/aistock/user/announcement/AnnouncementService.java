package com.aistock.user.announcement;

import static com.aistock.user.announcement.AnnouncementPolicy.*;
import static com.aistock.user.announcement.AnnouncementRecords.*;

import com.aistock.common.BusinessException;
import com.aistock.user.admin.AuditRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * H 批 37 站内公告：用户读取已发布公告；管理员创建、编辑、发布、下线并查看操作历史。
 *
 * 隔离：普通用户列表只查询 PUBLISHED，草稿/下线公告永不返回；管理员接口先校验数据库内 ADMIN + ENABLED 角色。
 * 幂等：announcement_action(actor_id, request_id) 唯一；同一 requestId 且动作/内容一致时返回当前结果、不重复写入；
 * 同号不同动作/内容（由请求内容摘要判定）返回 409 ANNOUNCEMENT_REQUEST_CONFLICT。
 * 并发：事务先锁操作者账号再锁公告行，READ COMMITTED 下读取幂等动作与当前版本；不同 requestId 争用同一
 * expectedRevision 时恰好一个成功、一个 409；每个成功写操作在同事务写操作历史与 user_audit（审计 target=公告编号）。
 * 不提供物理删除；下线使用 OFFLINE 动作。
 */
@Service
public class AnnouncementService {
    static final int USER_LIST_LIMIT = 50;
    static final int ADMIN_LIST_LIMIT = 100;

    static final String AUDIT_CREATE = "ANNOUNCEMENT_CREATE";
    static final String AUDIT_UPDATE = "ANNOUNCEMENT_UPDATE";
    static final String AUDIT_PUBLISH = "ANNOUNCEMENT_PUBLISH";
    static final String AUDIT_OFFLINE = "ANNOUNCEMENT_OFFLINE";

    private static final String ANNOUNCEMENT_COLUMNS = "announcement_id,title,body,category,status,pinned,revision,published_at,created_by,updated_by,created_at,updated_at";
    private static final String SELECT_ANNOUNCEMENT = "SELECT " + ANNOUNCEMENT_COLUMNS + " FROM announcement";
    private static final String PUBLISHED_COLUMNS = "announcement_id,title,body,category,pinned,published_at,created_at,updated_at";
    private static final String SELECT_PUBLISHED = "SELECT " + PUBLISHED_COLUMNS + " FROM announcement";
    private static final String ACTION_COLUMNS = "action_id,announcement_id,actor_id,action,from_status,to_status,trace_id,request_id,created_at";
    private static final String SELECT_STORED_ACTION = "SELECT " + ACTION_COLUMNS + ",request_hash FROM announcement_action";
    private static final String INSERT_ANNOUNCEMENT = "INSERT INTO announcement(announcement_id,title,body,category,status,pinned,revision,published_at,created_by,updated_by,created_at,updated_at) VALUES (?,?,?,?,?,?,?,NULL,?,?,?,?)";
    private static final String INSERT_ACTION = "INSERT INTO announcement_action(action_id,announcement_id,actor_id,action,from_status,to_status,trace_id,request_id,request_hash,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)";

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final AuditRepository audit;

    @Autowired
    public AnnouncementService(JdbcTemplate db, PlatformTransactionManager manager, Clock clock) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        // 先锁账号/公告行，再读取幂等动作与当前版本；READ COMMITTED 保证锁后读取到最新已提交状态，
        // 避免 REPEATABLE READ 旧快照把并发重放误判为版本冲突。
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
        this.audit = new AuditRepository(db);
    }

    // ---------- 查询 ----------

    /** 已登录用户读取已发布公告：置顶优先、发布时间倒序，最多 50 条。 */
    public PublishedAnnouncementList listPublished(UUID viewer) {
        if (viewer == null) throw authRequired();
        List<PublishedAnnouncement> items = db.query(
                SELECT_PUBLISHED + " WHERE status='PUBLISHED' ORDER BY pinned DESC,published_at DESC,announcement_id ASC LIMIT ?",
                (rs, n) -> published(rs), USER_LIST_LIMIT);
        return new PublishedAnnouncementList(List.copyOf(items));
    }

    /** 管理员查看最近 100 条公告（按最近更新时间倒序），可按状态精确过滤。 */
    public AnnouncementList listAll(UUID admin, String status) {
        requireAdmin(admin, false);
        String filter = filterStatus(status);
        List<Announcement> items = filter == null
                ? db.query(SELECT_ANNOUNCEMENT + " ORDER BY updated_at DESC,announcement_id ASC LIMIT ?",
                        (rs, n) -> announcement(rs), ADMIN_LIST_LIMIT)
                : db.query(SELECT_ANNOUNCEMENT + " WHERE status=? ORDER BY updated_at DESC,announcement_id ASC LIMIT ?",
                        (rs, n) -> announcement(rs), filter, ADMIN_LIST_LIMIT);
        return new AnnouncementList(List.copyOf(items));
    }

    /** 管理员查看任意公告及完整操作历史。 */
    public AnnouncementDetail getAdmin(UUID admin, UUID announcementId) {
        requireAdmin(admin, false);
        if (announcementId == null) throw notFound();
        return detailOf(announcementId);
    }

    // ---------- 创建 ----------

    /** 创建公告（DRAFT）并写入 CREATE 操作历史与审计；同一 requestId 同内容幂等返回当前结果。 */
    public AnnouncementDetail create(UUID admin, CreateInput input, String traceHeader) {
        if (admin == null) throw authRequired();
        if (input == null || input.requestId() == null) throw validation("公告请求格式不正确");
        String title = title(input.title());
        String body = body(input.body());
        String category = category(input.category());
        boolean pinned = pinned(input.pinned());
        UUID requestId = input.requestId();
        String trace = trace(traceHeader, requestId);
        String digest = createDigest(title, body, category, pinned);
        try {
            AnnouncementDetail detail = tx.execute(status -> {
                requireAdmin(admin, true);
                StoredAction existing = findActionByRequest(admin, requestId);
                if (existing != null) return replayCreate(existing, digest);
                Instant now = now();
                UUID announcementId = UUID.randomUUID();
                db.update(INSERT_ANNOUNCEMENT, announcementId.toString(), title, body, category, DRAFT, pinned, 1L,
                        admin.toString(), admin.toString(), ts(now), ts(now));
                db.update(INSERT_ACTION, UUID.randomUUID().toString(), announcementId.toString(), admin.toString(),
                        ACTION_CREATE, null, DRAFT, trace, requestId.toString(), digest, ts(now));
                audit.success(admin, announcementId, AUDIT_CREATE, trace, now);
                return detailOf(announcementId);
            });
            if (detail == null) throw new IllegalStateException("Announcement transaction returned no state");
            return detail;
        } catch (DuplicateKeyException duplicate) {
            // 账号行锁已串行化同一管理员的创建；若仍因并发重试撞唯一键，回滚后按幂等/冲突复核。
            StoredAction raced = findActionByRequest(admin, requestId);
            if (raced == null) throw requestConflict();
            return replayCreate(raced, digest);
        }
    }

    // ---------- 编辑 ----------

    /** 编辑公告（任意状态，状态与 published_at 不变）；expectedRevision 不符返回 409。 */
    public AnnouncementDetail update(UUID admin, UUID announcementId, UpdateInput input, String traceHeader) {
        if (admin == null) throw authRequired();
        if (input == null || input.requestId() == null || announcementId == null) throw validation("公告请求格式不正确");
        if (input.expectedRevision() < 0) throw validation("公告版本号不正确");
        String title = title(input.title());
        String body = body(input.body());
        String category = category(input.category());
        boolean pinned = pinned(input.pinned());
        UUID requestId = input.requestId();
        String trace = trace(traceHeader, requestId);
        String digest = updateDigest(announcementId, title, body, category, pinned, input.expectedRevision());
        try {
            AnnouncementDetail detail = tx.execute(status -> {
                requireAdmin(admin, true);
                Announcement current = lockAnnouncement(announcementId);
                if (current == null) throw notFound();
                StoredAction existing = findActionByRequest(admin, requestId);
                if (existing != null) return replayUpdate(existing, announcementId, digest);
                if (current.revision() != input.expectedRevision()) throw revisionConflict();
                Instant now = now();
                int updated = db.update("UPDATE announcement SET title=?,body=?,category=?,pinned=?,revision=revision+1,updated_by=?,updated_at=? WHERE announcement_id=? AND revision=?",
                        title, body, category, pinned, admin.toString(), ts(now), announcementId.toString(), current.revision());
                if (updated != 1) throw revisionConflict();
                db.update(INSERT_ACTION, UUID.randomUUID().toString(), announcementId.toString(), admin.toString(),
                        ACTION_UPDATE, current.status(), current.status(), trace, requestId.toString(), digest, ts(now));
                audit.success(admin, announcementId, AUDIT_UPDATE, trace, now);
                return detailOf(announcementId);
            });
            if (detail == null) throw new IllegalStateException("Announcement transaction returned no state");
            return detail;
        } catch (DuplicateKeyException duplicate) {
            StoredAction raced = findActionByRequest(admin, requestId);
            if (raced == null) throw requestConflict();
            return replayUpdate(raced, announcementId, digest);
        }
    }

    // ---------- 状态动作 ----------

    /** 发布/下线公告；写操作历史与审计，返回最新详情。 */
    public AnnouncementDetail act(UUID admin, UUID announcementId, ActionInput input, String traceHeader) {
        if (admin == null) throw authRequired();
        if (input == null || input.requestId() == null || input.action() == null || announcementId == null)
            throw validation("公告请求格式不正确");
        if (input.expectedRevision() < 0) throw validation("公告版本号不正确");
        String action = requireTransitionAction(input.action());
        UUID requestId = input.requestId();
        String trace = trace(traceHeader, requestId);
        String digest = actionDigest(announcementId, action, input.expectedRevision());
        try {
            AnnouncementDetail detail = tx.execute(status -> {
                requireAdmin(admin, true);
                Announcement current = lockAnnouncement(announcementId);
                if (current == null) throw notFound();
                StoredAction existing = findActionByRequest(admin, requestId);
                if (existing != null) return replayAction(existing, announcementId, action, digest);
                if (current.revision() != input.expectedRevision()) throw revisionConflict();
                String target = targetStatus(action, current.status());
                Instant now = now();
                int updated;
                if (ACTION_PUBLISH.equals(action)) {
                    // 首次发布与重新发布都把 published_at 更新为本次发布时间；下线保留最近发布时间。
                    updated = db.update("UPDATE announcement SET status=?,revision=revision+1,published_at=?,updated_by=?,updated_at=? WHERE announcement_id=? AND revision=?",
                            target, ts(now), admin.toString(), ts(now), announcementId.toString(), current.revision());
                } else {
                    updated = db.update("UPDATE announcement SET status=?,revision=revision+1,updated_by=?,updated_at=? WHERE announcement_id=? AND revision=?",
                            target, admin.toString(), ts(now), announcementId.toString(), current.revision());
                }
                if (updated != 1) throw revisionConflict();
                db.update(INSERT_ACTION, UUID.randomUUID().toString(), announcementId.toString(), admin.toString(),
                        action, current.status(), target, trace, requestId.toString(), digest, ts(now));
                audit.success(admin, announcementId, ACTION_PUBLISH.equals(action) ? AUDIT_PUBLISH : AUDIT_OFFLINE, trace, now);
                return detailOf(announcementId);
            });
            if (detail == null) throw new IllegalStateException("Announcement transaction returned no state");
            return detail;
        } catch (DuplicateKeyException duplicate) {
            StoredAction raced = findActionByRequest(admin, requestId);
            if (raced == null) throw requestConflict();
            return replayAction(raced, announcementId, action, digest);
        }
    }

    // ---------- 幂等复核 ----------

    private AnnouncementDetail replayCreate(StoredAction existing, String digest) {
        if (!ACTION_CREATE.equals(existing.action().action()) || !digest.equals(existing.requestHash())) throw requestConflict();
        return detailOf(existing.action().announcementId());
    }

    private AnnouncementDetail replayUpdate(StoredAction existing, UUID announcementId, String digest) {
        if (!ACTION_UPDATE.equals(existing.action().action())
                || !existing.action().announcementId().equals(announcementId)
                || !digest.equals(existing.requestHash())) throw requestConflict();
        return detailOf(announcementId);
    }

    private AnnouncementDetail replayAction(StoredAction existing, UUID announcementId, String action, String digest) {
        if (!existing.action().action().equals(action)
                || !existing.action().announcementId().equals(announcementId)
                || !digest.equals(existing.requestHash())) throw requestConflict();
        return detailOf(announcementId);
    }

    // ---------- 持久化与解析辅助 ----------

    private Announcement announcement(ResultSet rs) throws SQLException {
        Timestamp published = rs.getTimestamp("published_at");
        return new Announcement(UUID.fromString(rs.getString("announcement_id")), rs.getString("title"), rs.getString("body"),
                rs.getString("category"), rs.getString("status"), rs.getBoolean("pinned"), rs.getLong("revision"),
                published == null ? null : published.toInstant(), UUID.fromString(rs.getString("created_by")),
                UUID.fromString(rs.getString("updated_by")), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private PublishedAnnouncement published(ResultSet rs) throws SQLException {
        return new PublishedAnnouncement(UUID.fromString(rs.getString("announcement_id")), rs.getString("title"),
                rs.getString("body"), rs.getString("category"), rs.getBoolean("pinned"),
                rs.getTimestamp("published_at").toInstant(), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private AnnouncementAction action(ResultSet rs) throws SQLException {
        return new AnnouncementAction(UUID.fromString(rs.getString("action_id")),
                UUID.fromString(rs.getString("announcement_id")), UUID.fromString(rs.getString("actor_id")),
                rs.getString("action"), rs.getString("from_status"), rs.getString("to_status"),
                rs.getString("trace_id"), UUID.fromString(rs.getString("request_id")),
                rs.getTimestamp("created_at").toInstant());
    }

    private StoredAction storedAction(ResultSet rs) throws SQLException {
        return new StoredAction(action(rs), rs.getString("request_hash"));
    }

    private List<AnnouncementAction> actions(UUID announcementId) {
        return List.copyOf(db.query("SELECT " + ACTION_COLUMNS + " FROM announcement_action WHERE announcement_id=? ORDER BY created_at ASC,action_id ASC",
                (rs, n) -> action(rs), announcementId.toString()));
    }

    private AnnouncementDetail detailOf(UUID announcementId) {
        return new AnnouncementDetail(requireAnnouncement(announcementId), actions(announcementId));
    }

    private Announcement requireAnnouncement(UUID announcementId) {
        List<Announcement> rows = db.query(SELECT_ANNOUNCEMENT + " WHERE announcement_id=?", (rs, n) -> announcement(rs), announcementId.toString());
        if (rows.isEmpty()) throw notFound();
        return rows.get(0);
    }

    private Announcement lockAnnouncement(UUID announcementId) {
        List<Announcement> rows = db.query(SELECT_ANNOUNCEMENT + " WHERE announcement_id=? FOR UPDATE", (rs, n) -> announcement(rs), announcementId.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private StoredAction findActionByRequest(UUID actor, UUID requestId) {
        List<StoredAction> rows = db.query(SELECT_STORED_ACTION + " WHERE actor_id=? AND request_id=?",
                (rs, n) -> storedAction(rs), actor.toString(), requestId.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void requireAdmin(UUID actor, boolean lock) {
        if (actor == null) throw authRequired();
        List<String> rows = db.query("SELECT role_code FROM user_account WHERE user_id=? AND status='ENABLED'" + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> rs.getString(1), actor.toString());
        if (rows.isEmpty() || !"ADMIN".equals(rows.get(0)))
            throw new BusinessException("ACCESS_DENIED", "需要管理员权限", HttpStatus.FORBIDDEN);
    }

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MILLIS); }

    private static Timestamp ts(Instant instant) { return Timestamp.from(instant); }

    private record StoredAction(AnnouncementAction action, String requestHash) { }

    private static BusinessException validation(String message) {
        return new BusinessException("VALIDATION_FAILED", message, HttpStatus.BAD_REQUEST);
    }

    private static BusinessException authRequired() {
        return new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
    }

    private static BusinessException notFound() {
        return new BusinessException("ANNOUNCEMENT_NOT_FOUND", "公告不存在", HttpStatus.NOT_FOUND);
    }

    private static BusinessException revisionConflict() {
        return new BusinessException("ANNOUNCEMENT_REVISION_CONFLICT", "公告已被更新，请刷新后重试", HttpStatus.CONFLICT);
    }

    private static BusinessException requestConflict() {
        return new BusinessException("ANNOUNCEMENT_REQUEST_CONFLICT", "请求编号已用于其他公告操作，请生成新编号后重试", HttpStatus.CONFLICT);
    }
}
