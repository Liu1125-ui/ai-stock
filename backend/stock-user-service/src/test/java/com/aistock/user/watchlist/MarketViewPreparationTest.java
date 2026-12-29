
package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.registration.RateLimitService;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketViewPreparationTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC);
    private final Identity user = new Identity(UUID.randomUUID(),"USER",false,1);
    private final MarketIdentityClient instruments = mock(MarketIdentityClient.class);
    private final WatchlistMarketScheduler scheduler = mock(WatchlistMarketScheduler.class);
    private final RateLimitService limits = mock(RateLimitService.class);
    private final MarketViewPreparation service = new MarketViewPreparation(instruments,scheduler,limits,clock,"test",true);

    @Test void reusesStockDayKeyAndAnExistingTaskForStocksOutsidePilot() {
        var stock="SH600004";
        when(instruments.get(stock,"test")).thenReturn(ApiResponse.success(
                new MarketIdentityClient.InstrumentView(stock,"600004","白云机场",false,"stock-market-service"),"t"));
        when(scheduler.dailyPreparation(stock,"test")).thenReturn(ApiResponse.success(Map.of(),"t"))
                .thenReturn(ApiResponse.success(Map.of(stock,"PREPARING"),"t"));
        var job=new WatchlistMarketScheduler.Job(stock,LocalDate.parse("2026-12-02"),"daily-SH600004-2026-12-02","VIEW");
        when(scheduler.submit(job,"test")).thenReturn(ApiResponse.success(new ObjectMapper().createObjectNode()
                .put("instrumentId",stock).put("targetDate","2026-12-02"),"t"));
        assertEquals("PREPARING", service.prepare(user,stock));
        assertEquals("PREPARING", service.prepare(user,stock));
        verify(scheduler,org.mockito.Mockito.times(2)).submit(job,"test");
        verify(limits).reserveMarketPreparation(user.userId().toString(),clock.instant());
    }

    @Test void doesNotRequestDataForUnsupportedStockOrUnverifiedCatalogResponse() {
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.prepare(user,"HK09988")).code());
        when(instruments.get("SH600006","test")).thenReturn(ApiResponse.success(
                new MarketIdentityClient.InstrumentView("SH600006","600006","demo",true,"stock-market-service"),"t"));
        assertEquals("RESOURCE_NOT_FOUND",assertThrows(BusinessException.class,()->service.prepare(user,"SH600006")).code());
        verifyNoInteractions(scheduler,limits);
    }
}
