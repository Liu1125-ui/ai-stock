package com.aistock.user.watchlist;
import com.aistock.common.*;import com.aistock.user.session.Identity;import java.time.*;import java.util.UUID;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;import static org.mockito.Mockito.*;
class WatchlistServiceTest {
 final Identity owner=new Identity(UUID.randomUUID(),"USER",false,1);
 @Test void rejectedDemoAndUnavailableMarketDoNotWrite(){var repo=mock(WatchlistRepository.class);var c=mock(MarketIdentityClient.class);var s=new WatchlistService(repo,c,"service",Clock.systemUTC());when(c.get(eq("SH600030"),eq("service"))).thenReturn(ApiResponse.success(new MarketIdentityClient.InstrumentView("SH600030","SH600030","demo",true,"stock-market-service"),"t"));assertEquals("RESOURCE_NOT_FOUND",assertThrows(BusinessException.class,()->s.add(owner,"SH600030")).code());reset(c);when(c.get(anyString(),anyString())).thenThrow(new IllegalStateException("down"));assertEquals("MARKET_SERVICE_UNAVAILABLE",assertThrows(BusinessException.class,()->s.add(owner,"SH600030")).code());verify(repo,never()).add(any(),anyString(),any());s.delete(owner,"SH600030");verify(repo).delete(owner.userId(),"SH600030");}
 @Test void validatedInstrumentAddsToCurrentIdentityOnly(){var repo=mock(WatchlistRepository.class);var c=mock(MarketIdentityClient.class);var s=new WatchlistService(repo,c,"service",Clock.systemUTC());when(c.get(anyString(),anyString())).thenReturn(ApiResponse.success(new MarketIdentityClient.InstrumentView("SH600030","SH600030","code",false,"stock-market-service"),"t"));s.add(owner,"SH600030");verify(repo).add(eq(owner.userId()),eq("SH600030"),any());}
 @Test void listEnrichesOnlyOwnedStocksAndDegradesWithScheduler() {
  var repo=mock(WatchlistRepository.class);
  var scheduler=mock(WatchlistMarketScheduler.class);
  var service=new WatchlistService(repo,mock(MarketIdentityClient.class),"service",Clock.systemUTC(),true,scheduler);
  var items=java.util.List.of(new WatchlistItem("SH600030",Instant.EPOCH),new WatchlistItem("HK00700",Instant.EPOCH));
  when(repo.list(owner.userId(),1,20)).thenReturn(new WatchlistPage(items,1,20,2));
  when(scheduler.dailyPreparation("SH600030","service")).thenReturn(
      ApiResponse.success(java.util.Map.of("SH600030","RETRYING","SZ000002","FAILED"),"t"))
      .thenThrow(new IllegalStateException("down"));
  var page=service.list(owner,1,20);
  assertEquals("RETRYING",page.items().get(0).marketPreparation());
  assertNull(page.items().get(1).marketPreparation());
  assertEquals(2,page.total());
  assertEquals("STATUS_UNAVAILABLE",service.list(owner,1,20).items().get(0).marketPreparation());
  verify(scheduler,times(2)).dailyPreparation("SH600030","service");
 }

 @Test void pilotCanBeAddedAndRemovedWithoutQueuingDailyPreparation() {
  var repo=mock(WatchlistRepository.class);
  var market=mock(MarketIdentityClient.class);
  var service=new WatchlistService(repo,market,"service",Clock.systemUTC(),true);
  when(market.get("HK00700","service")).thenReturn(ApiResponse.success(
      new MarketIdentityClient.InstrumentView("HK00700","00700","Tencent",false,"stock-market-service"),"t"));
  service.add(owner,"HK00700");
  service.delete(owner,"HK00700");
  verify(repo).add(eq(owner.userId()),eq("HK00700"),any());
  verify(repo).delete(owner.userId(),"HK00700");
  verify(repo,never()).addAndQueue(any(),eq("HK00700"),any());
  assertEquals("RESOURCE_NOT_FOUND",assertThrows(BusinessException.class,()->service.add(owner,"HK00941")).code());
  when(market.get("HK00941","service")).thenReturn(ApiResponse.success(
      new MarketIdentityClient.InstrumentView("HK00941","00941","China Mobile",false,"stock-market-service"),"t"));
  service.add(owner,"HK00941");
  verify(repo).add(eq(owner.userId()),eq("HK00941"),any());
  verify(repo,never()).addAndQueue(any(),eq("HK00941"),any());
  assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.add(owner,"HK941")).code());
 }
}
