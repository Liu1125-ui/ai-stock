package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import feign.FeignException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 自选股票的个人笔记：按追加顺序保存，仅本人可读；可选关联本人预测，只读核验不写预测库。 */
@Service
public class WatchlistNotes {
    public static final int MAX_BODY_POINTS = 500;
    private static final String UUID_PATTERN = "[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}";
    private static final String INSTRUMENT = "(SH|SZ)[0-9]{6}";

    public record NoteInput(String noteId, String instrumentId, String body, String predictionId) {}
    public record Note(String noteId, String instrumentId, String body, String predictionId, Instant createdAt) {}

    private final JdbcTemplate db;
    private final PredictionReferenceClient predictions;
    private final String token;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public WatchlistNotes(JdbcTemplate db, PredictionReferenceClient predictions,
                          @Value("${aistock.internal.token:}") String token, Clock clock,
                          PlatformTransactionManager manager) {
        this.db = db;
        this.predictions = predictions;
        this.token = token;
        this.clock = clock;
        this.tx = new TransactionTemplate(manager);
    }

    public List<Note> list(Authentication auth, String instrumentId) {
        String user = owner(auth);
        if (instrumentId == null || !instrumentId.matches(INSTRUMENT)) throw invalid();
        return db.query("SELECT note_id,instrument_id,body,prediction_id,created_at FROM watchlist_note "
                        + "WHERE user_id=? AND instrument_id=? ORDER BY id",
                (rs, n) -> new Note(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant()), user, instrumentId);
    }

    public Note add(Authentication auth, NoteInput input) {
        String user = owner(auth);
        if (input == null) throw invalid();
        String noteId = uuid(input.noteId());
        if (input.instrumentId() == null || !input.instrumentId().matches(INSTRUMENT)) throw invalid();
        String instrumentId = input.instrumentId();
        String body = cleanBody(input.body());
        String predictionId = input.predictionId();
        if (predictionId != null) predictionId = uuid(predictionId);
        var cleaned = new NoteInput(noteId, instrumentId, body, predictionId);
        var existing = find(user, noteId);
        if (existing != null) {
            if (same(existing, cleaned)) return existing;
            throw requestConflict();
        }
        String verifiedPrediction = predictionId == null ? null : verifyPrediction(user, instrumentId, predictionId);
        final String verified = verifiedPrediction;
        try {
            return tx.execute(status -> {
                lockUser(user);
                var raced = find(user, noteId);
                if (raced != null) {
                    if (same(raced, cleaned)) return raced;
                    throw requestConflict();
                }
                var now = clock.instant();
                db.update("INSERT INTO watchlist_note(user_id,note_id,instrument_id,body,prediction_id,created_at) "
                                + "VALUES(?,?,?,?,?,?)",
                        user, noteId, instrumentId, body, verified, Timestamp.from(now));
                return new Note(noteId, instrumentId, body, verified, now);
            });
        } catch (DuplicateKeyException duplicate) {
            var raced = find(user, noteId);
            if (raced != null && same(raced, cleaned)) return raced;
            throw requestConflict();
        }
    }

    private Note find(String user, String noteId) {
        return db.query("SELECT note_id,instrument_id,body,prediction_id,created_at FROM watchlist_note "
                        + "WHERE user_id=? AND note_id=?",
                (rs, n) -> new Note(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant()), user, noteId).stream().findFirst().orElse(null);
    }

    private static boolean same(Note existing, NoteInput input) {
        return existing.instrumentId().equals(input.instrumentId()) && existing.body().equals(input.body())
                && Objects.equals(existing.predictionId(), input.predictionId());
    }

    private String verifyPrediction(String user, String instrumentId, String predictionId) {
        if (token == null || token.isBlank()) throw predictionUnavailable();
        try {
            var reply = predictions.reference(predictionId, user, token);
            if (reply == null) throw predictionUnavailable();
            if ("RESOURCE_NOT_FOUND".equals(reply.code())) throw predictionInvalid();
            if (!"OK".equals(reply.code()) || reply.data() == null) throw predictionUnavailable();
            var reference = reply.data();
            if (reference.predictionId() == null || !reference.predictionId().equalsIgnoreCase(predictionId)
                    || reference.instrumentId() == null || !reference.instrumentId().equals(instrumentId))
                throw predictionInvalid();
            return predictionId;
        } catch (BusinessException error) {
            throw error;
        } catch (FeignException error) {
            if (error.status() == 404) throw predictionInvalid();
            throw predictionUnavailable();
        } catch (RuntimeException error) {
            throw predictionUnavailable();
        }
    }

    private static String cleanBody(String value) {
        if (value == null) throw invalidBody();
        String body = value.strip();
        int points = body.codePointCount(0, body.length());
        if (points < 1 || points > MAX_BODY_POINTS
                || body.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) throw invalidBody();
        return body;
    }

    private static String uuid(String value) {
        if (value == null || !value.matches(UUID_PATTERN)) throw invalid();
        return UUID.fromString(value).toString();
    }

    private void lockUser(String user) {
        db.queryForObject("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE", String.class, user);
    }

    private String owner(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        return identity.userId().toString();
    }

    private static BusinessException invalid() {
        return new BusinessException("VALIDATION_FAILED", "笔记请求格式不正确", HttpStatus.BAD_REQUEST);
    }
    private static BusinessException invalidBody() {
        return new BusinessException("VALIDATION_FAILED", "笔记正文需为 1–500 字且不能包含控制字符（换行除外）", HttpStatus.BAD_REQUEST);
    }
    private static BusinessException requestConflict() {
        return new BusinessException("REQUEST_CONFLICT", "笔记编号已用于不同内容，请重新提交", HttpStatus.CONFLICT);
    }
    private static BusinessException predictionInvalid() {
        return new BusinessException("NOTE_PREDICTION_INVALID", "预测记录不存在、不属于当前账号或与该股票不一致", HttpStatus.UNPROCESSABLE_ENTITY);
    }
    private static BusinessException predictionUnavailable() {
        return new BusinessException("PREDICTION_SERVICE_UNAVAILABLE", "预测校验暂不可用，笔记未保存，请稍后重试", HttpStatus.SERVICE_UNAVAILABLE);
    }
}
