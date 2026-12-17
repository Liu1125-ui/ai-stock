package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 账号级选股方案、执行历史与两次执行对比；只读写本人数据。 */
@Service
public class ScreeningService {
    public static final List<String> RULE_ORDER = List.of("ma", "macd", "high", "volume", "rise", "rsi");
    public static final int MAX_PLANS = 30;
    public static final int MAX_RUNS = 100;
    public static final int MAX_HITS = 2000;
    private static final String UUID_PATTERN = "[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};
    private static final TypeReference<List<Hit>> HITS = new TypeReference<>() {};

    public record PlanInput(String planId, String name, List<String> rules, Boolean modelOnly) {}
    public record CopyInput(String planId, String name) {}
    public record Plan(String planId, String name, List<String> rules, boolean modelOnly, Instant createdAt, Instant updatedAt) {}
    public record Hit(String id, String name, List<String> rules) {}
    public record RunInput(String runId, String planId, String planName, List<String> rules, Boolean modelOnly,
                           String tradeDate, Integer scanned, Integer participated, Integer missing, Integer failed, List<Hit> hits) {}
    public record RunSummary(String runId, String planId, String planName, List<String> rules, boolean modelOnly,
                             LocalDate tradeDate, int scanned, int participated, int missing, int failed,
                             int hitCount, Instant createdAt) {}
    public record RunDetail(RunSummary run, List<Hit> hits) {}
    public record HitDiff(List<String> added, List<String> removed, List<String> kept,
                          int addedCount, int removedCount, int keptCount) {}
    public record MissingDiff(int fromMissing, int toMissing, int delta, int fromParticipated, int toParticipated) {}
    public record RunComparison(RunSummary from, RunSummary to, boolean conditionChanged, boolean dateChanged,
                                HitDiff hitDiff, MissingDiff missingDiff) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public ScreeningService(JdbcTemplate db, ObjectMapper json, PlatformTransactionManager manager, Clock clock) {
        this.db = db;
        this.json = json;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
    }

    public List<Plan> plans(Authentication auth) {
        String user = owner(auth);
        return db.query("""
                SELECT plan_id,name,rules_json,model_only,created_at,updated_at FROM screening_plan
                WHERE user_id=? ORDER BY updated_at DESC, plan_id
                """, (rs, n) -> planRow(rs), user);
    }

    public Plan savePlan(Authentication auth, PlanInput input) {
        String user = owner(auth);
        if (input == null) throw invalid();
        String name = validName(input.name(), 30);
        List<String> rules = canonicalRules(input.rules());
        boolean modelOnly = Boolean.TRUE.equals(input.modelOnly());
        String planId = input.planId() == null || input.planId().isBlank() ? null : uuid(input.planId());
        try {
            return tx.execute(status -> {
                lockUser(user);
                var now = Timestamp.from(clock.instant());
                if (planId == null) {
                    int count = db.queryForObject("SELECT COUNT(*) FROM screening_plan WHERE user_id=?", Integer.class, user);
                    if (count >= MAX_PLANS) throw planLimit();
                    String id = UUID.randomUUID().toString();
                    db.update("INSERT INTO screening_plan(user_id,plan_id,name,rules_json,model_only,created_at,updated_at) VALUES(?,?,?,?,?,?,?)",
                            user, id, name, rulesJson(rules), modelOnly, now, now);
                    return requirePlan(user, id);
                }
                int updated = db.update("UPDATE screening_plan SET name=?,rules_json=?,model_only=?,updated_at=? WHERE user_id=? AND plan_id=?",
                        name, rulesJson(rules), modelOnly, now, user, planId);
                if (updated == 0) throw notFound("选股方案不存在");
                return requirePlan(user, planId);
            });
        } catch (DuplicateKeyException duplicate) {
            throw nameTaken();
        }
    }

    public Plan copyPlan(Authentication auth, CopyInput input) {
        String user = owner(auth);
        if (input == null) throw invalid();
        String sourceId = uuid(input.planId());
        String name = validName(input.name(), 30);
        try {
            return tx.execute(status -> {
                lockUser(user);
                var source = requirePlan(user, sourceId);
                int count = db.queryForObject("SELECT COUNT(*) FROM screening_plan WHERE user_id=?", Integer.class, user);
                if (count >= MAX_PLANS) throw planLimit();
                String id = UUID.randomUUID().toString();
                var now = Timestamp.from(clock.instant());
                db.update("INSERT INTO screening_plan(user_id,plan_id,name,rules_json,model_only,created_at,updated_at) VALUES(?,?,?,?,?,?,?)",
                        user, id, name, rulesJson(source.rules()), source.modelOnly(), now, now);
                return requirePlan(user, id);
            });
        } catch (DuplicateKeyException duplicate) {
            throw nameTaken();
        }
    }

    public void deletePlan(Authentication auth, String planIdInput) {
        String user = owner(auth);
        String planId = uuid(planIdInput);
        tx.executeWithoutResult(status -> {
            lockUser(user);
            int deleted = db.update("DELETE FROM screening_plan WHERE user_id=? AND plan_id=?", user, planId);
            if (deleted == 0) throw notFound("选股方案不存在");
            db.update("UPDATE screening_run SET plan_id=NULL WHERE user_id=? AND plan_id=?", user, planId);
        });
    }

    public RunDetail saveRun(Authentication auth, RunInput input) {
        String user = owner(auth);
        if (input == null) throw invalid();
        String runId = uuid(input.runId());
        List<String> rules = canonicalRules(input.rules());
        boolean modelOnly = Boolean.TRUE.equals(input.modelOnly());
        if (input.tradeDate() == null) throw invalid();
        LocalDate tradeDate;
        try {
            tradeDate = LocalDate.parse(input.tradeDate());
        } catch (RuntimeException badDate) {
            throw invalid();
        }
        if (tradeDate.isBefore(LocalDate.of(2000, 1, 1)) || tradeDate.isAfter(LocalDate.now(clock.withZone(SHANGHAI)))) throw invalid();
        int scanned = count(input.scanned());
        int participated = count(input.participated());
        int missing = count(input.missing());
        int failed = input.failed() == null ? 0 : count(input.failed());
        if (participated > scanned || missing > scanned || failed > scanned || participated + missing != scanned) throw invalid();
        if (input.hits() == null) throw invalid();
        List<Hit> hits = canonicalHits(input.hits(), participated);
        String planId = input.planId() == null || input.planId().isBlank() ? null : uuid(input.planId());
        String requestedPlanName = input.planName() == null ? "" : validNameAllowBlank(input.planName(), 64);
        return tx.execute(status -> {
            lockUser(user);
            String planName = requestedPlanName;
            if (planId != null) {
                var plan = requirePlan(user, planId);
                planName = plan.name();
            }
            var incoming = new RunInput(runId, planId, planName, rules, modelOnly, tradeDate.toString(), scanned,
                    participated, missing, failed, hits);
            var existing = findRun(user, runId);
            if (existing != null) {
                if (sameRun(user, existing, incoming)) return new RunDetail(existing, hits);
                throw new BusinessException("REQUEST_CONFLICT", "执行编号已用于不同记录，请重新核对", HttpStatus.CONFLICT);
            }
            var now = Timestamp.from(clock.instant());
            try {
                db.update("""
                        INSERT INTO screening_run(user_id,run_id,plan_id,plan_name,rules_json,model_only,trade_date,scanned,participated,missing,failed,hit_count,hits_json,created_at)
                        VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, user, runId, planId, planName, rulesJson(rules), modelOnly, java.sql.Date.valueOf(tradeDate),
                        scanned, participated, missing, failed, hits.size(), hitsJson(hits), now);
            } catch (DuplicateKeyException duplicate) {
                var raced = findRun(user, runId);
                if (raced != null && sameRun(user, raced, incoming)) return new RunDetail(raced, hits);
                throw new BusinessException("REQUEST_CONFLICT", "执行编号已用于不同记录，请重新核对", HttpStatus.CONFLICT);
            }
            var extra = db.queryForList("""
                    SELECT run_id FROM screening_run WHERE user_id=? ORDER BY created_at DESC, run_id DESC LIMIT 1000 OFFSET ?
                    """, String.class, user, MAX_RUNS);
            for (String old : extra) db.update("DELETE FROM screening_run WHERE user_id=? AND run_id=?", user, old);
            return new RunDetail(requireRunSummary(user, runId), hits);
        });
    }

    public List<RunSummary> runs(Authentication auth, String planIdInput, Integer limitInput) {
        String user = owner(auth);
        int limit = limitInput == null ? 20 : limitInput;
        if (limit < 1 || limit > 50) throw invalid();
        String planId = planIdInput == null || planIdInput.isBlank() ? null : uuid(planIdInput);
        String sql = "SELECT run_id,plan_id,plan_name,rules_json,model_only,trade_date,scanned,participated,missing,failed,hit_count,created_at FROM screening_run WHERE user_id=?"
                + (planId == null ? "" : " AND plan_id=?")
                + " ORDER BY created_at DESC, run_id DESC LIMIT ?";
        List<RunSummary> rows = planId == null
                ? db.query(sql, (rs, n) -> summaryRow(rs), user, limit)
                : db.query(sql, (rs, n) -> summaryRow(rs), user, planId, limit);
        return rows;
    }

    public RunDetail runDetail(Authentication auth, String runIdInput) {
        String user = owner(auth);
        String runId = uuid(runIdInput);
        var summary = requireRunSummary(user, runId);
        String hits = db.queryForObject("SELECT hits_json FROM screening_run WHERE user_id=? AND run_id=?", String.class, user, runId);
        return new RunDetail(summary, parseHits(hits));
    }

    public RunComparison compare(Authentication auth, String fromInput, String toInput) {
        String user = owner(auth);
        String fromId = uuid(fromInput);
        String toId = uuid(toInput);
        var from = requireRunSummary(user, fromId);
        var to = requireRunSummary(user, toId);
        var fromHits = new LinkedHashSet<>(parseHits(db.queryForObject("SELECT hits_json FROM screening_run WHERE user_id=? AND run_id=?", String.class, user, fromId))
                .stream().map(Hit::id).toList());
        var toHits = new LinkedHashSet<>(parseHits(db.queryForObject("SELECT hits_json FROM screening_run WHERE user_id=? AND run_id=?", String.class, user, toId))
                .stream().map(Hit::id).toList());
        var added = new ArrayList<String>();
        var kept = new ArrayList<String>();
        for (String id : toHits) {
            if (fromHits.contains(id)) kept.add(id); else added.add(id);
        }
        var removed = new ArrayList<String>();
        for (String id : fromHits) if (!toHits.contains(id)) removed.add(id);
        added.sort(Comparator.naturalOrder());
        removed.sort(Comparator.naturalOrder());
        kept.sort(Comparator.naturalOrder());
        boolean conditionChanged = !from.rules().equals(to.rules()) || from.modelOnly() != to.modelOnly();
        boolean dateChanged = !from.tradeDate().equals(to.tradeDate());
        var hitDiff = new HitDiff(added, removed, kept, added.size(), removed.size(), kept.size());
        var missingDiff = new MissingDiff(from.missing(), to.missing(), to.missing() - from.missing(),
                from.participated(), to.participated());
        return new RunComparison(from, to, conditionChanged, dateChanged, hitDiff, missingDiff);
    }

    private boolean sameRun(String user, RunSummary existing, RunInput incoming) {
        if (!existing.rules().equals(incoming.rules()) || existing.modelOnly() != Boolean.TRUE.equals(incoming.modelOnly())) return false;
        if (!java.util.Objects.equals(existing.planId(), incoming.planId()) || !existing.planName().equals(incoming.planName())) return false;
        if (!existing.tradeDate().toString().equals(incoming.tradeDate())) return false;
        if (existing.scanned() != incoming.scanned() || existing.participated() != incoming.participated()
                || existing.missing() != incoming.missing() || existing.failed() != (incoming.failed() == null ? 0 : incoming.failed())) return false;
        if (existing.hitCount() != incoming.hits().size()) return false;
        String stored = db.queryForObject("SELECT hits_json FROM screening_run WHERE user_id=? AND run_id=?",
                String.class, user, existing.runId());
        return stored != null && parseHits(stored).equals(incoming.hits());
    }

    private RunSummary findRun(String user, String runId) {
        return db.query("SELECT run_id,plan_id,plan_name,rules_json,model_only,trade_date,scanned,participated,missing,failed,hit_count,created_at FROM screening_run WHERE user_id=? AND run_id=?",
                (rs, n) -> summaryRow(rs), user, runId).stream().findFirst().orElse(null);
    }

    private RunSummary requireRunSummary(String user, String runId) {
        var row = findRun(user, runId);
        if (row == null) throw notFound("执行历史不存在");
        return row;
    }

    private Plan requirePlan(String user, String planId) {
        return db.query("SELECT plan_id,name,rules_json,model_only,created_at,updated_at FROM screening_plan WHERE user_id=? AND plan_id=?",
                (rs, n) -> planRow(rs), user, planId).stream().findFirst().orElseThrow(() -> notFound("选股方案不存在"));
    }

    private Plan planRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Plan(rs.getString("plan_id"), rs.getString("name"), parseRules(rs.getString("rules_json")),
                rs.getBoolean("model_only"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private RunSummary summaryRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RunSummary(rs.getString("run_id"), rs.getString("plan_id"), rs.getString("plan_name"),
                parseRules(rs.getString("rules_json")), rs.getBoolean("model_only"),
                rs.getDate("trade_date").toLocalDate(), rs.getInt("scanned"), rs.getInt("participated"),
                rs.getInt("missing"), rs.getInt("failed"), rs.getInt("hit_count"), rs.getTimestamp("created_at").toInstant());
    }

    private String rulesJson(List<String> rules) {
        try { return json.writeValueAsString(rules); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private String hitsJson(List<Hit> hits) {
        try { return json.writeValueAsString(hits); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private List<String> parseRules(String value) {
        try { return json.readValue(value, STRINGS); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private List<Hit> parseHits(String value) {
        try { return json.readValue(value, HITS); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private List<Hit> canonicalHits(List<Hit> input, int participated) {
        if (input.size() > MAX_HITS || input.size() > participated) throw invalid();
        var byId = new LinkedHashMap<String, Hit>();
        for (Hit hit : input) {
            if (hit == null || hit.id() == null || !hit.id().matches("(SH|SZ)[0-9]{6}")) throw invalid();
            if (byId.containsKey(hit.id())) throw invalid();
            String name = hit.name() == null ? "" : hit.name().strip();
            if (name.codePointCount(0, name.length()) > 64 || name.chars().anyMatch(Character::isISOControl)) throw invalid();
            if (name.isEmpty()) name = hit.id();
            byId.put(hit.id(), new Hit(hit.id(), name, canonicalRules(hit.rules())));
        }
        return byId.values().stream().sorted(Comparator.comparing(Hit::id)).toList();
    }

    private List<String> canonicalRules(List<String> input) {
        if (input == null || input.isEmpty()) throw invalid();
        var set = new LinkedHashSet<String>();
        for (String rule : input) {
            if (rule == null || !RULE_ORDER.contains(rule)) throw invalid();
            set.add(rule);
        }
        return RULE_ORDER.stream().filter(set::contains).toList();
    }

    private int count(Integer value) {
        if (value == null || value < 0 || value > 100000) throw invalid();
        return value;
    }

    private String validName(String value, int max) {
        if (value == null) throw invalid();
        String name = value.strip();
        int points = name.codePointCount(0, name.length());
        if (points < 1 || points > max || name.chars().anyMatch(Character::isISOControl)) throw invalid();
        return name;
    }

    private String validNameAllowBlank(String value, int max) {
        if (value == null) return "";
        String name = value.strip();
        int points = name.codePointCount(0, name.length());
        if (points > max || name.chars().anyMatch(Character::isISOControl)) throw invalid();
        return name;
    }

    private static String uuid(String value) {
        if (value == null || !value.matches(UUID_PATTERN)) throw invalid();
        return UUID.fromString(value).toString();
    }

    private String owner(Authentication auth) {
        if (auth == null || auth.getPrincipal() == null || !(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        return identity.userId().toString();
    }

    private void lockUser(String user) {
        db.queryForObject("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE", String.class, user);
    }

    private static BusinessException invalid() {
        return new BusinessException("VALIDATION_FAILED", "选股方案或执行记录格式不正确", HttpStatus.BAD_REQUEST);
    }
    private static BusinessException nameTaken() {
        return new BusinessException("SCREENING_PLAN_NAME_TAKEN", "已有同名选股方案，请换一个名称", HttpStatus.CONFLICT);
    }
    private static BusinessException planLimit() {
        return new BusinessException("SCREENING_PLAN_LIMIT", "选股方案最多保存 " + MAX_PLANS + " 个，请先删除不再使用的方案", HttpStatus.UNPROCESSABLE_ENTITY);
    }
    private static BusinessException notFound(String message) {
        return new BusinessException("RESOURCE_NOT_FOUND", message, HttpStatus.NOT_FOUND);
    }
}
