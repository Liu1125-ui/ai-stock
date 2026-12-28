package com.aistock.user.alert;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 模拟收盘估值纯计算：现金、移动加权已实现盈亏、持仓市值、收益率、RAW 收盘价换算与溢出保护。 */
class ClosingSimulationValuationTest {
 private static ClosingSimulationValuation.Trade trade(String id, String date, int qty, int price, int fee) {
  return new ClosingSimulationValuation.Trade(id, LocalDate.parse(date), qty, price, fee);
 }

 @Test void buyThenSellMatchesMovingWeightedCostAndCash() {
  var bought = ClosingSimulationValuation.ledger(1_000_000L, List.of(trade("SH600030", "2026-12-14", 100, 1000, 5)));
  assertEquals(899_995L, bought.cashFen());
  assertEquals(0L, bought.realizedFen());
  assertEquals(Map.of("SH600030", 100L), bought.holdings());

  var sold = ClosingSimulationValuation.ledger(1_000_000L, List.of(
      trade("SH600030", "2026-12-14", 100, 1000, 5), trade("SH600030", "2026-12-15", -100, 1100, 5)));
  // 费用计入成本：卖出所得 110000-5，成本 100005，已实现 9990。
  assertEquals(9_990L, sold.realizedFen());
  assertEquals(1_009_990L, sold.cashFen());
  assertTrue(sold.holdings().isEmpty());
 }

 @Test void partialSalesUseMovingAverageCostNotFifo() {
  var ledger = ClosingSimulationValuation.ledger(1_000_000L, List.of(
      trade("SH600030", "2026-12-10", 100, 1000, 0),
      trade("SH600030", "2026-12-10", 100, 2000, 0),
      trade("SH600030", "2026-12-11", -100, 1500, 0),
      trade("SH600030", "2026-12-14", -100, 1600, 0)));
  // 第一次卖出：removed=(300000*100+100)/200=150000，盈亏 0；第二次移除剩余成本 150000，盈亏 10000。
  assertEquals(10_000L, ledger.realizedFen());
  assertEquals(1_010_000L, ledger.cashFen());
  assertTrue(ledger.holdings().isEmpty());
 }

 @Test void holdingsKeepOnlyOpenPositionsAndMultipleInstrumentsSumRealized() {
  var ledger = ClosingSimulationValuation.ledger(1_000_000L, List.of(
      trade("SH600030", "2026-12-14", 100, 1000, 0),
      trade("SZ000001", "2026-12-14", 200, 500, 0),
      trade("SZ000001", "2026-12-15", -100, 600, 0)));
  assertEquals(10_000L, ledger.realizedFen());
  assertEquals(Map.of("SH600030", 100L, "SZ000001", 100L), ledger.holdings());
  assertEquals(1_000_000L - 100_000 - 100_000 + 60_000, ledger.cashFen());
 }

 @Test void marketValueNeedsEveryHoldingCloseAndDetectsOverflow() {
  var ledger = ClosingSimulationValuation.ledger(1_000_000L, List.of(
      trade("SH600030", "2026-12-14", 100, 1000, 0), trade("SZ000001", "2026-12-14", 200, 500, 0)));
  assertEquals(100 * 1050L + 200 * 520L,
      ClosingSimulationValuation.marketValue(ledger, Map.of("SH600030", 1050L, "SZ000001", 520L)));
  assertThrows(IllegalArgumentException.class,
      () -> ClosingSimulationValuation.marketValue(ledger, Map.of("SH600030", 1050L)));
  assertThrows(IllegalArgumentException.class,
      () -> ClosingSimulationValuation.marketValue(ledger, Map.of("SH600030", 1050L, "SZ000001", 0L)));
  var huge = ClosingSimulationValuation.ledger(1_000_000L, List.of(trade("SH600030", "2026-12-14", Integer.MAX_VALUE, 1000, 0)));
  assertThrows(ArithmeticException.class, () -> ClosingSimulationValuation.marketValue(huge, Map.of("SH600030", 5_000_000_000L)));
 }

 @Test void amountOverflowIsRejectedInsteadOfWrapping() {
  var huge = List.of(
      trade("SH600030", "2026-12-10", Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
      trade("SH600030", "2026-12-10", Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
      trade("SH600030", "2026-12-10", Integer.MAX_VALUE, Integer.MAX_VALUE, 0));
  assertThrows(ArithmeticException.class, () -> ClosingSimulationValuation.ledger(1_000_000L, huge));
 }

 @Test void returnPercentUsesTotalEquityOverInitialCash() {
  assertEquals(1.0, ClosingSimulationValuation.returnPercent(100_000L, 101_000L), 1e-9);
  assertEquals(-10.0, ClosingSimulationValuation.returnPercent(100_000L, 90_000L), 1e-9);
  assertEquals(0.0, ClosingSimulationValuation.returnPercent(100_000L, 100_000L), 1e-9);
  assertNull(ClosingSimulationValuation.returnPercent(0L, 100L));
  assertNull(ClosingSimulationValuation.returnPercent(-1L, 100L));
 }

 @Test void rawCloseConvertsYuanToFenWithHalfUpAndRejectsInvalid() {
  assertEquals(1050L, ClosingSimulationValuation.closeFen("10.5"));
  assertEquals(1050L, ClosingSimulationValuation.closeFen(" 10.50 "));
  assertEquals(1001L, ClosingSimulationValuation.closeFen("10.005"));
  assertEquals(1L, ClosingSimulationValuation.closeFen("0.005"));
  assertEquals(123456789L, ClosingSimulationValuation.closeFen("1234567.89"));
  assertNull(ClosingSimulationValuation.closeFen("0"));
  assertNull(ClosingSimulationValuation.closeFen("0.00"));
  assertNull(ClosingSimulationValuation.closeFen("-1.00"));
  assertNull(ClosingSimulationValuation.closeFen("10.1234567"));
  assertNull(ClosingSimulationValuation.closeFen("abc"));
  assertNull(ClosingSimulationValuation.closeFen(""));
  assertNull(ClosingSimulationValuation.closeFen(null));
  assertNull(ClosingSimulationValuation.closeFen("1234567890123"));
 }
}
