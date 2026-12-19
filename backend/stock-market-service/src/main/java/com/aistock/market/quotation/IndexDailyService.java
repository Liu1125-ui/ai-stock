package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 模拟账本基准使用的只读指数历史：CSI_300 合并 expanded_daily_version(SHI000300)
 * 与 index_market_snapshot；SSE_COMPOSITE 仅使用快照。重叠日期优先 expanded。
 * 只读、不写库；服务 token 由 CandidateRequestFilter 校验。
 */
@Service
public class IndexDailyService {
 private static final ObjectMapper JSON=new ObjectMapper();
 private static final Set<String> INDICES=Set.of("CSI_300","SSE_COMPOSITE","SZSE_COMPONENT","CHINEXT","STAR_50");
 private final JdbcTemplate db;
 private final Clock clock;
 public record Point(String date,String close){}
 public record IndexDaily(String indexId,String state,String source,List<Point> points){}
 public IndexDailyService(JdbcTemplate db,Clock clock){this.db=db;this.clock=clock;}
 public IndexDaily indexDaily(String indexId,LocalDate from,LocalDate to){
  LocalDate today=clock.instant().atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
  if(indexId==null||!INDICES.contains(indexId)||from==null||to==null||from.isAfter(to)
      ||from.isBefore(LocalDate.of(1990,1,1))||to.isAfter(today))
   throw new BusinessException("VALIDATION_FAILED","请输入有效的指数代码和日期区间",HttpStatus.BAD_REQUEST);
  var merged=new TreeMap<LocalDate,String>();
  boolean expandedFound=false,snapshotFound=false;
  if("CSI_300".equals(indexId)){
   var rows=db.query("SELECT bars FROM expanded_daily_version WHERE instrument_id='SHI000300' ORDER BY fetched_at DESC,version_id DESC LIMIT 1",(r,n)->r.getString(1));
   if(!rows.isEmpty()&&rows.get(0)!=null){
    try{
     var bars=JSON.readTree(rows.get(0));
     if(bars.isArray())for(JsonNode bar:bars){
      LocalDate date=LocalDate.parse(bar.path("date").asText());
      String close=normalize(bar.path("close").asText(null));
      if(close==null)continue;
      expandedFound=true;
      if(!date.isBefore(from)&&!date.isAfter(to))merged.put(date,close);
     }
    }catch(Exception error){/* 损坏来源按不可用处理，不返回猜测值 */}
   }
  }
  for(String json:db.query("SELECT candidate_json FROM index_market_snapshot ORDER BY trade_date DESC",(r,n)->r.getString(1))){
   try{
    var root=JSON.readTree(json);
    for(JsonNode index:root.path("indices")){
     if(!indexId.equals(index.path("indexId").asText()))continue;
     for(JsonNode point:index.path("points")){
      LocalDate date=LocalDate.parse(point.path("date").asText());
      String close=normalize(point.path("close").asText(null));
      if(close==null)continue;
      snapshotFound=true;
      if(!date.isBefore(from)&&!date.isAfter(to))merged.putIfAbsent(date,close);
     }
    }
   }catch(Exception error){/* 忽略损坏快照；其他快照仍可合并 */}
  }
  var points=merged.entrySet().stream().map(e->new Point(e.getKey().toString(),e.getValue())).toList();
  boolean hasSource=expandedFound||snapshotFound;
  String state=!points.isEmpty()?"AVAILABLE":(hasSource?"EMPTY":"NO_DATA");
  String source=expandedFound&&snapshotFound?"expanded_daily+index_snapshot":(expandedFound?"expanded_daily":(snapshotFound?"index_snapshot":"none"));
  return new IndexDaily(indexId,state,source,points);
 }
 private static String normalize(String value){
  if(value==null||value.isBlank())return null;
  try{return new BigDecimal(value).stripTrailingZeros().toPlainString();}catch(RuntimeException error){return null;}
 }
}
