package com.aistock.notification.alert;

import com.aistock.common.*;
import com.aistock.notification.alertmail.AlertMailTransport;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

/**
 * 每日收盘复盘（G 批 34）与每周总结数据（G 批 35）。
 * 复用既有 /api/v1/messages/closing，不新增公网路由；核验/模拟为可选增强，失败时降级并写明原因，不补造；
 * 同一用户同一交易日最多投递一封邮件（closing_digest 主键 + delivery 条件更新）。
 */
@RestController
@RequestMapping("/api/v1/messages/closing")
public class CloseDigest {
 private static final Set<String> REQUEST_FIELDS = Set.of("enabled", "mail", "simulation", "verification");
 private static final String STATE_AVAILABLE = "AVAILABLE";
 private static final String STATE_UNAVAILABLE = "UNAVAILABLE";
 private final JdbcTemplate db;
 private final AlertRemoteHttp remote;
 private final AlertMailAccountClient accounts;
 private final AlertMailTransport smtp;
 private final Clock clock;
 public CloseDigest(JdbcTemplate db, AlertRemoteHttp remote, AlertMailAccountClient accounts, AlertMailTransport smtp, Clock clock) {
  this.db = db; this.remote = remote; this.accounts = accounts; this.smtp = smtp; this.clock = clock;
 }
 public record Choice(Boolean enabled, Boolean mail, Boolean simulation, Boolean verification) {
  /** 兼容旧调用：仅传 enabled/mail 时，simulation/verification 沿用已保存设置。 */
  public Choice(Boolean enabled, Boolean mail) { this(enabled, mail, null, null); }
 }
 public record Settings(boolean enabled, boolean mail, boolean simulation, boolean verification, String state) {}
 public record Report(String day, String body, String delivery) {}
 public record View(Settings settings, List<Report> items, List<ClosingWeeks.Week> weekly, boolean ready) {}
 record Verification(String state, Integer points, Integer full, Integer partial, Integer unverified) {}
 record Simulation(String state, Long equityFen, Double returnPercent, Long realizedFen, Long netFlowFen, String reason) {}
 private record Prior(Verification verification, Simulation simulation) {}
 record Job(String owner, String revision, boolean mail, boolean simulation, boolean verification) {}

 @GetMapping public ApiResponse<?> read(@RequestAttribute(NotificationSecurityFilter.OWNER) UUID owner) {
  var rows = db.query("SELECT trade_day,body,delivery FROM closing_digest WHERE owner_id=? ORDER BY trade_day DESC LIMIT 10",
      (r, i) -> new Report(r.getDate(1).toLocalDate().toString(), r.getString(2), r.getString(3)), owner.toString());
  var weekly = ClosingWeeks.weekly(dailyRows(owner));
  return ApiResponse.success(new View(settings(owner), rows, weekly, smtp.ready()), TraceIds.normalize(null));
 }

 @PostMapping public ApiResponse<?> save(@RequestAttribute(NotificationSecurityFilter.OWNER) UUID owner, @RequestBody JsonNode body) {
  return apply(owner, choice(body));
 }

 /** 程序内兼容入口：未给出的开关沿用已保存值；HTTP 入口仍按契约严格校验。 */
 public ApiResponse<?> save(UUID owner, Choice pref) {
  if (pref == null) throw invalid();
  if (Boolean.TRUE.equals(pref.enabled()) && (pref.simulation() == null || pref.verification() == null)) {
   var existing = settings(owner);
   pref = new Choice(pref.enabled(), pref.mail(),
       pref.simulation() != null ? pref.simulation() : existing.simulation(),
       pref.verification() != null ? pref.verification() : existing.verification());
  }
  return apply(owner, pref);
 }

 private ApiResponse<?> apply(UUID owner, Choice pref) {
  if (pref == null || pref.enabled() == null || pref.mail() == null) throw invalid();
  boolean enabled = pref.enabled(), mail = pref.mail();
  if (mail && !enabled) throw invalid();
  if (enabled && (pref.simulation() == null || pref.verification() == null)) throw invalid();
  if (mail) {
   var account = accounts.context(owner);
   if (!smtp.ready() || !account.emailVerified() || !"ENABLED".equals(account.status()))
    throw new BusinessException("VALIDATION_FAILED", "请核对邮箱验证和邮件服务状态", HttpStatus.BAD_REQUEST);
  }
  boolean simulation, verification;
  if (enabled) {
   simulation = pref.simulation();
   verification = pref.verification();
  } else {
   // enabled=false 时不要求 simulation/verification；未提供则保留已保存选择，首次保存取默认值（模拟关、核验开）。
   var existing = settings(owner);
   simulation = pref.simulation() != null ? pref.simulation() : existing.simulation();
   verification = pref.verification() != null ? pref.verification() : existing.verification();
  }
  var now = Timestamp.from(clock.instant());
  db.update("""
    INSERT INTO closing_preference(owner_id,enabled,mail,simulation,verification,revision,next_check,last_state) VALUES(?,?,?,?,?,?,?,?)
    ON DUPLICATE KEY UPDATE enabled=VALUES(enabled),mail=VALUES(mail),simulation=VALUES(simulation),verification=VALUES(verification),revision=VALUES(revision),next_check=VALUES(next_check),last_state=VALUES(last_state)
    """, owner.toString(), enabled, mail, simulation, verification, UUID.randomUUID().toString(), now, enabled ? "WAITING" : "OFF");
  return read(owner);
 }

 private Settings settings(UUID owner) {
  var rows = db.query("SELECT enabled,mail,simulation,verification,last_state FROM closing_preference WHERE owner_id=?",
      (r, i) -> new Settings(r.getBoolean(1), r.getBoolean(2), r.getBoolean(3), r.getBoolean(4), r.getString(5)), owner.toString());
  return rows.isEmpty() ? new Settings(false, false, false, true, "OFF") : rows.get(0);
 }

 private List<ClosingWeeks.DayRow> dailyRows(UUID owner) {
  return db.query("""
    SELECT trade_day,covered,total,alerts,verified_points,verified_full,verified_partial,simulation_equity_fen,simulation_net_flow_fen
    FROM closing_digest WHERE owner_id=? ORDER BY trade_day DESC LIMIT 200
    """, (r, i) -> new ClosingWeeks.DayRow(r.getDate(1).toLocalDate(), nullableInt(r, 2), nullableInt(r, 3), nullableInt(r, 4),
      nullableInt(r, 5), nullableInt(r, 6), nullableInt(r, 7), nullableLong(r, 8), nullableLong(r, 9)), owner.toString());
 }

 static LocalDate day(Instant at) {
  var now = at.atZone(ZoneId.of("Asia/Shanghai"));
  if (now.getHour() >= 8 && now.getHour() < 20) return null;
  var d = now.toLocalDate().minusDays(now.getHour() < 8 ? 1 : 0);
  return d.getDayOfWeek().getValue() > 5 ? null : d;
 }

 static boolean sendable(boolean enabled, boolean mail, int covered, int total) {
  return enabled && mail && total > 0 && covered == total;
 }

 @Scheduled(fixedDelay = 60000, initialDelay = 20000)
 public void tick() {
  var now = clock.instant();
  var day = day(now);
  if (day == null) return;
  var due = Timestamp.from(now);
  var jobs = db.query("SELECT owner_id,revision,mail,simulation,verification FROM closing_preference WHERE enabled=1 AND next_check<=? ORDER BY next_check LIMIT 20",
      (rs, i) -> new Job(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getBoolean(5)), due);
  for (var job : jobs) {
   var claimed = Timestamp.from(now.plus(Duration.ofMinutes(15)));
   if (db.update("UPDATE closing_preference SET next_check=? WHERE owner_id=? AND revision=? AND enabled=1 AND next_check<=?", claimed, job.owner(), job.revision(), due) != 1) continue;
   String state;
   try { state = generate(job, day); } catch (RuntimeException ex) { state = "RETRY"; }
   db.update("UPDATE closing_preference SET last_state=? WHERE owner_id=? AND revision=?", state, job.owner(), job.revision());
  }
 }

 String generate(Job job, LocalDate day) {
  var id = UUID.fromString(job.owner());
  var context = accounts.context(id);
  if (!"ENABLED".equals(context.status())) return "DISABLED";
  var stocks = remote.get("stock-user-service", "/internal/v1/users/" + id + "/closing-watchlist").required("ids");
  if (!stocks.isArray()) throw AlertRemoteHttp.invalid();
  var ids = new ArrayList<String>();
  for (var value : stocks) {
   if (!value.asText().matches("(SH|SZ)[0-9]{6}")) throw AlertRemoteHttp.invalid();
   ids.add(value.asText());
  }
  if (ids.isEmpty()) return "EMPTY";
  int up = 0, down = 0, flat = 0;
  for (int i = 0; i < ids.size(); i += 20) {
   var q = remote.get("stock-market-service", "/internal/v1/market/closing/" + day + "?ids=" + String.join(",", ids.subList(i, Math.min(i + 20, ids.size()))));
   up += count(q, "up"); down += count(q, "down"); flat += count(q, "flat");
  }
  int covered = up + down + flat;
  if (covered == 0) return "WAITING";
  if (covered > ids.size()) throw AlertRemoteHttp.invalid();
  int alerts = Math.toIntExact(Objects.requireNonNullElse(
      db.queryForObject("SELECT COUNT(*) FROM alert_trigger WHERE owner_id=? AND trade_date=?", Long.class, job.owner(), java.sql.Date.valueOf(day)), 0L));
  var prior = job.verification() || job.simulation() ? prior(job.owner(), day) : null;
  // 可选增强：开关关闭时不进入正文与结构化指标，也不调用对应内部接口。
  var verification = job.verification() ? verification(job, day, prior == null ? null : prior.verification()) : null;
  var simulation = job.simulation() ? simulation(job, day, prior == null ? null : prior.simulation()) : null;
  String body = body(day, covered, ids.size(), up, down, flat, alerts, verification, simulation);
  saveDigest(job, day, body, covered, ids.size(), up, down, flat, alerts, verification, simulation);
  if (sendable(true, job.mail(), covered, ids.size()) && day.equals(day(clock.instant()))) {
   if (!smtp.ready() || !context.emailVerified()) return "NO_MAIL";
   var target = accounts.target(id, context.revision());
   if (!target.emailVerified() || !"ENABLED".equals(target.status()) || !id.equals(target.userId())) return "NO_MAIL";
   var command = new AlertMailTransport.Command(target.email(), "股票系统 · " + day + " 收盘复盘",
       body + "\n统计截至本次生成时，后续变化请查看消息中心。可在消息中心关闭邮件。");
   if (claim(job, day) == 1) {
    var result = smtp.send(command);
    db.update("UPDATE closing_digest SET delivery=? WHERE owner_id=? AND trade_day=?",
        result == AlertMailTransport.Result.DEFINITE_NOT_ACCEPTED ? "REJECTED" : result.name(), job.owner(), java.sql.Date.valueOf(day));
   }
  }
  return covered == ids.size() ? "READY" : "PARTIAL";
 }

 /**
  * 同一用户同一交易日最多一个发送者：仅当 delivery 仍为 NONE 且订阅版本/邮件开关未变时，
  * 以单条条件更新原子占用为 UNKNOWN。已 ACCEPTED/UNKNOWN/REJECTED 的行不会再次命中。
  */
 private int claim(Job job, LocalDate day) {
  return db.update("""
    UPDATE closing_digest SET delivery='UNKNOWN'
    WHERE owner_id=? AND trade_day=? AND delivery='NONE'
      AND EXISTS (SELECT 1 FROM closing_preference p WHERE p.owner_id=? AND p.revision=? AND p.enabled=1 AND p.mail=1)
    """, job.owner(), java.sql.Date.valueOf(day), job.owner(), job.revision());
 }

 private Verification verification(Job job, LocalDate day, Verification prior) {
  try {
   var data = remote.get("stock-prediction-service", "/internal/v1/prediction-verifications/closing/" + job.owner() + "/" + day);
   int points = count(data, "count"), full = count(data, "fullCount"), partial = count(data, "partialCount"), unverified = count(data, "unverifiedCount");
   if (points != full + partial) throw AlertRemoteHttp.invalid();
   return new Verification(STATE_AVAILABLE, points, full, partial, unverified);
  } catch (RuntimeException unavailable) {
   // 核验服务暂不可用：沿用当日已记录的真实结果（避免重跑回退），否则明示不可用，绝不补造。
   if (prior != null && STATE_AVAILABLE.equals(prior.state()) && prior.points() != null) return prior;
   return new Verification(STATE_UNAVAILABLE, null, null, null, null);
  }
 }

 private Simulation simulation(Job job, LocalDate day, Simulation prior) {
  try {
   var data = remote.get("stock-user-service", "/internal/v1/users/" + job.owner() + "/closing-simulation?day=" + day);
   var stateNode = data.get("state");
   if (stateNode == null || !stateNode.isTextual() || !Set.of(STATE_AVAILABLE, "NO_ACCOUNT", "NO_INITIAL_CASH", "INCOMPLETE").contains(stateNode.textValue()))
    throw AlertRemoteHttp.invalid();
   String state = stateNode.textValue();
   String reason = reason(data.get("reason"));
   if (!STATE_AVAILABLE.equals(state)) return new Simulation(state, null, null, null, null, reason == null || reason.isBlank() ? "模拟表现暂不可用" : reason);
   long equity = longField(data, "equityFen"), cash = longField(data, "cashFen"), market = longField(data, "marketValueFen");
   long realized = longField(data, "realizedFen"), netFlow = longField(data, "netFlowFen");
   var returnNode = data.get("returnPercent");
   if (returnNode == null || !returnNode.isNumber()) throw AlertRemoteHttp.invalid();
   if (equity < 0 || cash < 0 || market < 0 || equity != Math.addExact(cash, market)) throw AlertRemoteHttp.invalid();
   double returnPercent = returnNode.doubleValue();
   if (!Double.isFinite(returnPercent)) throw AlertRemoteHttp.invalid();
   return new Simulation(STATE_AVAILABLE, equity, returnPercent, realized, netFlow, reason == null ? "" : reason);
  } catch (RuntimeException unavailable) {
   if (prior != null && STATE_AVAILABLE.equals(prior.state()) && prior.equityFen() != null) return prior;
   return new Simulation(STATE_UNAVAILABLE, null, null, null, null, "模拟数据服务暂不可用");
  }
 }

 private Prior prior(String owner, LocalDate day) {
  var rows = db.query("""
    SELECT verification_state,verified_points,verified_full,verified_partial,verified_unverified,
           simulation_state,simulation_reason,simulation_equity_fen,simulation_return_percent,simulation_realized_fen,simulation_net_flow_fen
    FROM closing_digest WHERE owner_id=? AND trade_day=?
    """, (r, i) -> new Prior(
      new Verification(r.getString(1),
        nullableInt(r, 2), nullableInt(r, 3), nullableInt(r, 4), nullableInt(r, 5)),
      new Simulation(r.getString(6), nullableLong(r, 8), nullableDouble(r, 9), nullableLong(r, 10), nullableLong(r, 11), r.getString(7))),
    owner, java.sql.Date.valueOf(day));
  return rows.isEmpty() ? null : rows.get(0);
 }

 private void saveDigest(Job job, LocalDate day, String body, int covered, int total, int up, int down, int flat, int alerts,
     Verification verification, Simulation simulation) {
  boolean hasVerification = verification != null, hasSimulation = simulation != null;
  boolean simulationAvailable = hasSimulation && STATE_AVAILABLE.equals(simulation.state());
  db.update("""
    INSERT INTO closing_digest(owner_id,trade_day,body,updated_at,covered,total,up_count,down_count,flat_count,alerts,
      verification_state,verified_points,verified_full,verified_partial,verified_unverified,
      simulation_state,simulation_reason,simulation_equity_fen,simulation_return_percent,simulation_realized_fen,simulation_net_flow_fen)
    SELECT owner_id,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,? FROM closing_preference WHERE owner_id=? AND revision=? AND enabled=1
    ON DUPLICATE KEY UPDATE body=VALUES(body),updated_at=VALUES(updated_at),covered=VALUES(covered),total=VALUES(total),
      up_count=VALUES(up_count),down_count=VALUES(down_count),flat_count=VALUES(flat_count),alerts=VALUES(alerts),
      verification_state=VALUES(verification_state),verified_points=VALUES(verified_points),verified_full=VALUES(verified_full),
      verified_partial=VALUES(verified_partial),verified_unverified=VALUES(verified_unverified),
      simulation_state=VALUES(simulation_state),simulation_reason=VALUES(simulation_reason),
      simulation_equity_fen=VALUES(simulation_equity_fen),simulation_return_percent=VALUES(simulation_return_percent),
      simulation_realized_fen=VALUES(simulation_realized_fen),simulation_net_flow_fen=VALUES(simulation_net_flow_fen)
    """,
    java.sql.Date.valueOf(day), body, Timestamp.from(clock.instant()), covered, total, up, down, flat, alerts,
    hasVerification ? verification.state() : null,
    hasVerification ? verification.points() : null,
    hasVerification ? verification.full() : null,
    hasVerification ? verification.partial() : null,
    hasVerification ? verification.unverified() : null,
    hasSimulation ? simulation.state() : null,
    hasSimulation ? (simulation.reason() == null ? "" : simulation.reason()) : null,
    simulationAvailable ? simulation.equityFen() : null,
    simulationAvailable ? simulation.returnPercent() : null,
    simulationAvailable ? simulation.realizedFen() : null,
    simulationAvailable ? simulation.netFlowFen() : null,
    job.owner(), job.revision());
 }

 static String body(LocalDate day, int covered, int total, int up, int down, int flat, int alerts,
     Verification verification, Simulation simulation) {
  var text = new StringBuilder().append(day).append(" 沪深自选已覆盖 ").append(covered).append('/').append(total)
      .append(" 只，上涨 ").append(up).append(" 只，下跌 ").append(down).append(" 只，平盘 ").append(flat)
      .append(" 只。价格及涨跌幅预警触发 ").append(alerts).append(" 条");
  if (verification != null) {
   if (STATE_AVAILABLE.equals(verification.state())) {
    text.append("；当日目标已核验 ").append(verification.points()).append(" 个预测点，其中 5/5 完整 ").append(verification.full())
        .append(" 条、部分 ").append(verification.partial()).append(" 条、未核验 ").append(verification.unverified()).append(" 条");
   } else {
    text.append("；当日预测核验暂不可用，未纳入本次统计");
   }
  }
  text.append('。');
  if (simulation != null) {
   if (STATE_AVAILABLE.equals(simulation.state())) {
    text.append("模拟表现：总资产 ").append(yuan(simulation.equityFen())).append(" 元，总收益率 ")
        .append(percent(simulation.returnPercent())).append("，已实现盈亏 ").append(yuan(simulation.realizedFen())).append(" 元。");
   } else {
    text.append("模拟表现暂不可用：").append(simulation.reason()).append("。");
   }
  }
  return text.toString();
 }

 static String yuan(long fen) {
  return BigDecimal.valueOf(fen, 2).toPlainString();
 }

 static String percent(double value) {
  return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
 }

 // ---- HTTP 请求严格校验（enabled、mail 必填布尔；enabled=true 时 simulation、verification 必填布尔） ----
 static Choice choice(JsonNode body) {
  if (body == null || !body.isObject()) throw invalid();
  body.fieldNames().forEachRemaining(name -> { if (!REQUEST_FIELDS.contains(name)) throw invalid(); });
  Boolean enabled = bool(body, "enabled", true);
  Boolean mail = bool(body, "mail", true);
  Boolean simulation = bool(body, "simulation", false);
  Boolean verification = bool(body, "verification", false);
  if (mail && !enabled) throw invalid();
  if (enabled && (simulation == null || verification == null)) throw invalid();
  return new Choice(enabled, mail, simulation, verification);
 }

 static Boolean bool(JsonNode body, String name, boolean required) {
  if (!body.has(name)) { if (required) throw invalid(); return null; }
  if (!body.get(name).isBoolean()) throw invalid();
  return body.get(name).booleanValue();
 }

 static BusinessException invalid() {
  return new BusinessException("VALIDATION_FAILED", "请选择有效订阅项", HttpStatus.BAD_REQUEST);
 }

 private static int count(JsonNode data, String key) {
  var value = data.required(key);
  if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) throw AlertRemoteHttp.invalid();
  return value.intValue();
 }

 private static long longField(JsonNode data, String key) {
  var value = data.get(key);
  if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) throw AlertRemoteHttp.invalid();
  return value.longValue();
 }

 private static String reason(JsonNode node) {
  if (node == null || node.isNull()) return null;
  if (!node.isTextual()) throw AlertRemoteHttp.invalid();
  String text = node.textValue().strip();
  if (text.length() > 160 || text.chars().anyMatch(Character::isISOControl)) throw AlertRemoteHttp.invalid();
  return text;
 }

 private static Integer nullableInt(ResultSet r, int column) throws SQLException {
  var value = r.getObject(column);
  return value == null ? null : ((Number) value).intValue();
 }

 private static Long nullableLong(ResultSet r, int column) throws SQLException {
  var value = r.getObject(column);
  return value == null ? null : ((Number) value).longValue();
 }

 private static Double nullableDouble(ResultSet r, int column) throws SQLException {
  var value = r.getObject(column);
  return value == null ? null : ((Number) value).doubleValue();
 }
}
