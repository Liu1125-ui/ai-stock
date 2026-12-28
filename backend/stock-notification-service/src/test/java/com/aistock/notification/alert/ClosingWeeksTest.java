package com.aistock.notification.alert;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 35 每周总结：分组、周一至周五边界、缺日不补造、周收益公式与不足/缺失原因。 */
class ClosingWeeksTest {
 private static ClosingWeeks.DayRow day(String date, Integer covered, Integer total, Integer alerts,
     Integer verifiedPoints, Integer verifiedFull, Integer verifiedPartial, Long equityFen, Long netFlowFen) {
  return new ClosingWeeks.DayRow(LocalDate.parse(date), covered, total, alerts, verifiedPoints, verifiedFull, verifiedPartial, equityFen, netFlowFen);
 }
 private static ClosingWeeks.DayRow equity(String date, long equityFen) {
  return day(date, 2, 2, 0, 3, 1, 2, equityFen, 0L);
 }

 @Test void groupsMondayToFridayWeeksAndSkipsWeekendRows() {
  var weeks = ClosingWeeks.weekly(List.of(
      day("2026-12-12", 2, 2, 9, 9, 9, 9, 999L, 0L), // Saturday: not a trading week row
      equity("2026-12-15", 101000), equity("2026-12-14", 100000), equity("2026-12-11", 99000)));
  assertEquals(2, weeks.size());
  assertEquals("2026-12-14", weeks.get(0).weekStart());
  assertEquals("2026-12-18", weeks.get(0).weekEnd());
  assertEquals(2, weeks.get(0).days());
  assertEquals("2026-12-15", weeks.get(0).lastDay());
  assertEquals("2026-12-07", weeks.get(1).weekStart());
  assertEquals("2026-12-11", weeks.get(1).weekEnd());
  assertEquals(1, weeks.get(1).days());
  assertEquals("2026-12-11", weeks.get(1).lastDay());
 }

 @Test void weekReturnUsesEquityAndFlowFormulaNotSumOfDailyReturns() {
  // 周一 100000 -> 周二 110000 (+10%) -> 周四 121000 (+10%)；日收益相加为 20%，公式为 (121000-100000)/100000=21%。
  var week = ClosingWeeks.weekly(List.of(
      equity("2026-12-07", 100000), equity("2026-12-08", 110000), equity("2026-12-10", 121000))).get(0);
  assertEquals(3, week.days());
  assertEquals("2026-12-10", week.lastDay());
  assertEquals(100000L, week.startEquityFen());
  assertEquals(121000L, week.endEquityFen());
  assertEquals(0L, week.netFlowFen());
  assertEquals(21.0, week.weekReturnPercent(), 1e-9);
  assertEquals(ClosingWeeks.STATE_AVAILABLE, week.state());
  assertEquals("", week.reason());
  // 对照：直接累加两日收益率会得到 20%，与公式结果不同。
  double summedDailyReturns = (110000.0 / 100000 - 1) * 100 + (121000.0 / 110000 - 1) * 100;
  assertEquals(20.0, summedDailyReturns, 1e-9);
  assertNotEquals(summedDailyReturns, week.weekReturnPercent(), 1e-9);
 }

 @Test void netFlowCountsDaysAfterFirstThroughLastOnly() {
  // 首日净现金流不计入；末日计入；缺日不补。 (106000-100000-6000)/100000*100 = 0。
  var week = ClosingWeeks.weekly(List.of(
      day("2026-12-07", 1, 1, 0, 1, 1, 0, 100000L, 777L),
      day("2026-12-08", 1, 1, 0, 1, 1, 0, 110000L, 5000L),
      day("2026-12-10", 1, 1, 0, 1, 1, 0, 106000L, 1000L))).get(0);
  assertEquals(6000L, week.netFlowFen());
  assertEquals(0.0, week.weekReturnPercent(), 1e-9);
  assertEquals(ClosingWeeks.STATE_AVAILABLE, week.state());
 }

 @Test void fewerThanTwoEquityDaysOrZeroStartYieldNullWithReason() {
  var one = ClosingWeeks.weekly(List.of(day("2026-12-08", 2, 2, 1, 3, 1, 2, 100000L, 0L))).get(0);
  assertEquals(ClosingWeeks.STATE_INSUFFICIENT_DATA, one.state());
  assertNull(one.weekReturnPercent());
  assertEquals(100000L, one.startEquityFen());
  assertEquals(100000L, one.endEquityFen());
  assertEquals(0L, one.netFlowFen());
  assertTrue(one.reason().contains("不足两个交易日"));

  var none = ClosingWeeks.weekly(List.of(day("2026-12-08", 2, 2, 1, 3, 1, 2, null, null))).get(0);
  assertEquals(ClosingWeeks.STATE_UNAVAILABLE, none.state());
  assertNull(none.weekReturnPercent());
  assertNull(none.startEquityFen());
  assertNull(none.endEquityFen());
  assertNull(none.netFlowFen());
  assertTrue(none.reason().contains("无模拟净值"));

  var zero = ClosingWeeks.weekly(List.of(equity("2026-12-07", 0L), equity("2026-12-08", 5000L))).get(0);
  assertEquals(ClosingWeeks.STATE_UNAVAILABLE, zero.state());
  assertNull(zero.weekReturnPercent());
  assertEquals(0L, zero.startEquityFen());
  assertEquals(5000L, zero.endEquityFen());
  assertTrue(zero.reason().contains("为 0"));
 }

 @Test void missingCountsStayNullAndAreNeverFabricatedAsZero() {
  var week = ClosingWeeks.weekly(List.of(
      day("2026-12-08", 2, 2, 3, 4, 2, 1, null, null),
      day("2026-12-09", null, null, 4, 5, 3, 2, null, null))).get(0);
  assertEquals(2, week.days());
  assertEquals(7, week.alerts());
  assertEquals(9, week.verifiedPoints());
  assertEquals(5, week.verifiedFull());
  assertEquals(3, week.verifiedPartial());
  assertEquals("2026-12-09", week.lastDay());
  assertNull(week.lastDayCovered());
  assertNull(week.lastDayTotal());
  var allNull = ClosingWeeks.weekly(List.of(day("2026-12-08", null, null, null, null, null, null, null, null))).get(0);
  assertNull(allNull.alerts());
  assertNull(allNull.verifiedPoints());
  assertNull(allNull.verifiedFull());
  assertNull(allNull.verifiedPartial());
 }

 @Test void limitsToEightMostRecentWeeksNewestFirst() {
  var rows = new ArrayList<ClosingWeeks.DayRow>();
  for (int i = 0; i < 10; i++) rows.add(equity(LocalDate.parse("2026-12-14").minusWeeks(i).toString(), 100000L + i));
  var weeks = ClosingWeeks.weekly(rows);
  assertEquals(ClosingWeeks.MAX_WEEKS, weeks.size());
  assertEquals("2026-12-14", weeks.get(0).weekStart());
  assertEquals("2026-12-07", weeks.get(1).weekStart());
  assertEquals("2026-10-26", weeks.get(7).weekStart());
  assertTrue(weeks.stream().noneMatch(week -> week.weekStart().equals("2026-10-19") || week.weekStart().equals("2026-10-12")));
 }

 @Test void onlyWeekdaysInsideMondayToFridayAreUsed() {
  var weeks = ClosingWeeks.weekly(List.of(day("2026-12-13", 2, 2, 1, 1, 1, 0, 100L, 0L), // Sunday
      day("2026-12-12", 2, 2, 1, 1, 1, 0, 100L, 0L))); // Saturday
  assertTrue(weeks.isEmpty());
 }
 @Test void newYearWeekIncludesTransfersEvenWhenMidweekQuoteIsMissing() {
  var weeks = ClosingWeeks.weekly(List.of(equity("2026-12-28",10000),
      day("2026-12-30",1,2,0,0,0,0,null,5000L),
      equity("2026-12-31",15100),equity("2027-01-04",15000)));
  assertEquals(2,weeks.size());
  assertEquals(3,weeks.get(1).days());
  assertEquals(5000L,weeks.get(1).netFlowFen());
  assertEquals(1.0,weeks.get(1).weekReturnPercent());
  assertNull(weeks.get(0).weekReturnPercent());
 }
 @Test void unknownFlowCannotBeReportedAsProfit() {
  var week = ClosingWeeks.weekly(List.of(equity("2026-12-28",10000),
      day("2026-12-31",1,1,0,0,0,0,15000L,null))).get(0);
  assertNull(week.netFlowFen());
  assertNull(week.weekReturnPercent());
  assertEquals(ClosingWeeks.STATE_INSUFFICIENT_DATA, week.state());
 }
}
