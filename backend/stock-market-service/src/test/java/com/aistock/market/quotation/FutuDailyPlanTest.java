package com.aistock.market.quotation;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class FutuDailyPlanTest {
 @Test void waitsUntilNineAndSkipsHolidays(){
  assertEquals("2026-12-18",FutuDaily.target(LocalDate.parse("2026-12-20")).toString());
  assertEquals("2026-12-24",FutuDaily.target(LocalDate.parse("2026-12-27")).toString());
  assertEquals(LocalDate.parse("2026-12-20"),FutuDaily.cutoff(Clock.fixed(Instant.parse("2026-12-21T12:59:59Z"),ZoneOffset.UTC)));
  assertEquals(LocalDate.parse("2026-12-21"),FutuDaily.cutoff(Clock.fixed(Instant.parse("2026-12-21T13:00:00Z"),ZoneOffset.UTC)));
 }
 @Test void onlyIncompleteSnapshotsAreScheduled(){
  var store=mock(ExpandedDailyStore.class);
  var clock=Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"),ZoneOffset.UTC);
  var api=new FutuDaily(store,clock,"key");
  assertEquals(403,api.plan("bad").getStatusCode().value());
  var bars=HongKongSessions.through(FutuDaily.cutoff(clock)).stream().filter(TradingDay::open)
   .map(d->new RawBar(d.date(),null,null,null,null,null,null,1,null)).toList();
  var last=bars.get(bars.size()-1).date();
  when(store.snapshot("HK00700",null)).thenReturn(new ExpandedDailyStore.Snapshot("v",clock.instant(),last,null,bars,"futu-opend"));
  when(store.snapshot("HK09988",null)).thenReturn(new ExpandedDailyStore.Snapshot("w",clock.instant(),last,null,bars.subList(1,bars.size()),"futu-opend"));
  assertEquals(List.of("HK09988"),api.plan("key").getBody().pending());
  assertEquals(503,new FutuDaily(store,Clock.fixed(Instant.parse("2028-02-01T00:00:00Z"),ZoneOffset.UTC),"key").plan("key").getStatusCode().value());
 }
}