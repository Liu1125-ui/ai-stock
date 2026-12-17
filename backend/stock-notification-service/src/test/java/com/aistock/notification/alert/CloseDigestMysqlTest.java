package com.aistock.notification.alert;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.notification.alertmail.AlertMailTransport;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 通知库真实 MySQL 集成（V9/V12 迁移 + CloseDigest SQL）：旧行兼容、结构化列落库、同用户同日只投递一封、
 * 已受理/未知不重发、不同用户互不影响。需要隔离测试库 MAIL_TEST_DB_URL/PASSWORD（见 scripts/start-auth-test-db.ps1）。
 */
@Tag("mysql")
class CloseDigestMysqlTest {
 static final Instant NOW = ClosingDigestTestSupport.NOW;
 static final Clock CLOCK = ClosingDigestTestSupport.fixed(NOW);
 static final String DAY = ClosingDigestTestSupport.DAY;
 static final UUID OWNER = UUID.fromString("44444444-4444-4444-4444-444444444444");
 static final UUID OTHER = UUID.fromString("55555555-5555-5555-5555-555555555555");
 static final UUID THIRD = UUID.fromString("66666666-6666-6666-6666-666666666666");
 JdbcTemplate jdbc;
 ClosingDigestTestSupport.Portal portal;
 RecordingTransport transport;
 CloseDigest digest;
 MockMvc mvc;

 @BeforeEach void setup() throws Exception {
  var url = System.getenv("MAIL_TEST_DB_URL");
  var password = System.getenv("MAIL_TEST_DB_PASSWORD");
  if (!"jdbc:mysql://127.0.0.1:13316/stock_notification_test?serverTimezone=UTC".equals(url) || password == null || password.isBlank())
   throw new IllegalStateException("isolated mail test DB required");
  var source = new DriverManagerDataSource(url, "root", password);
  source.setDriverClassName("com.mysql.cj.jdbc.Driver");
  jdbc = new JdbcTemplate(source);
  if (!"stock_notification_test".equals(jdbc.queryForObject("select database()", String.class)))
   throw new IllegalStateException("not an isolated test database");
  Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
  jdbc.update("delete from closing_digest");
  jdbc.update("delete from closing_preference");
  jdbc.update("delete from alert_trigger where owner_id in (?,?,?)", OWNER.toString(), OTHER.toString(), THIRD.toString());
  portal = new ClosingDigestTestSupport.Portal();
  transport = new RecordingTransport();
  digest = ClosingDigestTestSupport.digest(jdbc, portal, transport, CLOCK);
  mvc = MockMvcBuilders.standaloneSetup(digest).setControllerAdvice(new ApiExceptionHandler()).build();
 }

 @AfterEach void teardown() {
  portal.close();
 }

 private void due() { ClosingDigestTestSupport.due(jdbc, NOW); }
 private String str(String sql, Object... args) { return jdbc.queryForObject(sql, String.class, args); }
 private Integer num(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }
 private void pref(UUID owner, boolean mail) {
  jdbc.update("INSERT INTO closing_preference(owner_id,enabled,mail,simulation,verification,revision,next_check,last_state) VALUES(?,?,?,?,?,?,?,?)",
      owner.toString(), true, mail, true, true, UUID.randomUUID().toString(), Timestamp.from(NOW), "WAITING");
 }
 private JsonNode getData(UUID owner) throws Exception {
  var response = mvc.perform(get("/api/v1/messages/closing").requestAttr(NotificationSecurityFilter.OWNER, owner))
      .andExpect(status().isOk()).andReturn().getResponse();
  return ClosingDigestTestSupport.json(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
 }
 private void savePref(UUID owner, String body) throws Exception {
  mvc.perform(post("/api/v1/messages/closing").requestAttr(NotificationSecurityFilter.OWNER, owner)
      .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
 }

 @Test void oldRowsKeepDefaultsAndStructuredColumnsAreAppended() throws Exception {
  // 旧版本只写 enabled/mail 与 body/delivery；V12 追加列按默认值/NULL 兼容。
  jdbc.update("INSERT INTO closing_preference(owner_id,enabled,mail,revision,next_check,last_state) VALUES(?,?,?,?,?,?)",
      OWNER.toString(), true, false, UUID.randomUUID().toString(), Timestamp.from(NOW), "WAITING");
  jdbc.update("INSERT INTO closing_digest(owner_id,trade_day,body,updated_at,delivery) VALUES(?,?,?,?,?)",
      OWNER.toString(), java.sql.Date.valueOf("2026-12-14"), "旧版复盘正文", Timestamp.from(NOW), "ACCEPTED");
  assertEquals(Boolean.FALSE, jdbc.queryForObject("SELECT simulation FROM closing_preference WHERE owner_id=?", Boolean.class, OWNER.toString()));
  assertEquals(Boolean.TRUE, jdbc.queryForObject("SELECT verification FROM closing_preference WHERE owner_id=?", Boolean.class, OWNER.toString()));
  for (var column : List.of("covered", "total", "up_count", "down_count", "flat_count", "alerts", "verification_state", "verified_points",
      "verified_full", "verified_partial", "verified_unverified", "simulation_state", "simulation_reason", "simulation_equity_fen",
      "simulation_return_percent", "simulation_realized_fen", "simulation_net_flow_fen")) {
   assertNull(jdbc.queryForObject("SELECT " + column + " FROM closing_digest WHERE owner_id=? AND trade_day=?", Object.class,
       OWNER.toString(), java.sql.Date.valueOf("2026-12-14")), column);
  }
  var before = getData(OWNER);
  assertEquals(false, before.path("settings").path("simulation").asBoolean());
  assertEquals(true, before.path("settings").path("verification").asBoolean());
  var week = before.path("weekly").get(0);
  assertEquals("2026-12-14", week.path("weekStart").asText());
  assertEquals(1, week.path("days").asInt());
  assertTrue(week.path("alerts").isNull());
  assertTrue(week.path("verifiedPoints").isNull());
  assertTrue(week.path("startEquityFen").isNull());
  assertEquals("UNAVAILABLE", week.path("state").asText());

  // 旧偏好重跑（verification 默认开、simulation 默认关）：只补核验，不调用模拟接口。
  due();
  digest.tick();
  assertEquals(1, portal.predictionCalls.get());
  assertEquals(0, portal.simulationCalls.get());
  assertEquals(3, num("SELECT verified_points FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertNull(jdbc.queryForObject("SELECT simulation_state FROM closing_digest WHERE owner_id=? AND trade_day=?", String.class, OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals("READY", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
 }

 @Test void repeatedTicksDeliverOneMailAndUnknownIsNeverResentOnRealMysql() throws Exception {
  jdbc.update("INSERT INTO alert_trigger(trigger_id,owner_id,instrument_id,rule_id,trade_date,rule_revision,snapshot_json,created_at) VALUES(?,?,'SH600030',?,?,0,'{}',CURRENT_TIMESTAMP(6))", UUID.randomUUID().toString(), OWNER.toString(), UUID.randomUUID().toString(), java.sql.Date.valueOf(DAY));
  jdbc.update("INSERT INTO alert_trigger(trigger_id,owner_id,instrument_id,rule_id,trade_date,rule_revision,snapshot_json,created_at) VALUES(?,?,'SH600030',?,?,0,'{}',CURRENT_TIMESTAMP(6))", UUID.randomUUID().toString(), OWNER.toString(), UUID.randomUUID().toString(), java.sql.Date.valueOf(DAY));
  savePref(OWNER, "{\"enabled\":true,\"mail\":true,\"simulation\":true,\"verification\":true}");
  for (int i = 0; i < 3; i++) {
   due();
   digest.tick();
  }
  assertEquals(1, transport.calls.get(), "同一用户同一交易日只投递一封");
  var row = jdbc.queryForMap("SELECT * FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY));
  assertEquals("ACCEPTED", row.get("delivery"));
  assertTrue(((String) row.get("body")).contains("模拟表现：总资产 1010.00 元，总收益率 1.00%，已实现盈亏 5.00 元。"), (String) row.get("body"));
  assertEquals(2, ((Number) row.get("covered")).intValue());
  assertEquals(2, ((Number) row.get("alerts")).intValue());
  assertEquals(3, ((Number) row.get("verified_points")).intValue());
  assertEquals(1, ((Number) row.get("verified_full")).intValue());
  assertEquals(2, ((Number) row.get("verified_partial")).intValue());
  assertEquals(1, ((Number) row.get("verified_unverified")).intValue());
  assertEquals(101000L, ((Number) row.get("simulation_equity_fen")).longValue());
  assertEquals(1.0, ((Number) row.get("simulation_return_percent")).doubleValue(), 1e-9);
  assertEquals(500L, ((Number) row.get("simulation_realized_fen")).longValue());
  assertEquals(0L, ((Number) row.get("simulation_net_flow_fen")).longValue());
  assertEquals("READY", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));

  // 不同用户互不影响：第二个用户正常投递一次。
  pref(OTHER, true);
  due();
  digest.tick();
  assertEquals(2, transport.calls.get());
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OTHER.toString(), java.sql.Date.valueOf(DAY)));

  // 投递未知为终态：不自动重发，也不影响其他用户。
  transport.result = AlertMailTransport.Result.UNKNOWN;
  pref(THIRD, true);
  due();
  digest.tick();
  assertEquals(3, transport.calls.get());
  assertEquals("UNKNOWN", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", THIRD.toString(), java.sql.Date.valueOf(DAY)));
  due();
  digest.tick();
  assertEquals(3, transport.calls.get(), "投递未知不自动重发");
  assertEquals("UNKNOWN", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", THIRD.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, num("SELECT COUNT(*) FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
 }

 @Test void reReadExposesWeeklyThroughRealMysqlRows() throws Exception {
  pref(OWNER, false);
  for (int i = 0; i < 2; i++) { due(); digest.tick(); }
  var data = getData(OWNER);
  assertEquals(1, data.path("items").size());
  var week = data.path("weekly").get(0);
  assertEquals("2026-12-14", week.path("weekStart").asText());
  assertEquals("2026-12-18", week.path("weekEnd").asText());
  assertEquals(1, week.path("days").asInt());
  assertEquals("2026-12-15", week.path("lastDay").asText());
  assertEquals(2, week.path("lastDayCovered").asInt());
  assertEquals(2, week.path("lastDayTotal").asInt());
  assertEquals(101000L, week.path("startEquityFen").asLong());
  assertEquals(101000L, week.path("endEquityFen").asLong());
  assertEquals(0L, week.path("netFlowFen").asLong());
  assertTrue(week.path("weekReturnPercent").isNull());
  assertEquals("INSUFFICIENT_DATA", week.path("state").asText());
  assertFalse(week.path("reason").asText().isBlank());
 }

 static final class RecordingTransport implements AlertMailTransport {
  final AtomicInteger calls = new AtomicInteger();
  volatile Result result = Result.ACCEPTED;
  @Override public boolean ready() { return true; }
  @Override public Result send(Command command) { calls.incrementAndGet(); return result; }
 }
}
