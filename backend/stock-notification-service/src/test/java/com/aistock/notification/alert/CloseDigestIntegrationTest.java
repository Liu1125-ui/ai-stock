package com.aistock.notification.alert;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.notification.alertmail.AlertMailTransport;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 34/35 端到端（非 MySQL）：真实 JDBC(H2 MySQL 模式) + 本地 HTTP 内部服务替身 + 隔离 SMTP 接收器。
 * 证明同一用户同一交易日重复 tick/并发生成只投递一封邮件，且已 ACCEPTED/UNKNOWN/REJECTED 不重发。
 */
class CloseDigestIntegrationTest {
 static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
 static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");
 static final UUID THIRD = UUID.fromString("33333333-3333-3333-3333-333333333333");
 static final Instant NOW = ClosingDigestTestSupport.NOW;
 static final Clock CLOCK = ClosingDigestTestSupport.fixed(NOW);
 static final String DAY = ClosingDigestTestSupport.DAY;
 static final String ENABLED_ALL = "{\"enabled\":true,\"mail\":true,\"simulation\":true,\"verification\":true}";
 static final String ENABLED_NO_MAIL = "{\"enabled\":true,\"mail\":false,\"simulation\":true,\"verification\":true}";
 static final String ENABLED_PLAIN = "{\"enabled\":true,\"mail\":false,\"simulation\":false,\"verification\":false}";

 JdbcTemplate jdbc;
 ClosingDigestTestSupport.Portal portal;
 ClosingDigestTestSupport.SmtpSink sink;
 com.aistock.notification.alertmail.SmtpAlertMailTransport transport;
 CloseDigest digest;
 MockMvc mvc;

 @BeforeEach void setup() throws Exception {
  jdbc = ClosingDigestTestSupport.h2Database();
  portal = new ClosingDigestTestSupport.Portal();
  sink = new ClosingDigestTestSupport.SmtpSink();
  transport = ClosingDigestTestSupport.smtpTransport(sink);
  digest = ClosingDigestTestSupport.digest(jdbc, portal, transport, CLOCK);
  mvc = MockMvcBuilders.standaloneSetup(digest).setControllerAdvice(new ApiExceptionHandler()).build();
 }

 @AfterEach void teardown() {
  transport.close();
  sink.close();
  portal.close();
 }

 private MockHttpServletRequestBuilder postClosing(UUID owner, String body) {
  return post("/api/v1/messages/closing").requestAttr(NotificationSecurityFilter.OWNER, owner)
      .contentType(MediaType.APPLICATION_JSON).content(body);
 }
 private MockHttpServletRequestBuilder getClosing(UUID owner) {
  return get("/api/v1/messages/closing").requestAttr(NotificationSecurityFilter.OWNER, owner);
 }
 private void tickAt(Instant at, CloseDigest target) {
  ClosingDigestTestSupport.due(jdbc, at);
  target.tick();
 }
 private String str(String sql, Object... args) { return jdbc.queryForObject(sql, String.class, args); }
 private Integer num(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }
 private void alert(UUID owner, String day) {
  jdbc.update("INSERT INTO alert_trigger(trigger_id,owner_id,trade_date) VALUES(?,?,?)",
      UUID.randomUUID().toString(), owner.toString(), java.sql.Date.valueOf(day));
 }
 private Map<String, Object> digestRow(UUID owner, String day) {
  return jdbc.queryForMap("SELECT * FROM closing_digest WHERE owner_id=? AND trade_day=?", owner.toString(), java.sql.Date.valueOf(day));
 }
 private JsonNode read(UUID owner) throws Exception {
  var response = mvc.perform(getClosing(owner)).andExpect(status().isOk()).andReturn().getResponse();
  return ClosingDigestTestSupport.json(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
 }

 @Test void repeatedTicksDeliverExactlyOneMailAndExposeStructuredAndWeeklyData() throws Exception {
  alert(OWNER, DAY);
  alert(OWNER, DAY);
  mvc.perform(postClosing(OWNER, ENABLED_ALL)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.settings.enabled").value(true))
      .andExpect(jsonPath("$.data.settings.mail").value(true))
      .andExpect(jsonPath("$.data.settings.simulation").value(true))
      .andExpect(jsonPath("$.data.settings.verification").value(true))
      .andExpect(jsonPath("$.data.settings.state").value("WAITING"))
      .andExpect(jsonPath("$.data.ready").value(true))
      .andExpect(jsonPath("$.data.weekly").isArray());
  for (int i = 0; i < 3; i++) tickAt(NOW, digest);
  assertEquals(1, sink.accepted(), "同一用户同一交易日只投递一封");
  assertEquals(List.of("<" + ClosingDigestTestSupport.EMAIL + ">"), sink.recipients());
  var row = digestRow(OWNER, DAY);
  assertEquals("ACCEPTED", row.get("delivery"));
  assertNotNull(row.get("body"), "重复 tick 仍更新正文但不重发");
  var body = (String) row.get("body");
  assertTrue(body.contains("已覆盖 2/2 只，上涨 1 只，下跌 1 只，平盘 0 只"), body);
  assertTrue(body.contains("价格及涨跌幅预警触发 2 条"), body);
  assertTrue(body.contains("当日目标已核验 3 个预测点，其中 5/5 完整 1 条、部分 2 条、未核验 1 条"), body);
  assertTrue(body.contains("模拟表现：总资产 1010.00 元，总收益率 1.00%，已实现盈亏 5.00 元。"), body);
  assertEquals(2, num("SELECT covered FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(2, num("SELECT total FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, num("SELECT up_count FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, num("SELECT down_count FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(0, num("SELECT flat_count FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(2, num("SELECT alerts FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals("AVAILABLE", str("SELECT verification_state FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(3, num("SELECT verified_points FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, num("SELECT verified_full FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(2, num("SELECT verified_partial FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, num("SELECT verified_unverified FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals("AVAILABLE", str("SELECT simulation_state FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(101000L, ((Number) row.get("simulation_equity_fen")).longValue());
  assertEquals(1.0, ((Number) row.get("simulation_return_percent")).doubleValue(), 1e-9);
  assertEquals(500L, ((Number) row.get("simulation_realized_fen")).longValue());
  assertEquals(0L, ((Number) row.get("simulation_net_flow_fen")).longValue());
  assertEquals("READY", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
  assertEquals(3, portal.predictionCalls.get(), "每次重跑都读取最新核验摘要");
  assertEquals(3, portal.simulationCalls.get(), "每次重跑都读取最新模拟表现");

  var data = read(OWNER);
  assertEquals(true, data.path("settings").path("simulation").asBoolean());
  assertEquals(true, data.path("settings").path("verification").asBoolean());
  assertEquals(DAY, data.path("items").get(0).path("day").asText());
  assertEquals("ACCEPTED", data.path("items").get(0).path("delivery").asText());
  var week = data.path("weekly").get(0);
  assertEquals("2026-12-14", week.path("weekStart").asText());
  assertEquals("2026-12-18", week.path("weekEnd").asText());
  assertEquals(1, week.path("days").asInt());
  assertEquals(2, week.path("alerts").asInt());
  assertEquals(3, week.path("verifiedPoints").asInt());
  assertEquals(1, week.path("verifiedFull").asInt());
  assertEquals(2, week.path("verifiedPartial").asInt());
  assertEquals(DAY, week.path("lastDay").asText());
  assertEquals(2, week.path("lastDayCovered").asInt());
  assertEquals(2, week.path("lastDayTotal").asInt());
  assertEquals(101000L, week.path("startEquityFen").asLong());
  assertEquals(101000L, week.path("endEquityFen").asLong());
  assertEquals(0L, week.path("netFlowFen").asLong());
  assertTrue(week.path("weekReturnPercent").isNull(), "仅一个净值日不计算周收益");
  assertEquals("INSUFFICIENT_DATA", week.path("state").asText());
  assertFalse(week.path("reason").asText().isBlank());
 }

 @Test void incompleteCoverageWaitsAndOffSwitchesNeverCallInternals() throws Exception {
  portal.up = 1; portal.down = 0; portal.flat = 0;
  mvc.perform(postClosing(OWNER, "{\"enabled\":true,\"mail\":true,\"simulation\":false,\"verification\":false}"))
      .andExpect(status().isOk());
  tickAt(NOW, digest);
  assertEquals(0, sink.accepted());
  assertEquals("PARTIAL", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
  assertEquals("NONE", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(0, portal.predictionCalls.get());
  assertEquals(0, portal.simulationCalls.get());
  assertEquals(0, portal.requestsMatching("closing-simulation"));
  assertEquals(0, portal.requestsMatching("prediction-verifications"));
  var row = digestRow(OWNER, DAY);
  var partialBody = (String) row.get("body");
  assertTrue(partialBody.contains("已覆盖 1/2 只"), partialBody);
  assertFalse(partialBody.contains("核验"), "verification=false 不进入正文");
  assertFalse(partialBody.contains("模拟"), "simulation=false 不进入正文");
  assertNull(row.get("verification_state"));
  assertNull(row.get("verified_points"));
  assertNull(row.get("simulation_state"));
  assertNull(row.get("simulation_equity_fen"));
  var week = read(OWNER).path("weekly").get(0);
  assertEquals(1, week.path("days").asInt());
  assertEquals(0, week.path("alerts").asInt());
  assertTrue(week.path("verifiedPoints").isNull());
  assertTrue(week.path("startEquityFen").isNull());
  assertTrue(week.path("weekReturnPercent").isNull());
  assertEquals("UNAVAILABLE", week.path("state").asText());

  portal.up = 1; portal.down = 1;
  tickAt(NOW, digest);
  assertEquals(1, sink.accepted());
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals("READY", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
  var completeBody = (String) digestRow(OWNER, DAY).get("body");
  assertTrue(completeBody.contains("已覆盖 2/2 只"));
  assertFalse(completeBody.contains("核验"));
  assertFalse(completeBody.contains("模拟"));
 }

 @Test void emptyWatchlistOrMissingMarketNeverWritesOrSends() throws Exception {
  mvc.perform(postClosing(OWNER, "{\"enabled\":true,\"mail\":true,\"simulation\":false,\"verification\":false}"))
      .andExpect(status().isOk());
  portal.watchlist = List.of();
  tickAt(NOW, digest);
  assertEquals("EMPTY", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
  assertEquals(0, num("SELECT COUNT(*) FROM closing_digest WHERE owner_id=?", OWNER.toString()));
  assertEquals(0, sink.accepted());

  portal.watchlist = List.of("SH600030", "SH600519");
  portal.up = 0; portal.down = 0; portal.flat = 0;
  tickAt(NOW, digest);
  assertEquals("WAITING", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
  assertEquals(0, num("SELECT COUNT(*) FROM closing_digest WHERE owner_id=?", OWNER.toString()));
  assertEquals(0, sink.accepted());

  portal.up = 1; portal.down = 1;
  tickAt(NOW, digest);
  assertEquals("READY", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
  assertEquals(1, sink.accepted());
 }

 @Test void switchingTogglesControlsBodyStructuredMetricsAndWeeklyEquity() throws Exception {
  alert(OWNER, DAY);
  mvc.perform(postClosing(OWNER, ENABLED_PLAIN)).andExpect(status().isOk());
  tickAt(NOW, digest);
  assertEquals(0, portal.predictionCalls.get());
  assertEquals(0, portal.simulationCalls.get());
  var off = digestRow(OWNER, DAY);
  assertFalse(((String) off.get("body")).contains("核验"));
  assertFalse(((String) off.get("body")).contains("模拟"));
  assertNull(off.get("verification_state"));
  assertNull(off.get("verified_points"));
  assertNull(off.get("simulation_state"));
  assertNull(off.get("simulation_equity_fen"));
  assertNull(off.get("simulation_net_flow_fen"));
  var offWeek = read(OWNER).path("weekly").get(0);
  assertEquals(1, offWeek.path("alerts").asInt());
  assertTrue(offWeek.path("verifiedPoints").isNull());
  assertTrue(offWeek.path("startEquityFen").isNull());
  assertEquals("UNAVAILABLE", offWeek.path("state").asText());

  mvc.perform(postClosing(OWNER, ENABLED_NO_MAIL)).andExpect(status().isOk());
  tickAt(NOW, digest);
  assertEquals(1, portal.predictionCalls.get());
  assertEquals(1, portal.simulationCalls.get());
  var on = digestRow(OWNER, DAY);
  var onBody = (String) on.get("body");
  assertTrue(onBody.contains("其中 5/5 完整 1 条、部分 2 条、未核验 1 条"), onBody);
  assertTrue(onBody.contains("模拟表现：总资产 1010.00 元，总收益率 1.00%"), onBody);
  assertEquals(3, ((Number) on.get("verified_points")).intValue());
  assertEquals(101000L, ((Number) on.get("simulation_equity_fen")).longValue());
  var onWeek = read(OWNER).path("weekly").get(0);
  assertEquals(3, onWeek.path("verifiedPoints").asInt());
  assertEquals(101000L, onWeek.path("startEquityFen").asLong());
  assertEquals(101000L, onWeek.path("endEquityFen").asLong());
  assertEquals("INSUFFICIENT_DATA", onWeek.path("state").asText());

  // 再次关闭后，正文与结构化指标都不再保留对应内容，也不调用对应内部接口。
  mvc.perform(postClosing(OWNER, ENABLED_PLAIN)).andExpect(status().isOk());
  tickAt(NOW, digest);
  assertEquals(1, portal.predictionCalls.get());
  assertEquals(1, portal.simulationCalls.get());
  var cleared = digestRow(OWNER, DAY);
  assertFalse(((String) cleared.get("body")).contains("核验"));
  assertFalse(((String) cleared.get("body")).contains("模拟"));
  assertNull(cleared.get("verification_state"));
  assertNull(cleared.get("verified_points"));
  assertNull(cleared.get("simulation_state"));
  assertNull(cleared.get("simulation_equity_fen"));
  var clearedWeek = read(OWNER).path("weekly").get(0);
  assertTrue(clearedWeek.path("verifiedPoints").isNull());
  assertTrue(clearedWeek.path("startEquityFen").isNull());
  assertEquals("UNAVAILABLE", clearedWeek.path("state").asText());
 }

 @Test void unavailableSimulationDegradesWithReasonAndRecoversWithoutResendingMail() throws Exception {
  mvc.perform(postClosing(OWNER, ENABLED_ALL)).andExpect(status().isOk());
  portal.simulationStatus = 503;
  tickAt(NOW, digest);
  assertEquals(1, sink.accepted(), "模拟不可用不阻止其他可用的复盘内容与邮件");
  var degraded = digestRow(OWNER, DAY);
  var degradedBody = (String) degraded.get("body");
  assertTrue(degradedBody.contains("模拟表现暂不可用：模拟数据服务暂不可用。"), degradedBody);
  assertFalse(degradedBody.contains("总资产"));
  assertFalse(degradedBody.contains("0.00%"));
  assertTrue(degradedBody.contains("当日目标已核验 3 个预测点"), "核验摘要不受模拟不可用影响");
  assertEquals("UNAVAILABLE", degraded.get("simulation_state"));
  assertEquals("模拟数据服务暂不可用", degraded.get("simulation_reason"));
  assertNull(degraded.get("simulation_equity_fen"));
  assertNull(degraded.get("simulation_net_flow_fen"));
  var degradedWeek = read(OWNER).path("weekly").get(0);
  assertEquals("UNAVAILABLE", degradedWeek.path("state").asText());
  assertTrue(degradedWeek.path("weekReturnPercent").isNull());
  assertFalse(degradedWeek.path("reason").asText().isBlank());

  portal.simulationStatus = 200;
  tickAt(NOW, digest);
  assertEquals(1, sink.accepted(), "已受理后重跑不重发");
  var recovered = digestRow(OWNER, DAY);
  assertTrue(((String) recovered.get("body")).contains("模拟表现：总资产 1010.00 元"), (String) recovered.get("body"));
  assertEquals("AVAILABLE", recovered.get("simulation_state"));
  assertEquals(101000L, ((Number) recovered.get("simulation_equity_fen")).longValue());
  assertEquals("ACCEPTED", recovered.get("delivery"));

  // 明示状态（如未设置初始资金）必须写明原因，不能用 0 冒充；已记录净值被真实状态覆盖为不可用。
  portal.simulation = "{\"state\":\"NO_INITIAL_CASH\",\"equityFen\":null,\"cashFen\":null,\"marketValueFen\":null,"
      + "\"returnPercent\":null,\"realizedFen\":null,\"netFlowFen\":0,\"reason\":\"尚未设置模拟初始资金\"}";
  tickAt(NOW, digest);
  assertEquals(1, sink.accepted());
  var noCash = digestRow(OWNER, DAY);
  assertTrue(((String) noCash.get("body")).contains("模拟表现暂不可用：尚未设置模拟初始资金。"), (String) noCash.get("body"));
  assertFalse(((String) noCash.get("body")).contains("0.00%"));
  assertEquals("NO_INITIAL_CASH", noCash.get("simulation_state"));
  assertNull(noCash.get("simulation_equity_fen"));
  var noCashWeek = read(OWNER).path("weekly").get(0);
  assertEquals("UNAVAILABLE", noCashWeek.path("state").asText());
  assertTrue(noCashWeek.path("weekReturnPercent").isNull());
 }

 @Test void unavailableVerificationDegradesAndKeepsLastKnownResultOnRerun() throws Exception {
  mvc.perform(postClosing(OWNER, "{\"enabled\":true,\"mail\":true,\"simulation\":false,\"verification\":true}"))
      .andExpect(status().isOk());
  portal.verificationStatus = 503;
  tickAt(NOW, digest);
  assertEquals(1, sink.accepted());
  var degraded = digestRow(OWNER, DAY);
  var body = (String) degraded.get("body");
  assertTrue(body.contains("当日预测核验暂不可用，未纳入本次统计"), body);
  assertFalse(body.contains("已核验"));
  assertEquals("UNAVAILABLE", degraded.get("verification_state"));
  assertNull(degraded.get("verified_points"));
  assertTrue(read(OWNER).path("weekly").get(0).path("verifiedPoints").isNull());

  portal.verificationStatus = 200;
  tickAt(NOW, digest);
  assertTrue(((String) digestRow(OWNER, DAY).get("body")).contains("当日目标已核验 3 个预测点"));
  assertEquals(3, num("SELECT verified_points FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, sink.accepted());

  // 再次不可用时沿用当日已记录的真实结果，避免重跑回退，也不重发邮件。
  portal.verificationStatus = 503;
  tickAt(NOW, digest);
  var kept = digestRow(OWNER, DAY);
  assertTrue(((String) kept.get("body")).contains("当日目标已核验 3 个预测点"), (String) kept.get("body"));
  assertEquals(3, ((Number) kept.get("verified_points")).intValue());
  assertEquals("AVAILABLE", kept.get("verification_state"));
  assertEquals(1, sink.accepted());

  // 没有历史结果的用户遇到不一致响应时降级，不按错误计数写库。
  portal.verificationStatus = 200;
  portal.verification = "{\"count\":3,\"fullCount\":0,\"partialCount\":2,\"unverifiedCount\":1}";
  mvc.perform(postClosing(OTHER, "{\"enabled\":true,\"mail\":false,\"simulation\":false,\"verification\":true}"))
      .andExpect(status().isOk());
  tickAt(NOW, digest);
  var other = digestRow(OTHER, DAY);
  assertTrue(((String) other.get("body")).contains("当日预测核验暂不可用，未纳入本次统计"), (String) other.get("body"));
  assertEquals("UNAVAILABLE", other.get("verification_state"));
  assertNull(other.get("verified_points"));
  assertEquals(0, num("SELECT COUNT(*) FROM closing_digest WHERE owner_id=? AND trade_day=? AND verified_points IS NOT NULL", OTHER.toString(), java.sql.Date.valueOf(DAY)));
 }

 @Test void acceptedUnknownAndRejectedStatesAreTerminalAndUsersAndDaysAreIndependent() throws Exception {
  var recording = new RecordingTransport();
  var d1 = ClosingDigestTestSupport.digest(jdbc, portal, recording, CLOCK);
  recording.result = AlertMailTransport.Result.UNKNOWN;
  d1.save(OWNER, new CloseDigest.Choice(true, true, true, true));
  tickAt(NOW, d1);
  assertEquals(1, recording.calls.get());
  assertEquals("UNKNOWN", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  tickAt(NOW, d1);
  tickAt(NOW, d1);
  assertEquals(1, recording.calls.get(), "投递未知不自动重发");
  assertEquals(0, sink.accepted(), "隔离 SMTP 接收器没有收到任何邮件（由可控传输记录）");

  // 不同用户互不影响：第二个用户正常投递一次。
  recording.result = AlertMailTransport.Result.ACCEPTED;
  d1.save(OTHER, new CloseDigest.Choice(true, true, true, true));
  tickAt(NOW, d1);
  assertEquals(2, recording.calls.get());
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OTHER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals("UNKNOWN", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));

  // 不同交易日互不影响：次日两个用户各投递一次，前一日的 UNKNOWN 行保持原状不再触发。
  var next = ClosingDigestTestSupport.NEXT_DAY;
  portal.checkedAt = next;
  var d2 = ClosingDigestTestSupport.digest(jdbc, portal, recording, ClosingDigestTestSupport.fixed(next));
  tickAt(next, d2);
  assertEquals(4, recording.calls.get());
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf("2026-12-16")));
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OTHER.toString(), java.sql.Date.valueOf("2026-12-16")));
  assertEquals("UNKNOWN", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  tickAt(next, d2);
  assertEquals(4, recording.calls.get(), "次日已受理也不重发");

  // 明确拒绝也是终态，不自动重发。
  portal.checkedAt = NOW;
  var rejected = new RecordingTransport();
  rejected.result = AlertMailTransport.Result.DEFINITE_NOT_ACCEPTED;
  var d3 = ClosingDigestTestSupport.digest(jdbc, portal, rejected, CLOCK);
  d3.save(THIRD, new CloseDigest.Choice(true, true, false, false));
  tickAt(NOW, d3);
  assertEquals(1, rejected.calls.get());
  assertEquals("REJECTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", THIRD.toString(), java.sql.Date.valueOf(DAY)));
  tickAt(NOW, d3);
  assertEquals(1, rejected.calls.get(), "明确拒绝不自动重发");
 }

 @Test void concurrentGenerationForSameUserDaySendsExactlyOnce() throws Exception {
  var blocking = new BlockingTransport();
  var d = ClosingDigestTestSupport.digest(jdbc, portal, blocking, CLOCK);
  d.save(OWNER, new CloseDigest.Choice(true, true, false, false));
  var revision = str("SELECT revision FROM closing_preference WHERE owner_id=?", OWNER.toString());
  var job = new CloseDigest.Job(OWNER.toString(), revision, true, false, false);
  var day = LocalDate.parse(DAY);
  var pool = Executors.newSingleThreadExecutor();
  try {
   var first = pool.submit(() -> d.generate(job, day));
   assertTrue(blocking.entered.await(5, TimeUnit.SECONDS), "首个发送者应已占用投递");
   var second = d.generate(job, day);
   blocking.release.countDown();
   assertEquals("READY", first.get(5, TimeUnit.SECONDS));
   assertEquals("READY", second);
  } finally {
   blocking.release.countDown();
   pool.shutdownNow();
  }
  assertEquals(1, blocking.calls.get(), "并发生成时条件更新只允许一个发送者");
  assertEquals("ACCEPTED", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
  assertEquals(1, num("SELECT COUNT(*) FROM closing_digest WHERE owner_id=? AND trade_day=?", OWNER.toString(), java.sql.Date.valueOf(DAY)));
 }

 @Test void oldPreferenceAndDigestRowsStayCompatibleAndDisabledSavePreservesToggles() throws Exception {
  var revision = UUID.randomUUID().toString();
  jdbc.update("INSERT INTO closing_preference(owner_id,enabled,mail,revision,next_check,last_state) VALUES(?,?,?,?,?,?)",
      OWNER.toString(), true, false, revision, Timestamp.from(NOW), "WAITING");
  jdbc.update("INSERT INTO closing_digest(owner_id,trade_day,body,updated_at,delivery) VALUES(?,?,?,?,?)",
      OWNER.toString(), java.sql.Date.valueOf("2026-12-14"), "旧版复盘正文", Timestamp.from(NOW), "ACCEPTED");
  var oldSettings = read(OWNER).path("settings");
  assertEquals(true, oldSettings.path("enabled").asBoolean());
  assertEquals(false, oldSettings.path("mail").asBoolean());
  assertEquals(false, oldSettings.path("simulation").asBoolean(), "旧偏好迁移默认 simulation=false");
  assertEquals(true, oldSettings.path("verification").asBoolean(), "旧偏好迁移默认 verification=true");
  var oldWeekBefore = read(OWNER).path("weekly").get(0);
  assertEquals("2026-12-14", oldWeekBefore.path("weekStart").asText());
  assertEquals(1, oldWeekBefore.path("days").asInt());
  assertTrue(oldWeekBefore.path("alerts").isNull());
  assertTrue(oldWeekBefore.path("verifiedPoints").isNull());
  assertTrue(oldWeekBefore.path("startEquityFen").isNull());
  assertEquals("UNAVAILABLE", oldWeekBefore.path("state").asText());

  // 旧偏好（verification 默认 true、simulation 默认 false）重跑：核验进入正文，模拟不进入。
  tickAt(NOW, digest);
  assertEquals(1, portal.predictionCalls.get());
  assertEquals(0, portal.simulationCalls.get());
  var refreshed = digestRow(OWNER, DAY);
  var body = (String) refreshed.get("body");
  assertTrue(body.contains("当日目标已核验 3 个预测点"), body);
  assertFalse(body.contains("模拟"), body);
  assertEquals(3, ((Number) refreshed.get("verified_points")).intValue());
  assertNull(refreshed.get("simulation_state"));
  var oldWeekAfter = read(OWNER).path("weekly").get(0);
  assertEquals(2, oldWeekAfter.path("days").asInt());
  assertEquals(3, oldWeekAfter.path("verifiedPoints").asInt());
  assertEquals("2026-12-15", oldWeekAfter.path("lastDay").asText());
  assertEquals("UNAVAILABLE", oldWeekAfter.path("state").asText(), "旧行没有模拟净值，不补造");

  // enabled=false 时可不传 simulation/verification，未传则保留已保存选择。
  mvc.perform(postClosing(OWNER, "{\"enabled\":false,\"mail\":false}")).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.settings.enabled").value(false))
      .andExpect(jsonPath("$.data.settings.mail").value(false))
      .andExpect(jsonPath("$.data.settings.simulation").value(false))
      .andExpect(jsonPath("$.data.settings.verification").value(true))
      .andExpect(jsonPath("$.data.settings.state").value("OFF"));
  mvc.perform(postClosing(OWNER, "{\"enabled\":false,\"mail\":false,\"simulation\":true,\"verification\":false}")).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.settings.simulation").value(true))
      .andExpect(jsonPath("$.data.settings.verification").value(false));
  mvc.perform(postClosing(OWNER, "{\"enabled\":false,\"mail\":false}")).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.settings.simulation").value(true))
      .andExpect(jsonPath("$.data.settings.verification").value(false));
  assertEquals("OFF", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OWNER.toString()));
 }

 @Test void firstReadDefaultsAndMailRequiresVerifiedEmailAndReadyTransport() throws Exception {
  var initial = read(OWNER);
  assertEquals(false, initial.path("settings").path("enabled").asBoolean());
  assertEquals(false, initial.path("settings").path("mail").asBoolean());
  assertEquals(false, initial.path("settings").path("simulation").asBoolean());
  assertEquals(true, initial.path("settings").path("verification").asBoolean());
  assertEquals("OFF", initial.path("settings").path("state").asText());
  assertTrue(initial.path("items").isEmpty());
  assertTrue(initial.path("weekly").isEmpty());

  for (var invalid : List.of("{}", "{\"enabled\":true,\"mail\":false}", "{\"enabled\":true,\"mail\":true}",
      "{\"enabled\":false,\"mail\":true,\"simulation\":false,\"verification\":true}",
      "{\"enabled\":true,\"mail\":false,\"simulation\":\"true\",\"verification\":true}",
      "{\"enabled\":true,\"mail\":false,\"simulation\":true,\"verification\":true,\"extra\":1}")) {
   mvc.perform(postClosing(OWNER, invalid)).andExpect(status().isBadRequest())
       .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  }
  assertEquals(0, num("SELECT COUNT(*) FROM closing_preference WHERE owner_id=?", OWNER.toString()));

  // mail=false 不要求邮箱可用。
  portal.emailVerified = false;
  mvc.perform(postClosing(OWNER, "{\"enabled\":true,\"mail\":false,\"simulation\":true,\"verification\":true}"))
      .andExpect(status().isOk());
  // mail=true 要求邮箱已验证且邮件服务就绪。
  mvc.perform(postClosing(OWNER, "{\"enabled\":true,\"mail\":true,\"simulation\":false,\"verification\":true}"))
      .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  portal.emailVerified = true;

  // 未配置邮件服务时不发送，状态记为 NO_MAIL，正文仍生成。
  var noMail = new NoMailTransport();
  var d = ClosingDigestTestSupport.digest(jdbc, portal, noMail, CLOCK);
  jdbc.update("INSERT INTO closing_preference(owner_id,enabled,mail,simulation,verification,revision,next_check,last_state) VALUES(?,?,?,?,?,?,?,?)",
      OTHER.toString(), true, true, false, false, UUID.randomUUID().toString(), Timestamp.from(NOW), "WAITING");
  tickAt(NOW, d);
  assertEquals(0, noMail.calls.get());
  assertEquals("NO_MAIL", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OTHER.toString()));
  assertEquals("NONE", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OTHER.toString(), java.sql.Date.valueOf(DAY)));

  // 邮箱随后失效同样不发送。
  jdbc.update("UPDATE closing_digest SET delivery='NONE' WHERE owner_id=?", OTHER.toString());
  portal.emailVerified = false;
  tickAt(NOW, d);
  assertEquals(0, noMail.calls.get());
  assertEquals("NO_MAIL", str("SELECT last_state FROM closing_preference WHERE owner_id=?", OTHER.toString()));
  assertEquals("NONE", str("SELECT delivery FROM closing_digest WHERE owner_id=? AND trade_day=?", OTHER.toString(), java.sql.Date.valueOf(DAY)));
 }

 static final class RecordingTransport implements AlertMailTransport {
  final AtomicInteger calls = new AtomicInteger();
  volatile Result result = Result.ACCEPTED;
  @Override public boolean ready() { return true; }
  @Override public Result send(Command command) { calls.incrementAndGet(); return result; }
 }

 static final class BlockingTransport implements AlertMailTransport {
  final AtomicInteger calls = new AtomicInteger();
  final CountDownLatch entered = new CountDownLatch(1);
  final CountDownLatch release = new CountDownLatch(1);
  @Override public boolean ready() { return true; }
  @Override public Result send(Command command) {
   calls.incrementAndGet();
   entered.countDown();
   try {
    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("release timeout");
   } catch (InterruptedException interrupted) {
    Thread.currentThread().interrupt();
   }
   return Result.ACCEPTED;
  }
 }

 static final class NoMailTransport implements AlertMailTransport {
  final AtomicInteger calls = new AtomicInteger();
  @Override public boolean ready() { return false; }
  @Override public Result send(Command command) { calls.incrementAndGet(); return Result.ACCEPTED; }
 }
}
