package com.aistock.user.alert;

import com.aistock.user.watchlist.RawDailyClient;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 只读数据来源：simulation_account / 有效 simulation_trade（未被作废）/ 当日已发布 RAW 收盘价。
 * 全部为 SELECT 或内部只读行情调用，不写库。
 */
@Component
class JdbcClosingSimulationSource implements ClosingSimulationService.Source {
 private final JdbcTemplate db;
 private final RawDailyClient raw;
 private final String token;
 public JdbcClosingSimulationSource(JdbcTemplate db, RawDailyClient raw, @Value("${aistock.internal.token:}") String token) {
  this.db = db; this.raw = raw; this.token = token;
 }
 @Override public Optional<ClosingSimulationService.Account> account(String owner) {
  var rows = db.query("SELECT initial_cash_fen FROM simulation_account WHERE user_id=?", (r, n) -> {
   var value = r.getObject(1);
   return new ClosingSimulationService.Account(value == null ? null : ((Number) value).longValue());
  }, owner);
  return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
 }
 @Override public List<ClosingSimulationValuation.Trade> effectiveTrades(String owner, LocalDate day) {
  return db.query("""
    SELECT t.instrument_id,t.trade_date,t.qty,t.price_fen,t.fee_fen
    FROM simulation_trade t LEFT JOIN simulation_trade_void v ON v.user_id=t.user_id AND v.seq_no=t.seq_no
    WHERE t.user_id=? AND t.trade_date<=? AND v.seq_no IS NULL ORDER BY t.seq_no
    """, (r, n) -> new ClosingSimulationValuation.Trade(r.getString(1), r.getDate(2).toLocalDate(), r.getInt(3), r.getInt(4), r.getInt(5)),
    owner, java.sql.Date.valueOf(day));
 }
 @Override public ClosingSimulationService.RawClose close(String instrumentId, LocalDate day) {
  if (token == null || token.isBlank()) return new ClosingSimulationService.RawClose(false, null, "模拟行情暂不可用");
  RawDailyClient.RawDaily data;
  try {
   var reply = raw.rawDaily(instrumentId, day.toString(), day.toString(), token);
   if (reply == null || !"OK".equals(reply.code()) || reply.data() == null || !instrumentId.equals(reply.data().instrumentId()))
    return new ClosingSimulationService.RawClose(false, null, "模拟行情暂不可用");
   data = reply.data();
  } catch (RuntimeException unavailable) {
   return new ClosingSimulationService.RawClose(false, null, "模拟行情暂不可用");
  }
  if (data.bars() != null) for (var bar : data.bars()) {
   if (bar == null || !day.toString().equals(bar.date())) continue;
   if (bar.tradeStatus() != 1) return new ClosingSimulationService.RawClose(false, null, instrumentId + " 当日停牌或无有效收盘价");
   var close = ClosingSimulationValuation.closeFen(bar.close());
   if (close == null) return new ClosingSimulationService.RawClose(false, null, instrumentId + " 当日 RAW 收盘价无效");
   return new ClosingSimulationService.RawClose(true, close, "");
  }
  return new ClosingSimulationService.RawClose(false, null, instrumentId + " 当日 RAW 收盘价尚未发布");
 }
}
