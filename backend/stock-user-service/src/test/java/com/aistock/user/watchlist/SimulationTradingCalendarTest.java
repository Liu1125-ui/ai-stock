package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SimulationTradingCalendarTest {
 private static final String TOKEN="service-token";
 private final MarketCalendarClient client=mock(MarketCalendarClient.class);
 private final SimulationTradingCalendar calendar=new SimulationTradingCalendar(client,TOKEN);
 private static LocalDate day(String value){return LocalDate.parse(value);}
 private static ApiResponse<MarketCalendarClient.Snapshot> snapshot(String start,boolean... opens){
  var cursor=LocalDate.parse(start);
  var days=new ArrayList<MarketCalendarClient.Day>();
  for(boolean open:opens){days.add(new MarketCalendarClient.Day(cursor.toString(),open));cursor=cursor.plusDays(1);}
  var candidate=new MarketCalendarClient.Candidate("baostock",start,cursor.minusDays(1).toString(),"2025-05-07T00:00:00Z","hash",days);
  return ApiResponse.success(new MarketCalendarClient.Snapshot("version",candidate),"trace");
 }
 @Test void resolvesFirstOpenDayAfterSubmittedDateWithinCoveredRange(){
  when(client.calendar("2025-05-07","2025-05-09",TOKEN)).thenReturn(snapshot("2025-05-07",true,false,true));
  assertEquals(Optional.of(day("2025-05-07")),calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-09")));
  verify(client).calendar("2025-05-07","2025-05-09",TOKEN);
 }
 @Test void skipsWeekendOnceCalendarCoversNextOpenDay(){
  when(client.calendar("2025-05-10","2025-05-11",TOKEN)).thenReturn(snapshot("2025-05-10",false,false));
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-09"),day("2025-05-11")));
  when(client.calendar("2025-05-10","2025-05-12",TOKEN)).thenReturn(snapshot("2025-05-10",false,false,true));
  assertEquals(Optional.of(day("2025-05-12")),calendar.resolveNextTradingDay(day("2025-05-09"),day("2025-05-12")));
 }
 @Test void doesNotQueryBeforeNextCalendarDay(){
  assertTrue(calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-06")).isEmpty());
  assertTrue(calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-05")).isEmpty());
  verifyNoInteractions(client);
 }
 @Test void rejectsIncompleteNonConsecutiveOrNullCoverage(){
  var base=List.of(new MarketCalendarClient.Day("2025-05-07",true),new MarketCalendarClient.Day("2025-05-08",true));
  var candidate=new MarketCalendarClient.Candidate("baostock","2025-05-07","2025-05-08","2025-05-08T00:00:00Z","hash",base);
  when(client.calendar("2025-05-07","2025-05-09",TOKEN)).thenReturn(ApiResponse.success(new MarketCalendarClient.Snapshot("v",candidate),"t"));
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-09")));
  var badDate=List.of(new MarketCalendarClient.Day("2025-05-07",true),new MarketCalendarClient.Day("2025-05-09",true));
  when(client.calendar("2025-05-08","2025-05-09",TOKEN)).thenReturn(ApiResponse.success(new MarketCalendarClient.Snapshot("v",
    new MarketCalendarClient.Candidate("baostock","2025-05-08","2025-05-09","2025-05-09T00:00:00Z","h",badDate)),"t"));
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-07"),day("2025-05-09")));
  var unknown=List.of(new MarketCalendarClient.Day("2025-05-07",null),new MarketCalendarClient.Day("2025-05-08",true));
  when(client.calendar("2025-05-06","2025-05-07",TOKEN)).thenReturn(ApiResponse.success(new MarketCalendarClient.Snapshot("v",
    new MarketCalendarClient.Candidate("baostock","2025-05-06","2025-05-07","2025-05-07T00:00:00Z","h",unknown)),"t"));
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-05"),day("2025-05-07")));
  var unparseable=List.of(new MarketCalendarClient.Day("bad-date",true));
  when(client.calendar("2025-05-07","2025-05-07",TOKEN)).thenReturn(ApiResponse.success(new MarketCalendarClient.Snapshot("v",
    new MarketCalendarClient.Candidate("baostock","2025-05-07","2025-05-07","2025-05-07T00:00:00Z","h",unparseable)),"t"));
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-07")));
 }
 @Test void resolvesFromBroaderCoveringCalendarSnapshot(){
  when(client.calendar("2026-12-19","2026-12-22",TOKEN)).thenReturn(snapshot("2026-12-17",true,true,false,false,true,true));
  assertEquals(Optional.of(day("2026-12-21")),calendar.resolveNextTradingDay(day("2026-12-18"),day("2026-12-22")));
  when(client.calendar("2026-12-19","2026-12-20",TOKEN)).thenReturn(snapshot("2026-12-17",true,true,false,false));
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2026-12-18"),day("2026-12-20")));
 }
 @Test void failsClosedWhenUnavailableOrTokenMissing(){
  doThrow(new RuntimeException("network")).when(client).calendar(anyString(),anyString(),anyString());
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-07")));
  doReturn(new ApiResponse<>("CALENDAR_SOURCE_UNAVAILABLE","不可用",null,"t")).when(client).calendar(anyString(),anyString(),anyString());
  assertEquals(Optional.empty(),calendar.resolveNextTradingDay(day("2025-05-06"),day("2025-05-07")));
  var noToken=new SimulationTradingCalendar(client,"");
  assertTrue(noToken.resolveNextTradingDay(day("2025-05-06"),day("2025-05-07")).isEmpty());
 }
}
