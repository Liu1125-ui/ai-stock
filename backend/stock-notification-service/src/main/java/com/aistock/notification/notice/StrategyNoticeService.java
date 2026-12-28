package com.aistock.notification.notice;

import com.aistock.common.BusinessException;
import com.aistock.notification.alert.AlertMailAccountClient;
import com.aistock.notification.alertmail.AlertMailTransport;
import com.aistock.notification.alertmail.SmtpAlertMailTransport;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 策略触发站内通知与邮件投递服务：幂等落库、校验邮箱验证状态、尊重免打扰时段、不重试模糊 SMTP 结果。 */
@Service
public class StrategyNoticeService {
    private static final Logger log = LoggerFactory.getLogger(StrategyNoticeService.class);
    private static final Set<String> DIRECTIONS = Set.of("BUY", "SELL", "CONFLICT", "REVIEW", "HOLD");

    public record CreateCommand(
            String noticeKey,
            UUID ownerId,
            UUID strategyId,
            int strategyVersion,
            UUID signalId,
            String instrumentId,
            LocalDate tradeDate,
            String direction,
            String status,
            String title,
            String body,
            boolean inAppWanted,
            boolean emailWanted,
            boolean quietHoursActive
    ) {}

    public record DeliveryResult(
            UUID noticeId,
            boolean created,
            String inAppStatus,
            String emailStatus,
            String emailNote
    ) {}

    public record NoticeView(
            UUID id,
            UUID strategyId,
            int strategyVersion,
            UUID signalId,
            String instrumentId,
            LocalDate tradeDate,
            String direction,
            String status,
            String title,
            String body,
            String emailStatus,
            String emailNote,
            Instant createdAt,
            Instant readAt
    ) {}

    public record Page(List<NoticeView> items, int page, int size, long total, long unreadCount) {}

    private final JdbcTemplate db;
    private final AlertMailAccountClient accounts;
    private final SmtpAlertMailTransport smtp;
    private final Clock clock;

    public StrategyNoticeService(
            JdbcTemplate db,
            AlertMailAccountClient accounts,
            SmtpAlertMailTransport smtp,
            Clock clock) {
        this.db = db;
        this.accounts = accounts;
        this.smtp = smtp;
        this.clock = clock;
    }

    public DeliveryResult deliver(CreateCommand cmd) {
        validate(cmd);
        String inAppStatus = "SKIPPED";
        UUID noticeId = null;
        boolean created = false;
        if (cmd.inAppWanted()) {
            var existing = db.query(
                    "SELECT notice_id FROM strategy_notice WHERE notice_key=?",
                    (rs, n) -> UUID.fromString(rs.getString(1)), cmd.noticeKey());
            if (!existing.isEmpty()) {
                noticeId = existing.get(0);
                inAppStatus = "SENT";
            } else {
                noticeId = UUID.randomUUID();
                try {
                    db.update("""
                            INSERT INTO strategy_notice(
                                notice_id, owner_id, notice_key, strategy_id, strategy_version, signal_id,
                                instrument_id, trade_date, direction, status, title, body, email_status, created_at
                            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                            """,
                            noticeId.toString(), cmd.ownerId().toString(), cmd.noticeKey(),
                            cmd.strategyId().toString(), cmd.strategyVersion(), cmd.signalId().toString(),
                            cmd.instrumentId(), Date.valueOf(cmd.tradeDate()), cmd.direction(), cmd.status(),
                            trim(cmd.title(), 120), trim(cmd.body(), 500), "SKIPPED", Timestamp.from(clock.instant()));
                    created = true;
                    inAppStatus = "SENT";
                } catch (DuplicateKeyException race) {
                    noticeId = db.queryForObject(
                            "SELECT notice_id FROM strategy_notice WHERE notice_key=?",
                            (rs, n) -> UUID.fromString(rs.getString(1)), cmd.noticeKey());
                    inAppStatus = "SENT";
                }
            }
        }

        String emailStatus = "SKIPPED";
        String emailNote = null;
        if (cmd.emailWanted()) {
            if (cmd.quietHoursActive()) {
                emailStatus = "DEFERRED_QUIET_HOURS";
                emailNote = "当前处于免打扰时段，未发送邮件";
            } else if (!smtp.ready()) {
                emailStatus = "FAILED";
                emailNote = "SMTP 邮件服务暂未配置";
            } else {
                try {
                    var ctx = accounts.context(cmd.ownerId());
                    if (!"ENABLED".equals(ctx.status()) || !ctx.emailVerified()) {
                        emailStatus = "UNVERIFIED";
                        emailNote = "邮箱未验证或账户已停用";
                    } else {
                        var target = accounts.target(cmd.ownerId(), ctx.revision());
                        if (!target.emailVerified() || target.email() == null) {
                            emailStatus = "UNVERIFIED";
                            emailNote = "邮箱未验证";
                        } else {
                            String subject = "股票时序分析系统：" + trim(cmd.title(), 80);
                            String mailBody = trim(cmd.body(), 500)
                                    + "\n\n标的：" + cmd.instrumentId()
                                    + "\n交易日：" + cmd.tradeDate()
                                    + "\n说明：以上为收盘后策略规则提示，不构成投资建议，请登录系统核对并自行决定。";
                            var result = smtp.send(new AlertMailTransport.Command(target.email(), subject, mailBody));
                            if (result == AlertMailTransport.Result.ACCEPTED) {
                                emailStatus = "SENT";
                                emailNote = "已提交 SMTP 发送（不代表收件箱最终送达）";
                            } else if (result == AlertMailTransport.Result.DEFINITE_NOT_ACCEPTED) {
                                emailStatus = "FAILED";
                                emailNote = "邮件被服务器拒绝";
                            } else {
                                // Persist SKIPPED in DB (within V14 CHECK constraint) and return UNKNOWN to caller so it is never blindly retried.
                                emailStatus = "UNKNOWN";
                                emailNote = "发送结果不确定，请勿盲目重复发送";
                            }
                        }
                    }
                } catch (RuntimeException err) {
                    log.warn("Strategy notice email skipped due to {}", err.getClass().getSimpleName());
                    emailStatus = "FAILED";
                    emailNote = "邮件投递暂不可用";
                }
            }
            if (noticeId != null) {
                String dbMailStatus = "UNKNOWN".equals(emailStatus) ? "SKIPPED" : emailStatus;
                db.update("UPDATE strategy_notice SET email_status=?, email_note=? WHERE notice_id=?",
                        dbMailStatus, emailNote, noticeId.toString());
            }
        }
        return new DeliveryResult(noticeId, created, inAppStatus, emailStatus, emailNote);
    }

    public Page list(UUID owner, int page, int size, boolean unreadOnly) {
        AccountNoticeService.validatePage(page, size);
        String where = " WHERE owner_id=?" + (unreadOnly ? " AND read_at IS NULL" : "");
        Long total = db.queryForObject("SELECT COUNT(*) FROM strategy_notice" + where, Long.class, owner.toString());
        Long unread = db.queryForObject("SELECT COUNT(*) FROM strategy_notice WHERE owner_id=? AND read_at IS NULL",
                Long.class, owner.toString());
        var rows = db.query("""
                SELECT notice_id, strategy_id, strategy_version, signal_id, instrument_id, trade_date,
                       direction, status, title, body, email_status, email_note, created_at, read_at
                FROM strategy_notice
                """ + where + " ORDER BY created_at DESC, notice_id DESC LIMIT ? OFFSET ?",
                (rs, n) -> map(rs), owner.toString(), size, (long) (page - 1) * size);
        return new Page(rows, page, size, total == null ? 0 : total, unread == null ? 0 : unread);
    }

    public NoticeView markRead(UUID owner, UUID noticeId) {
        int updated = db.update(
                "UPDATE strategy_notice SET read_at=COALESCE(read_at,?) WHERE owner_id=? AND notice_id=?",
                Timestamp.from(clock.instant()), owner.toString(), noticeId.toString());
        if (updated == 0) {
            throw new BusinessException("RESOURCE_NOT_FOUND", "策略通知不存在", HttpStatus.NOT_FOUND);
        }
        return db.queryForObject("""
                SELECT notice_id, strategy_id, strategy_version, signal_id, instrument_id, trade_date,
                       direction, status, title, body, email_status, email_note, created_at, read_at
                FROM strategy_notice WHERE owner_id=? AND notice_id=?
                """, (rs, n) -> map(rs), owner.toString(), noticeId.toString());
    }

    private static NoticeView map(ResultSet rs) throws SQLException {
        var read = rs.getTimestamp("read_at");
        return new NoticeView(
                UUID.fromString(rs.getString("notice_id")),
                UUID.fromString(rs.getString("strategy_id")),
                rs.getInt("strategy_version"),
                UUID.fromString(rs.getString("signal_id")),
                rs.getString("instrument_id"),
                rs.getObject("trade_date", LocalDate.class),
                rs.getString("direction"),
                rs.getString("status"),
                rs.getString("title"),
                rs.getString("body"),
                rs.getString("email_status"),
                rs.getString("email_note"),
                rs.getTimestamp("created_at").toInstant(),
                read == null ? null : read.toInstant()
        );
    }

    private static void validate(CreateCommand cmd) {
        if (cmd == null || cmd.noticeKey() == null || !cmd.noticeKey().matches("[A-Za-z0-9:_.-]{1,128}")
                || cmd.ownerId() == null || cmd.strategyId() == null || cmd.signalId() == null
                || cmd.strategyVersion() < 1 || cmd.instrumentId() == null
                || !cmd.instrumentId().matches("(SH|SZ)[0-9]{6}")
                || cmd.tradeDate() == null || cmd.direction() == null || !DIRECTIONS.contains(cmd.direction())
                || cmd.title() == null || cmd.title().isBlank() || cmd.body() == null || cmd.body().isBlank()) {
            throw AccountNoticeService.invalid();
        }
    }

    private static String trim(String v, int max) {
        String s = v == null ? "" : v.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
