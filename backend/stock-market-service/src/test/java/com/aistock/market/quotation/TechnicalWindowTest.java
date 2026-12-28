package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class TechnicalWindowTest {
    private static MarketResponseMapper.DailyPoint point(int index, int status) {
        var date = LocalDate.of(2026, 1, 1).plusDays(index).toString();
        return new MarketResponseMapper.DailyPoint(date, "10.00", "10.50", "9.50", "10.00", "1000", "10000",
                status, "10.00", "10.00", "10.00", "0.01", "0.01", "0.00", "55.00");
    }
    private static List<MarketResponseMapper.DailyPoint> points(int count) {
        var list = new ArrayList<MarketResponseMapper.DailyPoint>();
        for (int i = 0; i < count; i++) list.add(point(i, 1));
        return list;
    }
    private static MarketQueryService.DailyResponse response(String state, List<MarketResponseMapper.DailyPoint> bars,
                                                             List<String> missing, String lastTradeDate) {
        return new MarketQueryService.DailyResponse("SH600030", state, "version-1", "baostock", "RAW", lastTradeDate,
                "2026-01-21T02:00:00Z", null, null, null, "OHLC_VALIDATED", "FRESH", null, "tech-v1",
                missing, "", List.copyOf(bars));
    }
    @SuppressWarnings("unchecked")
    private static List<MarketResponseMapper.DailyPoint> bars(ApiResponse<?> response) {
        var data = (java.util.Map<String, Object>) response.data();
        return (List<MarketResponseMapper.DailyPoint>) data.get("bars");
    }

    @Test void returnsLatest21NormalBarsAndHidesOlderOnes() {
        var service = Mockito.mock(MarketQueryService.class);
        var all = points(25);
        when(service.daily("SH600030", null, null, "RAW", null))
                .thenReturn(response("AVAILABLE", all, List.of(), all.get(24).date()));
        var reply = new TechnicalWindow(service).window("SH600030");
        var window = bars(reply);
        assertEquals(21, window.size());
        assertEquals(all.get(4).date(), window.get(0).date());
        assertEquals(all.get(24).date(), window.get(20).date());
    }

    @Test void failClosedWhenInsufficientSuspendedMissingOrUnavailable() {
        var service = Mockito.mock(MarketQueryService.class);
        var twenty = points(20);
        when(service.daily("SH600030", null, null, "RAW", null))
                .thenReturn(response("AVAILABLE", twenty, List.of(), twenty.get(19).date()));
        var controller = new TechnicalWindow(service);
        assertTrue(bars(controller.window("SH600030")).isEmpty());

        var suspended = points(21);
        suspended.set(7, point(7, 0));
        when(service.daily("SH600030", null, null, "RAW", null))
                .thenReturn(response("AVAILABLE", suspended, List.of(), suspended.get(20).date()));
        assertTrue(bars(controller.window("SH600030")).isEmpty());

        var normal = points(21);
        when(service.daily("SH600030", null, null, "RAW", null))
                .thenReturn(response("AVAILABLE", normal, List.of("2026-01-10"), normal.get(20).date()));
        assertTrue(bars(controller.window("SH600030")).isEmpty());

        when(service.daily("SH600030", null, null, "RAW", null))
                .thenReturn(response("STALE", normal, List.of(), normal.get(20).date()));
        assertTrue(bars(controller.window("SH600030")).isEmpty());

        when(service.daily("SH600030", null, null, "RAW", null))
                .thenReturn(response("AVAILABLE", normal, List.of(), "2026-12-31"));
        assertTrue(bars(controller.window("SH600030")).isEmpty());
    }

    @Test void rejectsUnsupportedStock() {
        var controller = new TechnicalWindow(Mockito.mock(MarketQueryService.class));
        assertThrows(com.aistock.common.BusinessException.class, () -> controller.window("HK00700"));
    }
}
