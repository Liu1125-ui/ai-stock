package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 模拟账本内部只读 RAW 日线查询：按当前 baostock RAW head 返回区间 bars。
 * 不写库、不走证据门禁；鉴权由 CandidateRequestFilter 统一处理。
 */
@Service
public class RawDailyService {
 private final JdbcTemplate db;
 private final Clock clock;
 public record Bar(String date,String open,String high,String low,String close,int tradeStatus){}
 public record RawDaily(String instrumentId,String state,String versionId,List<Bar> bars){}
 public RawDailyService(JdbcTemplate db,Clock clock){this.db=db;this.clock=clock;}
 public RawDaily rawDaily(String instrumentId,LocalDate from,LocalDate to){
  LocalDate today=clock.instant().atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
  if(instrumentId==null||!instrumentId.matches("(SH|SZ)[0-9]{6}")||from==null||to==null
      ||from.isAfter(to)||from.isBefore(LocalDate.of(1990,1,1))||to.isAfter(today))
   throw new BusinessException("VALIDATION_FAILED","请输入有效的沪深代码和日期区间",HttpStatus.BAD_REQUEST);
  var heads=db.query("SELECT v.version_id FROM instrument_data_head h JOIN market_data_version v ON v.version_id=h.version_id AND v.instrument_id=h.instrument_id AND v.provider=h.provider AND v.price_basis=h.price_basis JOIN instrument i ON i.instrument_id=h.instrument_id WHERE h.instrument_id=? AND h.provider='baostock' AND h.price_basis='RAW' AND v.status='AVAILABLE' AND i.demo_only=false",
      (r,n)->r.getString("version_id"),instrumentId);
  if(heads.isEmpty()||heads.get(0)==null)return new RawDaily(instrumentId,"NO_DATA",null,List.of());
  String versionId=heads.get(0);
  var bars=db.query("SELECT trade_date,open_price,high_price,low_price,close_price,trade_status FROM market_daily_bar WHERE version_id=? AND trade_date BETWEEN ? AND ? ORDER BY trade_date",
      (r,n)->new Bar(r.getDate("trade_date").toLocalDate().toString(),number(r.getBigDecimal("open_price")),number(r.getBigDecimal("high_price")),number(r.getBigDecimal("low_price")),number(r.getBigDecimal("close_price")),r.getInt("trade_status")),versionId,java.sql.Date.valueOf(from),java.sql.Date.valueOf(to));
  return new RawDaily(instrumentId,bars.isEmpty()?"EMPTY":"AVAILABLE",versionId,List.copyOf(bars));
 }
 private static String number(BigDecimal value){return value==null?null:value.stripTrailingZeros().toPlainString();}
}
