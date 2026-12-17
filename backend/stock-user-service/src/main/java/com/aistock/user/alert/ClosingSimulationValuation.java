package com.aistock.user.alert;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模拟账户收盘估值纯计算（G 批 34）：仅使用本人有效流水、初始资金、持仓数量与当日 RAW 收盘价。
 * 成本/已实现盈亏沿用前端 {@code book} 的移动加权口径；不访问数据库或网络，不补造缺失行情。
 */
public final class ClosingSimulationValuation {
 private ClosingSimulationValuation() {}
 public record Trade(String instrumentId, LocalDate date, int qty, int priceFen, int feeFen) {}
 public record Ledger(long cashFen, long realizedFen, Map<String, Long> holdings) {}
 private static final class Position {
  long qty;
  BigInteger cost = BigInteger.ZERO;
  BigInteger profit = BigInteger.ZERO;
 }
 /** 按流水顺序计算现金、已实现盈亏与期末持仓（仅保留 qty>0 的持仓）。 */
 static Ledger ledger(long initialCashFen, List<Trade> trades) {
  var positions = new LinkedHashMap<String, Position>();
  var cash = BigInteger.valueOf(initialCashFen);
  for (var trade : trades) {
   var position = positions.computeIfAbsent(trade.instrumentId(), key -> new Position());
   var amount = BigInteger.valueOf(trade.qty()).multiply(BigInteger.valueOf(trade.priceFen()));
   var fee = BigInteger.valueOf(trade.feeFen());
   cash = cash.subtract(amount).subtract(fee);
   checked(cash);
   if (trade.qty() > 0) {
    position.cost = position.cost.add(amount).add(fee);
    checked(position.cost);
   } else {
    if (position.qty <= 0 || position.qty + (long) trade.qty() < 0) throw new ArithmeticException("模拟持仓数量异常");
    var held = BigInteger.valueOf(position.qty);
    // 移动加权成本：removed=(cost*(-qty)+floor(qty/2))/qty，与前端 book 保持逐分一致。
    var removed = position.cost.multiply(BigInteger.valueOf(-(long) trade.qty())).add(held.divide(BigInteger.TWO)).divide(held);
    position.profit = position.profit.subtract(amount).subtract(fee).subtract(removed);
    position.cost = position.cost.subtract(removed);
    checked(position.cost);
    checked(position.profit);
   }
   position.qty += trade.qty();
   if (position.qty < 0) throw new ArithmeticException("模拟持仓数量异常");
  }
  var realized = BigInteger.ZERO;
  var holdings = new LinkedHashMap<String, Long>();
  for (var entry : positions.entrySet()) {
   realized = realized.add(entry.getValue().profit);
   checked(realized);
   if (entry.getValue().qty > 0) holdings.put(entry.getKey(), entry.getValue().qty);
  }
  return new Ledger(cash.longValueExact(), realized.longValueExact(), holdings);
 }
 /** 持仓市值（分）：所有持仓都必须有正收盘价，否则抛异常。 */
 static long marketValue(Ledger ledger, Map<String, Long> closes) {
  var total = BigInteger.ZERO;
  for (var entry : ledger.holdings().entrySet()) {
   var close = closes.get(entry.getKey());
   if (close == null || close <= 0) throw new IllegalArgumentException("缺少持仓收盘价");
   total = total.add(BigInteger.valueOf(close).multiply(BigInteger.valueOf(entry.getValue())));
  }
  return total.longValueExact();
 }
 /** 总收益率 =（期末总资产 - 初始资金）/ 初始资金 * 100；初始资金非正返回 null。 */
 static Double returnPercent(long initialCashFen, long equityFen) {
  if (initialCashFen <= 0) return null;
  return BigDecimal.valueOf(equityFen).subtract(BigDecimal.valueOf(initialCashFen)).multiply(BigDecimal.valueOf(100))
      .divide(BigDecimal.valueOf(initialCashFen), 6, RoundingMode.HALF_UP).doubleValue();
 }
 /** RAW 收盘价字符串（元，最多 6 位小数）四舍五入转分；非法、非正或溢出返回 null。 */
 static Long closeFen(String value) {
  if (value == null) return null;
  var text = value.strip();
  if (!text.matches("\\d{1,12}(\\.\\d{1,6})?")) return null;
  try {
   var fen = new BigDecimal(text).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
   return fen > 0 ? fen : null;
  } catch (ArithmeticException overflow) {
   return null;
  }
 }
 private static void checked(BigInteger value) {
  if (value.bitLength() > 63) throw new ArithmeticException("模拟金额超出范围");
 }
}
