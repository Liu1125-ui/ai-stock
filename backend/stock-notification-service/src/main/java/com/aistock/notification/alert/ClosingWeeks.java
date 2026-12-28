package com.aistock.notification.alert;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;

/**
 * 每周总结聚合（G 批 35）：按沪深交易周周一至周五分组，只使用实际存在的收盘复盘行，
 * 节假日/未生成日期不补造。周收益按周内最早与最晚模拟净值和净现金流计算，不累加日收益。
 */
public final class ClosingWeeks {
 public static final int MAX_WEEKS = 8;
 public static final String STATE_AVAILABLE = "AVAILABLE";
 public static final String STATE_INSUFFICIENT_DATA = "INSUFFICIENT_DATA";
 public static final String STATE_UNAVAILABLE = "UNAVAILABLE";
 private ClosingWeeks() {}
 public record DayRow(LocalDate day, Integer covered, Integer total, Integer alerts, Integer verifiedPoints,
       Integer verifiedFull, Integer verifiedPartial, Long equityFen, Long netFlowFen) {}
 public record Week(String weekStart, String weekEnd, int days, Integer alerts, Integer verifiedPoints,
       Integer verifiedFull, Integer verifiedPartial, String lastDay, Integer lastDayCovered, Integer lastDayTotal,
       Long startEquityFen, Long endEquityFen, Long netFlowFen, Double weekReturnPercent, String state, String reason) {}
 public static List<Week> weekly(List<DayRow> rows) {
  return weekly(rows, MAX_WEEKS);
 }
 public static List<Week> weekly(List<DayRow> rows, int limit) {
  if (rows == null || rows.isEmpty() || limit <= 0) return List.of();
  var byWeek = new LinkedHashMap<LocalDate, List<DayRow>>();
  rows.stream()
      .filter(row -> row != null && row.day() != null && row.day().getDayOfWeek().getValue() <= DayOfWeek.FRIDAY.getValue())
      .sorted(Comparator.comparing(DayRow::day).reversed())
      .forEach(row -> byWeek.computeIfAbsent(weekStart(row.day()), key -> new ArrayList<>()).add(row));
  var weeks = new ArrayList<Week>();
  for (var entry : byWeek.entrySet()) {
   if (weeks.size() >= limit) break;
   weeks.add(summarize(entry.getKey(), entry.getValue()));
  }
  return List.copyOf(weeks);
 }
 public static LocalDate weekStart(LocalDate day) {
  return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
 }
 /** (endEquityFen - startEquityFen - netFlowFen) / startEquityFen * 100，四舍五入到 6 位小数。 */
 public static Double weekReturnPercent(long startEquityFen, long endEquityFen, long netFlowFen) {
  return BigDecimal.valueOf(endEquityFen).subtract(BigDecimal.valueOf(startEquityFen)).subtract(BigDecimal.valueOf(netFlowFen))
      .multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(startEquityFen), 6, RoundingMode.HALF_UP).doubleValue();
 }
 private static Week summarize(LocalDate start, List<DayRow> rows) {
  var last = rows.get(0);
  var equityDays = rows.stream().filter(row -> row.equityFen() != null).sorted(Comparator.comparing(DayRow::day)).toList();
  Long startEquity = null, endEquity = null, netFlow = null;
  Double weekReturn = null;
  String state, reason;
  if (equityDays.isEmpty()) {
   state = STATE_UNAVAILABLE;
   reason = "周内无模拟净值数据，未开启模拟表现或数据不可用";
  } else if (equityDays.size() == 1) {
   state = STATE_INSUFFICIENT_DATA;
   reason = "周内模拟净值不足两个交易日，无法计算周收益";
   startEquity = equityDays.get(0).equityFen();
   endEquity = startEquity;
   netFlow = 0L;
  } else {
   var first = equityDays.get(0);
   var end = equityDays.get(equityDays.size() - 1);
   startEquity = first.equityFen();
   endEquity = end.equityFen();
   long flow = 0L;
   boolean complete = true;
   for (var row : rows) {
    if (!row.day().isAfter(first.day()) || row.day().isAfter(end.day())) continue;
    if (row.netFlowFen() == null) {
     complete = false;
     break;
    }
    flow = Math.addExact(flow, row.netFlowFen());
   }
   netFlow = complete ? flow : null;
   if (!complete) {
    state = STATE_INSUFFICIENT_DATA;
    reason = "周内资金流水不完整，暂不计算周收益";
   } else if (startEquity <= 0) {
    state = STATE_UNAVAILABLE;
    reason = startEquity == 0 ? "起始模拟净值为 0，无法计算周收益" : "起始模拟净值无效，无法计算周收益";
   } else {
    weekReturn = weekReturnPercent(startEquity, endEquity, flow);
    state = STATE_AVAILABLE;
    reason = "";
   }
  }
  return new Week(start.toString(), start.plusDays(4).toString(), rows.size(),
      sum(rows, DayRow::alerts), sum(rows, DayRow::verifiedPoints), sum(rows, DayRow::verifiedFull), sum(rows, DayRow::verifiedPartial),
      last.day().toString(), last.covered(), last.total(),
      startEquity, endEquity, netFlow, weekReturn, state, reason);
 }
 /** 周内合计：只累加实际记录到的值；整周都未记录时返回 null（不写 0 冒充）。 */
 private static Integer sum(List<DayRow> rows, Function<DayRow, Integer> field) {
  Integer total = null;
  for (var row : rows) {
   var value = field.apply(row);
   if (value != null) total = total == null ? value : Math.addExact(total, value);
  }
  return total;
 }
}
