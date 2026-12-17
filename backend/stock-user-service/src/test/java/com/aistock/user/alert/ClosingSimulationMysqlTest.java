package com.aistock.user.alert;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.ApiResponse;
import com.aistock.user.account.UserRepository;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.RawDailyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 用户库真实 MySQL 集成：closing-simulation 只读本人有效流水/初始资金/当日 RAW 收盘价，不写库。
 * 需要隔离测试库 AUTH_TEST_DB_URL/PASSWORD（见 scripts/start-auth-test-db.ps1）。
 */
@Tag("mysql")
class ClosingSimulationMysqlTest {
 private static final String DAY = "2026-12-15";
 private static final String TOKEN = "fixture-token";
 private AuthDatabaseFixture db;
 private RawDailyClient raw;
 private UUID owner;
 private MockMvc mvc;

 @BeforeEach void setup() {
  db = new AuthDatabaseFixture();
  owner = UUID.randomUUID();
  new UserRepository(db.jdbc()).insertVerifiedOrdinaryUser(owner, "fixture@example.com", "opaque-test-hash", "测试用户", db.clock().instant());
  raw = mock(RawDailyClient.class);
  var service = new ClosingSimulationService(new JdbcClosingSimulationSource(db.jdbc(), raw, TOKEN));
  mvc = MockMvcBuilders.standaloneSetup(new ClosingSimulation(service))
      .setControllerAdvice(new ApiExceptionHandler())
      .addFilters(new AlertAccountTokenFilter(TOKEN, new ObjectMapper().findAndRegisterModules()))
      .build();
 }

 private void account(Long initialCashFen) {
  db.jdbc().update("INSERT INTO simulation_account(user_id,initial_cash_fen,revision,created_at,updated_at) VALUES(?,?,0,CURRENT_TIMESTAMP(3),CURRENT_TIMESTAMP(3))",
      owner.toString(), initialCashFen);
 }

 private void trade(int seq, String instrument, String date, int qty, int priceFen, int feeFen) {
  db.jdbc().update("INSERT INTO simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note) VALUES(?,?,?,?,?,?,?,?,'')",
      owner.toString(), seq, UUID.randomUUID().toString(), instrument, java.sql.Date.valueOf(date), qty, priceFen, feeFen);
 }

 private void voidTrade(int seq) {
  db.jdbc().update("INSERT INTO simulation_trade_void(user_id,seq_no,request_id,created_at) VALUES(?,?,?,CURRENT_TIMESTAMP(3))",
      owner.toString(), seq, UUID.randomUUID().toString());
 }

 private void rawBar(String instrument, String state, RawDailyClient.Bar... bars) {
  when(raw.rawDaily(eq(instrument), eq(DAY), eq(DAY), eq(TOKEN)))
      .thenReturn(ApiResponse.success(new RawDailyClient.RawDaily(instrument, state, "v1", List.of(bars)), "trace"));
 }

 private String url() { return "/internal/v1/users/" + owner + "/closing-simulation?day=" + DAY; }

 private int count(String table) {
  return db.jdbc().queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?", Integer.class, owner.toString());
 }

 @Test void noAccountAndNoInitialCashAreReportedWithoutTouchingRaw() throws Exception {
  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("NO_ACCOUNT"))
      .andExpect(jsonPath("$.data.equityFen").doesNotExist())
      .andExpect(jsonPath("$.data.netFlowFen").value(0));
  account(null);
  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("NO_INITIAL_CASH"))
      .andExpect(jsonPath("$.data.equityFen").doesNotExist());
  verifyNoInteractions(raw);
 }

 @Test void valuesEffectiveTradesAndRawCloseWithoutWritingToDatabase() throws Exception {
  account(1_000_000L);
  trade(1, "SH600030", "2026-12-14", 100, 1000, 5);
  trade(2, "SZ000001", "2026-12-14", 200, 2000, 10);
  trade(3, "SH600030", "2026-12-15", -100, 1100, 5);
  // 第 4 笔已作废、第 5 笔在评估日之后：都不参与当日估值。
  trade(4, "SZ000001", "2026-12-15", 100, 2100, 5);
  voidTrade(4);
  trade(5, "SZ000001", "2026-12-16", 100, 1500, 5);
  rawBar("SZ000001", "AVAILABLE", new RawDailyClient.Bar(DAY, "20.5", "21.5", "20", "21", 1));
  var accountBefore = count("simulation_account");
  var tradesBefore = count("simulation_trade");
  var voidsBefore = count("simulation_trade_void");

  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(header().string("Cache-Control", "no-store"))
      .andExpect(jsonPath("$.data.state").value("AVAILABLE"))
      .andExpect(jsonPath("$.data.cashFen").value(609980))
      .andExpect(jsonPath("$.data.marketValueFen").value(420000))
      .andExpect(jsonPath("$.data.equityFen").value(1029980))
      .andExpect(jsonPath("$.data.realizedFen").value(9990))
      .andExpect(jsonPath("$.data.returnPercent").value(2.998))
      .andExpect(jsonPath("$.data.netFlowFen").value(0))
      .andExpect(jsonPath("$.data.reason").value(""));

  verify(raw, times(1)).rawDaily("SZ000001", DAY, DAY, TOKEN);
  verify(raw, never()).rawDaily(eq("SH600030"), anyString(), anyString(), anyString());
  verify(raw, never()).rawDaily(eq("SZ000001"), eq("2026-12-16"), anyString(), anyString());
  assertEquals(accountBefore, count("simulation_account"));
  assertEquals(tradesBefore, count("simulation_trade"));
  assertEquals(voidsBefore, count("simulation_trade_void"));
 }

 @Test void suspendedOrMissingOrFailedRawDegradesToIncomplete() throws Exception {
  account(1_000_000L);
  trade(1, "SH600030", "2026-12-14", 100, 1000, 5);
  rawBar("SH600030", "EMPTY");
  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("INCOMPLETE"))
      .andExpect(jsonPath("$.data.equityFen").doesNotExist())
      .andExpect(jsonPath("$.data.cashFen").value(899995))
      .andExpect(jsonPath("$.data.realizedFen").value(0))
      .andExpect(jsonPath("$.data.netFlowFen").value(0))
      .andExpect(jsonPath("$.data.reason").value(org.hamcrest.Matchers.containsString("SH600030")));

  rawBar("SH600030", "AVAILABLE", new RawDailyClient.Bar(DAY, "10", "10.5", "9.5", "10.25", 0));
  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("INCOMPLETE"))
      .andExpect(jsonPath("$.data.reason").value(org.hamcrest.Matchers.containsString("停牌")));

  rawBar("SH600030", "AVAILABLE", new RawDailyClient.Bar(DAY, "10", "10.5", "9.5", "10.25", 1));
  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("AVAILABLE"))
      .andExpect(jsonPath("$.data.marketValueFen").value(102500))
      .andExpect(jsonPath("$.data.equityFen").value(1002495));

  when(raw.rawDaily(eq("SH600030"), eq(DAY), eq(DAY), eq(TOKEN))).thenThrow(new RuntimeException("market down"));
  mvc.perform(get(url()).header("X-Service-Token", TOKEN)).andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("INCOMPLETE"))
      .andExpect(jsonPath("$.data.equityFen").doesNotExist())
      .andExpect(jsonPath("$.data.reason").value(org.hamcrest.Matchers.containsString("模拟行情暂不可用")));
 }
}
