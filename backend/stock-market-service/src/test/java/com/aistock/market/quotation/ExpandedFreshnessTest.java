package com.aistock.market.quotation;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ExpandedFreshnessTest {
 @Test void holidayWeekendGapAndCalendarIntegrity(){
  var end=LocalDate.parse("2026-12-20");
  var calendar=new ArrayList<TradingDay>();
  for(int i=29;i>=0;i--)calendar.add(new TradingDay(end.minusDays(i),i==2||i==4));
  var dates=new HashSet<>(Set.of(end.minusDays(2),end.minusDays(4)));
  var ok=MarketQueryService.checkRecent(dates,calendar,end);
  assertEquals("FRESH",ok.state());
  assertEquals(end.minusDays(2),ok.expected());
  dates.remove(end.minusDays(4));
  assertEquals(List.of("2026-12-16"),MarketQueryService.checkRecent(dates,calendar,end).missing());
  assertEquals("STALE",MarketQueryService.checkRecent(dates,calendar,end).state());
  calendar.set(1,calendar.get(0));
  assertEquals("UNKNOWN",MarketQueryService.checkRecent(dates,calendar,end).state());
  assertEquals("UNKNOWN",MarketQueryService.checkRecent(dates,List.of(),end).state());
 }
}