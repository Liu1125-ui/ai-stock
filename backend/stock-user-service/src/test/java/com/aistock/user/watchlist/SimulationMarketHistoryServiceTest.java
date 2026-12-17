package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationMarketHistoryServiceTest {
 private final PersonalStorage store=mock(PersonalStorage.class);
 private final RawDailyClient raw=mock(RawDailyClient.class);
 private final IndexDailyClient index=mock(IndexDailyClient.class);
 private final UsernamePasswordAuthenticationToken auth=new UsernamePasswordAuthenticationToken("user",null,List.of());
 private final Clock clock=Clock.fixed(Instant.parse("2026-12-16T03:00:00Z"),ZoneOffset.UTC);
 private final SimulationMarketHistoryService service=new SimulationMarketHistoryService(store,raw,index,"token",clock);
 private static Trade trade(String id,LocalDate date,int qty,boolean voided){return new Trade(1,id,date,qty,1000,0,"",voided);}
 private static ApiResponse<RawDailyClient.RawDaily> rawReply(String id,RawDailyClient.Bar... bars){
  return ApiResponse.success(new RawDailyClient.RawDaily(id,bars.length==0?"EMPTY":"AVAILABLE","v1",List.of(bars)),"trace");
 }
 private static ApiResponse<IndexDailyClient.IndexDaily> indexReply(IndexDailyClient.Point... points){
  return ApiResponse.success(new IndexDailyClient.IndexDaily("CSI_300",points.length==0?"EMPTY":"AVAILABLE","expanded_daily",List.of(points)),"trace");
 }
 @Test void noActiveTradesReturnsEmptyHistoryWithoutMarketCalls(){
  when(store.trades(auth)).thenReturn(List.of(trade("SH600030",LocalDate.of(2025,5,7),100,true)));
  var result=service.history(auth);
  assertNull(result.from()); assertNull(result.to()); assertTrue(result.stocks().isEmpty());
  assertEquals("NO_DATA",result.benchmark().state());
  verifyNoInteractions(raw,index);
 }
 @Test void mapsEffectiveTradesAndDegradesUnavailableSeriesIndependently(){
  when(store.trades(auth)).thenReturn(List.of(
   trade("SH600030",LocalDate.of(2025,5,7),100,false),
   trade("SH600004",LocalDate.of(2025,5,8),100,false),
   trade("SH600005",LocalDate.of(2025,5,9),100,true)));
  when(raw.rawDaily("SH600030","2025-05-07","2026-12-16","token"))
   .thenReturn(rawReply("SH600030",new RawDailyClient.Bar("2025-05-07","10","11","9","10.5",1),new RawDailyClient.Bar("2025-05-08","10.5","11","10","10.8",1)));
  when(raw.rawDaily("SH600004","2025-05-07","2026-12-16","token")).thenThrow(new RuntimeException("down"));
  when(index.indexDaily("CSI_300","2025-05-07","2026-12-16","token")).thenReturn(indexReply(new IndexDailyClient.Point("2025-05-07","4000"),new IndexDailyClient.Point("2026-12-15","3900")));
  var result=service.history(auth);
  assertEquals("2025-05-07",result.from()); assertEquals("2026-12-16",result.to());
  assertEquals("AVAILABLE",result.stocks().get("SH600030").state()); assertEquals(2,result.stocks().get("SH600030").points().size());
  assertEquals("UNAVAILABLE",result.stocks().get("SH600004").state());
  assertFalse(result.stocks().containsKey("SH600005"));
  assertEquals("AVAILABLE",result.benchmark().state()); assertEquals("CSI_300",result.benchmark().indexId());
  assertEquals(2,result.benchmark().points().size());
  assertTrue(result.warnings().stream().anyMatch(w->w.contains("SH600004")));
  verify(raw,never()).rawDaily(eq("SH600005"),any(),any(),any());
 }
 @Test void indexFailureLeavesStockHistoryAndMarksBenchmarkUnavailable(){
  when(store.trades(auth)).thenReturn(List.of(trade("SH600030",LocalDate.of(2025,5,7),100,false)));
  when(raw.rawDaily("SH600030","2025-05-07","2026-12-16","token")).thenReturn(rawReply("SH600030",new RawDailyClient.Bar("2025-05-07","10","11","9","10.5",1)));
  when(index.indexDaily("CSI_300","2025-05-07","2026-12-16","token")).thenReturn(new ApiResponse<>("SOURCE_UNAVAILABLE","down",null,"trace"));
  var result=service.history(auth);
  assertEquals("AVAILABLE",result.stocks().get("SH600030").state());
  assertEquals("UNAVAILABLE",result.benchmark().state()); assertTrue(result.benchmark().points().isEmpty());
 }
}
