package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import com.aistock.market.ingestion.*;
import com.aistock.market.support.MarketDatabaseFixture;
import com.aistock.market.version.MarketVersionRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql") class RawDailyMysqlTest {
 final Clock clock=Clock.fixed(Instant.parse("2026-09-24T13:00:00Z"),ZoneOffset.UTC);
 String publish(MarketDatabaseFixture f){
  var rows=new ArrayList<RawBar>();
  for(int i=0;i<3;i++){
   var p=BigDecimal.valueOf(10+i);
   rows.add(new RawBar(LocalDate.of(2026,6,17).plusDays(i),p,p.add(BigDecimal.ONE),p.subtract(BigDecimal.ONE),p,BigDecimal.TEN,BigDecimal.TEN,i==1?0:1,null));
  }
  return new PublicationService(new MarketVersionRepository(f.jdbc()),new CandidateValidator()).publish(new MarketCandidate("seed","SH600030","SH600030","SH600030",false,"UNKNOWN","baostock","RAW",clock.instant(),"source","a".repeat(64),rows,List.of(),0L)).versionId();
 }
 @Test void returnsBarsStatusesAndNoDataStatesForCurrentRawHead(){
  var f=new MarketDatabaseFixture(); var version=publish(f); var service=new RawDailyService(f.jdbc(),clock);
  var available=service.rawDaily("SH600030",LocalDate.of(2026,6,17),LocalDate.of(2026,6,19));
  assertEquals("AVAILABLE",available.state()); assertEquals(version,available.versionId()); assertEquals(3,available.bars().size());
  assertEquals("2026-06-17",available.bars().get(0).date()); assertEquals("10",available.bars().get(0).open()); assertEquals("11",available.bars().get(0).high()); assertEquals("9",available.bars().get(0).low());
  assertEquals(1,available.bars().get(0).tradeStatus()); assertEquals(0,available.bars().get(1).tradeStatus());
  var empty=service.rawDaily("SH600030",LocalDate.of(2026,1,1),LocalDate.of(2026,1,2));
  assertEquals("EMPTY",empty.state()); assertEquals(version,empty.versionId()); assertTrue(empty.bars().isEmpty());
  var noData=service.rawDaily("SZ000002",LocalDate.of(2026,6,17),LocalDate.of(2026,6,17));
  assertEquals("NO_DATA",noData.state()); assertNull(noData.versionId()); assertTrue(noData.bars().isEmpty());
 }
 @Test void rejectsInvalidRangesAndFutureDates(){
  var f=new MarketDatabaseFixture(); publish(f); var service=new RawDailyService(f.jdbc(),clock);
  assertThrows(BusinessException.class,()->service.rawDaily("SH600030",LocalDate.of(2026,6,18),LocalDate.of(2026,6,17)));
  assertThrows(BusinessException.class,()->service.rawDaily("SH600030",LocalDate.of(2026,6,17),LocalDate.of(2026,9,25)));
  assertThrows(BusinessException.class,()->service.rawDaily("HK00700",LocalDate.of(2026,6,17),LocalDate.of(2026,6,17)));
 }
}
