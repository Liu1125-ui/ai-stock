package com.aistock.user.alert;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * 模拟账户当日收盘表现（G 批 34）：只读汇总本人有效流水、初始资金与当日已发布 RAW 收盘价。
 * 缺失行情/未设账户/未设初始资金时返回明确状态与原因，不用 0 冒充。
 */
@Service
public class ClosingSimulationService {
 public static final String AVAILABLE = "AVAILABLE";
 public static final String NO_ACCOUNT = "NO_ACCOUNT";
 public static final String NO_INITIAL_CASH = "NO_INITIAL_CASH";
 public static final String INCOMPLETE = "INCOMPLETE";
 public record Snapshot(String state, Long equityFen, Long cashFen, Long marketValueFen, Double returnPercent, Long realizedFen, long netFlowFen, String reason) {}
 public record Account(Long initialCashFen) {}
 public record RawClose(boolean available, Long closeFen, String reason) {}
 /** 数据来源：账户初始资金、截至日的有效流水、持仓当日 RAW 收盘价。 */
 public interface Source {
  Optional<Account> account(String owner);
  List<ClosingSimulationValuation.Trade> effectiveTrades(String owner, LocalDate day);
  RawClose close(String instrumentId, LocalDate day);
 }
 private final Source source;
 public ClosingSimulationService(Source source) { this.source = source; }

 /** 本轮模拟账户无出入金，净现金流固定为 0。 */
 public Snapshot snapshot(String owner, LocalDate day) {
  var account = source.account(owner);
  if (account.isEmpty()) return unavailable(NO_ACCOUNT, "尚未开通模拟账户");
  var initial = account.get().initialCashFen();
  if (initial == null || initial <= 0) return unavailable(NO_INITIAL_CASH, "尚未设置模拟初始资金");
  ClosingSimulationValuation.Ledger ledger;
  try {
   ledger = ClosingSimulationValuation.ledger(initial, source.effectiveTrades(owner, day));
  } catch (ArithmeticException overflow) {
   return new Snapshot(INCOMPLETE, null, null, null, null, null, 0L, "模拟金额超出范围");
  }
  var closes = new LinkedHashMap<String, Long>();
  for (var instrumentId : ledger.holdings().keySet()) {
   var close = source.close(instrumentId, day);
   if (close == null || !close.available() || close.closeFen() == null || close.closeFen() <= 0) {
    var reason = close == null || close.reason() == null || close.reason().isBlank() ? "持仓行情暂不可用" : close.reason();
    return new Snapshot(INCOMPLETE, null, ledger.cashFen(), null, null, ledger.realizedFen(), 0L, reason);
   }
   closes.put(instrumentId, close.closeFen());
  }
  try {
   long marketValue = ClosingSimulationValuation.marketValue(ledger, closes);
   long equity = Math.addExact(ledger.cashFen(), marketValue);
   return new Snapshot(AVAILABLE, equity, ledger.cashFen(), marketValue,
       ClosingSimulationValuation.returnPercent(initial, equity), ledger.realizedFen(), 0L, "");
  } catch (ArithmeticException overflow) {
   return new Snapshot(INCOMPLETE, null, ledger.cashFen(), null, null, ledger.realizedFen(), 0L, "模拟金额超出范围");
  }
 }

 private static Snapshot unavailable(String state, String reason) {
  return new Snapshot(state, null, null, null, null, null, 0L, reason);
 }
}
