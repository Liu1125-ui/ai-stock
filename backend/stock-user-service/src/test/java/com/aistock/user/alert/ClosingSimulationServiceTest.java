package com.aistock.user.alert;

import com.aistock.user.alert.ClosingSimulationService.Account;
import com.aistock.user.alert.ClosingSimulationService.RawClose;
import com.aistock.user.alert.ClosingSimulationService.Snapshot;
import com.aistock.user.alert.ClosingSimulationValuation.Trade;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 内部 closing-simulation 服务状态机与降级：不写 0 冒充不可用数据。 */
class ClosingSimulationServiceTest {
 private static final String OWNER = "11111111-1111-1111-1111-111111111111";
 private static final LocalDate DAY = LocalDate.parse("2026-12-15");

 static final class FakeSource implements ClosingSimulationService.Source {
  Optional<Account> account = Optional.of(new Account(1_000_000L));
  List<Trade> trades = List.of();
  Map<String, RawClose> closes = new LinkedHashMap<>();
  final List<String> closeRequests = new ArrayList<>();
  boolean tradesQueried;
  @Override public Optional<Account> account(String owner) { return account; }
  @Override public List<Trade> effectiveTrades(String owner, LocalDate day) { tradesQueried = true; return trades; }
  @Override public RawClose close(String instrumentId, LocalDate day) {
   closeRequests.add(instrumentId);
   return closes.getOrDefault(instrumentId, new RawClose(false, null, instrumentId + " 当日 RAW 收盘价尚未发布"));
  }
 }

 private static Trade trade(String id, String date, int qty, int price, int fee) {
  return new Trade(id, LocalDate.parse(date), qty, price, fee);
 }

 @Test void noAccountAndNoInitialCashAreDistinctWithoutMarketCalls() {
  var source = new FakeSource();
  source.account = Optional.empty();
  var service = new ClosingSimulationService(source);
  var none = service.snapshot(OWNER, DAY);
  assertEquals("NO_ACCOUNT", none.state());
  assertNull(none.equityFen()); assertNull(none.cashFen()); assertNull(none.marketValueFen());
  assertNull(none.returnPercent()); assertNull(none.realizedFen());
  assertEquals(0L, none.netFlowFen());
  assertFalse(none.reason().isBlank());
  assertFalse(source.tradesQueried);
  assertTrue(source.closeRequests.isEmpty());

  source.account = Optional.of(new Account(null));
  var noCash = service.snapshot(OWNER, DAY);
  assertEquals("NO_INITIAL_CASH", noCash.state());
  assertNull(noCash.equityFen()); assertNull(noCash.cashFen()); assertNull(noCash.realizedFen());
  assertEquals(0L, noCash.netFlowFen());
  assertTrue(noCash.reason().contains("初始资金"));
  assertFalse(source.tradesQueried);
  assertTrue(source.closeRequests.isEmpty());
 }

 @Test void noTradesIsAnAvailableAllCashAccountOfInitialValue() {
  var source = new FakeSource();
  var snapshot = new ClosingSimulationService(source).snapshot(OWNER, DAY);
  assertEquals("AVAILABLE", snapshot.state());
  assertEquals(1_000_000L, snapshot.equityFen());
  assertEquals(1_000_000L, snapshot.cashFen());
  assertEquals(0L, snapshot.marketValueFen());
  assertEquals(0L, snapshot.realizedFen());
  assertEquals(0.0, snapshot.returnPercent(), 1e-9);
  assertEquals(0L, snapshot.netFlowFen());
  assertEquals("", snapshot.reason());
  assertTrue(source.closeRequests.isEmpty());
 }

 @Test void availableValuationUsesOnlyOpenHoldingsAndReturnsTotalPerformance() {
  var source = new FakeSource();
  source.trades = List.of(
      trade("SH600030", "2026-12-14", 100, 1000, 5),
      trade("SZ000001", "2026-12-14", 200, 2000, 10),
      trade("SH600030", "2026-12-15", -100, 1100, 5));
  source.closes.put("SZ000001", new RawClose(true, 2100L, ""));
  var snapshot = new ClosingSimulationService(source).snapshot(OWNER, DAY);
  assertEquals("AVAILABLE", snapshot.state());
  assertEquals(List.of("SZ000001"), source.closeRequests, "已清仓股票不请求当日收盘价");
  assertEquals(609_980L, snapshot.cashFen());
  assertEquals(420_000L, snapshot.marketValueFen());
  assertEquals(1_029_980L, snapshot.equityFen());
  assertEquals(9_990L, snapshot.realizedFen());
  assertEquals(2.998, snapshot.returnPercent(), 1e-9);
  assertEquals(0L, snapshot.netFlowFen());
  assertEquals("", snapshot.reason());
 }

 @Test void missingCloseDegradesToIncompleteWithReasonButKeepsKnownCashAndRealized() {
  var source = new FakeSource();
  source.trades = List.of(trade("SH600030", "2026-12-14", 100, 1000, 5));
  var snapshot = new ClosingSimulationService(source).snapshot(OWNER, DAY);
  assertEquals("INCOMPLETE", snapshot.state());
  assertNull(snapshot.equityFen());
  assertNull(snapshot.marketValueFen());
  assertNull(snapshot.returnPercent());
  assertEquals(899_995L, snapshot.cashFen(), "现金由有效流水可确定");
  assertEquals(0L, snapshot.realizedFen());
  assertEquals(0L, snapshot.netFlowFen());
  assertTrue(snapshot.reason().contains("SH600030"), snapshot.reason());
 }

 @Test void unavailableOrInvalidCloseDegradesWithoutFabricatingZero() {
  var source = new FakeSource();
  source.trades = List.of(trade("SH600030", "2026-12-14", 100, 1000, 0));
  source.closes.put("SH600030", new RawClose(false, null, "模拟行情暂不可用"));
  var unavailable = new ClosingSimulationService(source).snapshot(OWNER, DAY);
  assertEquals("INCOMPLETE", unavailable.state());
  assertNull(unavailable.equityFen());
  assertEquals("模拟行情暂不可用", unavailable.reason());

  source.closes.put("SH600030", new RawClose(true, 0L, ""));
  var invalid = new ClosingSimulationService(source).snapshot(OWNER, DAY);
  assertEquals("INCOMPLETE", invalid.state());
  assertNull(invalid.equityFen());
  assertFalse(invalid.reason().isBlank());
 }

 @Test void lossIsReportedAsNegativeReturn() {
  var source = new FakeSource();
  source.account = Optional.of(new Account(100_000L));
  source.trades = List.of(trade("SH600030", "2026-12-14", 100, 1000, 0));
  source.closes.put("SH600030", new RawClose(true, 900L, ""));
  var snapshot = new ClosingSimulationService(source).snapshot(OWNER, DAY);
  assertEquals("AVAILABLE", snapshot.state());
  assertEquals(90_000L, snapshot.equityFen());
  assertEquals(-10.0, snapshot.returnPercent(), 1e-9);
  assertEquals(0L, snapshot.realizedFen());
 }
}
