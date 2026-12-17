package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import com.aistock.market.support.MarketDatabaseFixture;
import java.sql.Timestamp;
import java.time.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql") class IndexDailyMysqlTest {
 final Clock clock=Clock.fixed(Instant.parse("2026-12-16T03:00:00Z"),ZoneOffset.UTC);
 private void seed(MarketDatabaseFixture f){
  var now=Timestamp.from(clock.instant());
  f.jdbc().update("INSERT INTO expanded_daily_version(version_id,instrument_id,content_hash,fetched_at,first_trade_date,last_trade_date,close_price,bars,provider) VALUES(?,?,?,?,?,?,?,?,?)",
   "exp-1","SHI000300","b".repeat(64),now,java.sql.Date.valueOf("2025-10-31"),java.sql.Date.valueOf("2025-11-03"),new java.math.BigDecimal("101"),
   "[{\"date\":\"2025-10-31\",\"close\":\"100\"},{\"date\":\"2025-11-03\",\"close\":\"101\"}]","akshare-sina");
  String snapshot="{\"indices\":[{\"indexId\":\"CSI_300\",\"points\":[{\"date\":\"2025-11-03\",\"close\":\"101.5\"},{\"date\":\"2025-12-01\",\"close\":\"110\"}]},{\"indexId\":\"SSE_COMPOSITE\",\"points\":[{\"date\":\"2025-11-03\",\"close\":\"3000\"},{\"date\":\"2025-12-01\",\"close\":\"3100\"}]}]}";
  f.jdbc().update("INSERT INTO index_market_snapshot(range_start,range_end,trade_date,fetched_at,source_hash,candidate_json) VALUES(?,?,?,?,?,?)",
   java.sql.Date.valueOf("2025-10-31"),java.sql.Date.valueOf("2025-12-01"),java.sql.Date.valueOf("2025-12-01"),now,"c".repeat(64),snapshot);
 }
 @Test void mergesCsi300ExpandedWithSnapshotsAndPrefersExpandedOnOverlap(){
  var f=new MarketDatabaseFixture(); seed(f); var service=new IndexDailyService(f.jdbc(),clock);
  var result=service.indexDaily("CSI_300",LocalDate.of(2025,10,31),LocalDate.of(2025,12,1));
  assertEquals("AVAILABLE",result.state()); assertEquals("expanded_daily+index_snapshot",result.source());
  assertEquals(3,result.points().size());
  assertEquals("2025-10-31",result.points().get(0).date()); assertEquals("100",result.points().get(0).close());
  assertEquals("2025-11-03",result.points().get(1).date()); assertEquals("101",result.points().get(1).close());
  assertEquals("2025-12-01",result.points().get(2).date()); assertEquals("110",result.points().get(2).close());
  var sse=service.indexDaily("SSE_COMPOSITE",LocalDate.of(2025,11,3),LocalDate.of(2025,12,1));
  assertEquals("AVAILABLE",sse.state()); assertEquals("index_snapshot",sse.source()); assertEquals(2,sse.points().size());
  var empty=service.indexDaily("CSI_300",LocalDate.of(2025,12,2),LocalDate.of(2025,12,3));
  assertEquals("EMPTY",empty.state()); assertTrue(empty.points().isEmpty());
  assertThrows(BusinessException.class,()->service.indexDaily("CSI_500",LocalDate.of(2025,11,3),LocalDate.of(2025,12,1)));
  assertThrows(BusinessException.class,()->service.indexDaily("CSI_300",LocalDate.of(2025,12,2),LocalDate.of(2025,12,1)));
  assertThrows(BusinessException.class,()->service.indexDaily("CSI_300",LocalDate.of(2025,11,3),LocalDate.of(2026,12,17)));
 }
 @Test void emptyDatabaseReportsNoData(){
  var f=new MarketDatabaseFixture(); var service=new IndexDailyService(f.jdbc(),clock);
  var result=service.indexDaily("CSI_300",LocalDate.of(2025,10,31),LocalDate.of(2025,12,1));
  assertEquals("NO_DATA",result.state()); assertEquals("none",result.source()); assertTrue(result.points().isEmpty());
 }
}
