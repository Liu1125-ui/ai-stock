package com.aistock.user.feedback;

import static com.aistock.user.feedback.FeedbackPolicy.*;
import static com.aistock.user.feedback.FeedbackRecords.*;

import com.aistock.common.BusinessException;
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
 * G 批 36 用户反馈：提交、回复、关闭、重新反馈与管理端受理/回复/关闭。
 *
 * 隔离与追踪：普通用户查询与操作始终带 owner_id 条件，非本人与不存在统一 404 FEEDBACK_NOT_FOUND；
 * 管理员接口先校验数据库内 ADMIN + ENABLED 角色；所有状态变更写入 feedback_action（PII 仅限操作者 UUID）。
 * 幂等：feedback_action(actor_id, request_id) 唯一；重复 requestId 返回当前工单，不重复追加消息/动作。
 * 并发：先锁账号（创建）或工单行，再做幂等与 revision 判断，避免并发下重复动作或丢更新。
 */
@Service
public class FeedbackService {
    static final int USER_LIST_LIMIT = 50;
    static final int ADMIN_LIST_LIMIT = 100;

    private static final String TICKET_COLUMNS = "ticket_id,owner_id,subject,category,status,revision,created_at,updated_at,closed_at";
    private static final String SELECT_TICKET = "SELECT " + TICKET_COLUMNS + " FROM feedback_ticket";
    private static final String MESSAGE_COLUMNS = "message_id,ticket_id,author_id,author_role,body,created_at";
    private static final String ACTION_COLUMNS = "action_id,ticket_id,actor_id,actor_role,action,from_status,to_status,trace_id,request_id,created_at";
    private static final String INSERT_MESSAGE = "INSERT INTO feedback_message(message_id,ticket_id,author_id,author_role,body,created_at) VALUES (?,?,?,?,?,?)";
    private static final String INSERT_ACTION = "INSERT INTO feedback_action(action_id,ticket_id,actor_id,actor_role,action,from_status,to_status,trace_id,request_id,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)";

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public FeedbackService(JdbcTemplate db, PlatformTransactionManager manager, Clock clock) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        // 先锁账号/工单，再读取幂等动作与当前版本；READ COMMITTED 保证锁后读取到的是最新已提交状态，
        // 避免 REPEATABLE READ 旧快照把并发重复 requestId 误判为版本冲突。
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    // ---------- 查询 ----------

    /** 本人最近 50 条工单摘要（按最近更新时间倒序）。 */
    public FeedbackList listMine(UUID owner) {
        if (owner == null) throw authRequired();
        List<FeedbackTicket> items = db.query(SELECT_TICKET + " WHERE owner_id=? ORDER BY updated_at DESC,ticket_id ASC LIMIT ?",
                (rs, n) -> ticket(rs), owner.toString(), USER_LIST_LIMIT);
        return new FeedbackList(List.copyOf(items));
    }

    /** 管理员最近 100 条工单，可按状态过滤；先校验管理员身份再校验筛选值。 */
    public FeedbackList listAll(UUID admin, String status) {
        requireAdmin(admin, false);
        String filter = filterStatus(status);
        List<FeedbackTicket> items = filter == null
                ? db.query(SELECT_TICKET + " ORDER BY updated_at DESC,ticket_id ASC LIMIT ?", (rs, n) -> ticket(rs), ADMIN_LIST_LIMIT)
                : db.query(SELECT_TICKET + " WHERE status=? ORDER BY updated_at DESC,ticket_id ASC LIMIT ?",
                        (rs, n) -> ticket(rs), filter, ADMIN_LIST_LIMIT);
        return new FeedbackList(List.copyOf(items));
    }

    /** 本人查看自己的工单；非本人与不存在同一 404，不泄露是否存在。 */
    public FeedbackDetail getMine(UUID owner, UUID ticketId) {
        if (owner == null) throw authRequired();
        return detailForOwner(owner, ticketId);
    }

    /** 管理员查看任意工单及完整操作历史。 */
    public AdminFeedbackDetail getAdmin(UUID admin, UUID ticketId) {
        requireAdmin(admin, false);
        if (ticketId == null) throw notFound();
        FeedbackTicket ticket = findTicket(ticketId);
        if (ticket == null) throw notFound();
        return new AdminFeedbackDetail(ticket, messages(ticketId), actions(ticketId));
    }

    // ---------- 创建 ----------

    /** 用户提交反馈：创建 OPEN 工单、首条消息与 CREATE 动作；同一 requestId 幂等。 */
    public FeedbackDetail create(UUID owner, CreateInput input, String traceHeader) {
        if (owner == null) throw authRequired();
        if (input == null || input.requestId() == null) throw validation("反馈请求格式不正确");
        String subject = subject(input.subject());
        String category = category(input.category());
        String body = body(input.body());
        UUID requestId = input.requestId();
        String trace = trace(traceHeader, requestId);
        try {
            return tx.execute(status -> {
                lockAccount(owner);
                FeedbackAction existing = findActionByRequest(owner, requestId);
                if (existing != null) {
                    if (!ACTION_CREATE.equals(existing.action())) throw requestConflict();
                    return detailForOwner(owner, existing.ticketId());
                }
                Instant now = now();
                UUID ticketId = UUID.randomUUID();
                db.update("INSERT INTO feedback_ticket(ticket_id,owner_id,subject,category,status,revision,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                        ticketId.toString(), owner.toString(), subject, category, OPEN, 1L, ts(now), ts(now));
                db.update(INSERT_MESSAGE, UUID.randomUUID().toString(), ticketId.toString(), owner.toString(), ROLE_USER, body, ts(now));
                db.update(INSERT_ACTION, UUID.randomUUID().toString(), ticketId.toString(), owner.toString(), ROLE_USER,
                        ACTION_CREATE, null, OPEN, trace, requestId.toString(), ts(now));
                return new FeedbackDetail(findTicket(ticketId), messages(ticketId));
            });
        } catch (DuplicateKeyException duplicate) {
            // 账号行锁已串行化同一用户的创建；若仍因并发重试撞唯一键，回滚后按幂等返回已创建工单。
            FeedbackAction raced = findActionByRequest(owner, requestId);
            if (raced == null || !ACTION_CREATE.equals(raced.action())) throw requestConflict();
            return detailForOwner(owner, raced.ticketId());
        }
    }

    // ---------- 动作 ----------

    /** 用户动作：REPLY/CLOSE/REOPEN；只能操作自己的工单。 */
    public FeedbackDetail userAction(UUID owner, UUID ticketId, ActionInput input, String traceHeader) {
        if (owner == null) throw authRequired();
        Applied applied = apply(owner, ROLE_USER, ticketId, input, traceHeader);
        return new FeedbackDetail(applied.ticket(), applied.messages());
    }

    /** 管理员动作：ACCEPT/REPLY/CLOSE；写可追踪动作历史。 */
    public AdminFeedbackDetail adminAction(UUID admin, UUID ticketId, ActionInput input, String traceHeader) {
        if (admin == null) throw authRequired();
        Applied applied = apply(admin, ROLE_ADMIN, ticketId, input, traceHeader);
        return new AdminFeedbackDetail(applied.ticket(), applied.messages(), applied.actions());
    }

    private record Applied(FeedbackTicket ticket, List<FeedbackMessage> messages, List<FeedbackAction> actions) { }

    private Applied apply(UUID actor, String actorRole, UUID ticketId, ActionInput input, String traceHeader) {
        if (input == null || input.requestId() == null || input.action() == null || ticketId == null) throw validation("反馈请求格式不正确");
        if (input.expectedRevision() < 0) throw validation("反馈版本号不正确");
        boolean admin = ROLE_ADMIN.equals(actorRole);
        requireAction(actorRole, input.action());
        String replyBody = actionBody(input.action(), input.body());
        UUID requestId = input.requestId();
        String trace = trace(traceHeader, requestId);
        try {
            Applied applied = tx.execute(status -> {
                // 先取锁读，保证后续普通读取的快照建立在取得锁之后（见 README/设计说明）。
                if (admin) requireAdmin(actor, true);
                FeedbackTicket current = lockTicket(ticketId);
                if (current == null || (!admin && !current.ownerId().equals(actor))) throw notFound();
                FeedbackAction existing = findActionByRequest(actor, requestId);
                if (existing != null) {
                    if (!existing.ticketId().equals(ticketId) || !existing.action().equals(input.action())) throw requestConflict();
                    return loadApplied(ticketId, admin);
                }
                if (current.revision() != input.expectedRevision()) throw revisionConflict();
                String target = targetStatus(actorRole, input.action(), current.status());
                Instant now = now();
                int updated;
                if (CLOSED.equals(target)) {
                    updated = db.update("UPDATE feedback_ticket SET status=?,revision=revision+1,updated_at=?,closed_at=? WHERE ticket_id=? AND revision=?",
                            target, ts(now), ts(now), ticketId.toString(), current.revision());
                } else {
                    updated = db.update("UPDATE feedback_ticket SET status=?,revision=revision+1,updated_at=?,closed_at=NULL WHERE ticket_id=? AND revision=?",
                            target, ts(now), ticketId.toString(), current.revision());
                }
                if (updated != 1) throw revisionConflict();
                if (ACTION_REPLY.equals(input.action())) {
                    db.update(INSERT_MESSAGE, UUID.randomUUID().toString(), ticketId.toString(), actor.toString(), actorRole, replyBody, ts(now));
                }
                db.update(INSERT_ACTION, UUID.randomUUID().toString(), ticketId.toString(), actor.toString(), actorRole,
                        input.action(), current.status(), target, trace, requestId.toString(), ts(now));
                return loadApplied(ticketId, admin);
            });
            if (applied == null) throw new IllegalStateException("Feedback transaction returned no state");
            return applied;
        } catch (DuplicateKeyException duplicate) {
            // 同一操作者用同一 requestId 并发操作不同工单时唯一键只允许一个动作；本事务已回滚，按幂等/冲突复核。
            FeedbackAction raced = findActionByRequest(actor, requestId);
            if (raced == null || !raced.ticketId().equals(ticketId) || !raced.action().equals(input.action())) throw requestConflict();
            return loadApplied(ticketId, admin);
        }
    }

    // ---------- 持久化与解析辅助 ----------

    private FeedbackTicket ticket(ResultSet rs) throws SQLException {
        Timestamp closed = rs.getTimestamp("closed_at");
        return new FeedbackTicket(UUID.fromString(rs.getString("ticket_id")), UUID.fromString(rs.getString("owner_id")),
                rs.getString("subject"), rs.getString("category"), rs.getString("status"), rs.getLong("revision"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                closed == null ? null : closed.toInstant());
    }

    private FeedbackMessage message(ResultSet rs) throws SQLException {
        return new FeedbackMessage(UUID.fromString(rs.getString("message_id")), UUID.fromString(rs.getString("ticket_id")),
                UUID.fromString(rs.getString("author_id")), rs.getString("author_role"), rs.getString("body"),
                rs.getTimestamp("created_at").toInstant());
    }

    private FeedbackAction action(ResultSet rs) throws SQLException {
        return new FeedbackAction(UUID.fromString(rs.getString("action_id")), UUID.fromString(rs.getString("ticket_id")),
                UUID.fromString(rs.getString("actor_id")), rs.getString("actor_role"), rs.getString("action"),
                rs.getString("from_status"), rs.getString("to_status"), rs.getString("trace_id"),
                UUID.fromString(rs.getString("request_id")), rs.getTimestamp("created_at").toInstant());
    }

    private List<FeedbackMessage> messages(UUID ticketId) {
        return List.copyOf(db.query("SELECT " + MESSAGE_COLUMNS + " FROM feedback_message WHERE ticket_id=? ORDER BY created_at ASC,message_id ASC",
                (rs, n) -> message(rs), ticketId.toString()));
    }

    private List<FeedbackAction> actions(UUID ticketId) {
        return List.copyOf(db.query("SELECT " + ACTION_COLUMNS + " FROM feedback_action WHERE ticket_id=? ORDER BY created_at ASC,action_id ASC",
                (rs, n) -> action(rs), ticketId.toString()));
    }

    private FeedbackTicket findTicket(UUID ticketId) {
        List<FeedbackTicket> rows = db.query(SELECT_TICKET + " WHERE ticket_id=?", (rs, n) -> ticket(rs), ticketId.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private FeedbackTicket findOwned(UUID owner, UUID ticketId) {
        if (ticketId == null) return null;
        List<FeedbackTicket> rows = db.query(SELECT_TICKET + " WHERE ticket_id=? AND owner_id=?", (rs, n) -> ticket(rs),
                ticketId.toString(), owner.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private FeedbackTicket lockTicket(UUID ticketId) {
        List<FeedbackTicket> rows = db.query(SELECT_TICKET + " WHERE ticket_id=? FOR UPDATE", (rs, n) -> ticket(rs), ticketId.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private FeedbackDetail detailForOwner(UUID owner, UUID ticketId) {
        FeedbackTicket ticket = findOwned(owner, ticketId);
        if (ticket == null) throw notFound();
        return new FeedbackDetail(ticket, messages(ticketId));
    }

    private Applied loadApplied(UUID ticketId, boolean admin) {
        FeedbackTicket ticket = findTicket(ticketId);
        if (ticket == null) throw notFound();
        return new Applied(ticket, messages(ticketId), admin ? actions(ticketId) : List.of());
    }

    private FeedbackAction findActionByRequest(UUID actor, UUID requestId) {
        List<FeedbackAction> rows = db.query("SELECT " + ACTION_COLUMNS + " FROM feedback_action WHERE actor_id=? AND request_id=?",
                (rs, n) -> action(rs), actor.toString(), requestId.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void lockAccount(UUID owner) {
        List<String> rows = db.query("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE", (rs, n) -> rs.getString(1), owner.toString());
        if (rows.isEmpty()) throw authRequired();
    }

    private void requireAdmin(UUID actor, boolean lock) {
        if (actor == null) throw authRequired();
        List<String> rows = db.query("SELECT role_code FROM user_account WHERE user_id=? AND status='ENABLED'" + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> rs.getString(1), actor.toString());
        if (rows.isEmpty() || !ROLE_ADMIN.equals(rows.get(0)))
            throw new BusinessException("ACCESS_DENIED", "需要管理员权限", HttpStatus.FORBIDDEN);
    }

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MILLIS); }

    private static Timestamp ts(Instant instant) { return Timestamp.from(instant); }

    private static BusinessException validation(String message) {
        return new BusinessException("VALIDATION_FAILED", message, HttpStatus.BAD_REQUEST);
    }

    private static BusinessException authRequired() {
        return new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
    }

    private static BusinessException notFound() {
        return new BusinessException("FEEDBACK_NOT_FOUND", "反馈工单不存在或不属于当前账号", HttpStatus.NOT_FOUND);
    }

    private static BusinessException revisionConflict() {
        return new BusinessException("FEEDBACK_REVISION_CONFLICT", "工单已被更新，请刷新后重试", HttpStatus.CONFLICT);
    }

    private static BusinessException requestConflict() {
        return new BusinessException("FEEDBACK_REQUEST_CONFLICT", "请求编号已用于其他反馈操作，请生成新编号后重试", HttpStatus.CONFLICT);
    }
}
