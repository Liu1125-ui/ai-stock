package com.aistock.user.watchlist;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.aistock.common.ApiResponse;
import com.aistock.user.position.PositionRecords.PositionBook;
import com.aistock.user.position.PositionRecords.PositionView;
import com.aistock.user.position.PositionService;
import com.aistock.user.session.Identity;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class PositionSignalsServiceTest {
    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UsernamePasswordAuthenticationToken AUTH =
            new UsernamePasswordAuthenticationToken(new Identity(USER_ID, "USER", false, 1L), null, List.of());

    private static MomentumSignalsClient.StockSignal signal(
            String id, String close, String high20, String dd20, String ma20, String rsi,
            boolean jump, String jumpDate, List<String> weak) {
        return new MomentumSignalsClient.StockSignal(
                id, "测试股", "MAIN", false, "2026-12-25", true, null,
                close, "-2.00", "-5.00", "-6.00", "-8.00", "2.00",
                "120000000", "1.2", "10.00", "10.50", ma20, "9.00",
                "-0.1", "0.0", "-0.2", rsi, high20, "12.00", dd20, dd20,
                jump, jumpDate, 35, "NORMAL", List.of(), List.of(), weak);
    }

    @Test
    void triggersStopLossAndMaBreakOnRealHolding() {
        var positions = mock(PositionService.class);
        var storage = mock(PersonalStorage.class);
        var orders = mock(SimulationOrders.class);
        var watch = mock(WatchlistRepository.class);
        var market = mock(MomentumSignalsClient.class);
        when(positions.list(any())).thenReturn(new PositionBook("1", List.of(
                new PositionView("p1", "SH600030", "100", "10.00", "1", Instant.now(), Instant.now()))));
        when(market.batch(any(), eq("tok"))).thenReturn(ApiResponse.success(
                new MomentumSignalsClient.BatchResponse("DONE", "2026-12-25", "RAW",
                        Map.of("SH600030", signal("SH600030", "9.00", "10.50", "14.29", "9.80", "35.00", false, null, List.of("BREAK_MA20")))),
                "trace"));

        var svc = new PositionSignalsService(positions, storage, orders, watch, market, "tok");
        var resp = svc.evaluate(AUTH, "REAL");
        assertEquals(1, resp.counts().high());
        var item = resp.items().get(0);
        assertEquals("HIGH", item.level());
        assertEquals("-10.00", item.profitPct());
        assertTrue(item.triggers().stream().anyMatch(t -> "STOP_LOSS".equals(t.code())));
        assertTrue(item.triggers().stream().anyMatch(t -> "BREAK_MA20".equals(t.code())));
    }

    @Test
    void marksAbnormalJumpAsReviewWithoutBlindStopLoss() {
        var positions = mock(PositionService.class);
        var market = mock(MomentumSignalsClient.class);
        when(positions.list(any())).thenReturn(new PositionBook("1", List.of(
                new PositionView("p1", "SH600030", "100", "10.00", "1", Instant.now(), Instant.now()))));
        when(market.batch(any(), eq("tok"))).thenReturn(ApiResponse.success(
                new MomentumSignalsClient.BatchResponse("DONE", "2026-12-25", "RAW",
                        Map.of("SH600030", signal("SH600030", "8.00", "10.50", "23.81", "9.80", "35.00", true, "2026-12-24", List.of("BREAK_MA20")))),
                "trace"));

        var svc = new PositionSignalsService(positions, mock(PersonalStorage.class), mock(SimulationOrders.class),
                mock(WatchlistRepository.class), market, "tok");
        var resp = svc.evaluate(AUTH, "REAL");
        assertEquals(1, resp.counts().review());
        assertEquals(0, resp.counts().high());
        assertEquals("ABNORMAL_JUMP", resp.items().get(0).triggers().get(0).code());
    }

    @Test
    void deductsFrozenSellSharesForSimulationAndKeepsWatchNeutral() {
        var storage = mock(PersonalStorage.class);
        var orders = mock(SimulationOrders.class);
        var watch = mock(WatchlistRepository.class);
        var market = mock(MomentumSignalsClient.class);
        when(storage.tradeRows(USER_ID.toString())).thenReturn(List.of(
                new PersonalStorage.Trade(1, "SH600030", LocalDate.of(2026, 12, 1), 300, 1000, 500, "", false, null)));
        when(orders.list(AUTH)).thenReturn(List.of(
                new SimulationOrders.Order("o1", "SH600030", -1, 100, 1200, 0, 0, "PENDING", "WAIT", "wait",
                        LocalDate.of(2026, 12, 24), null, null, null, null, null, Instant.now(), Instant.now())));
        when(market.batch(any(), eq("tok"))).thenReturn(ApiResponse.success(
                new MomentumSignalsClient.BatchResponse("DONE", "2026-12-25", "RAW",
                        Map.of("SH600030", signal("SH600030", "12.50", "12.50", "0.00", "11.00", "76.00", false, null, List.of("RSI_OVERBOUGHT")))),
                "trace"));

        var svc = new PositionSignalsService(mock(PositionService.class), storage, orders, watch, market, "tok");
        var sim = svc.evaluate(AUTH, "SIM");
        assertEquals("300", sim.items().get(0).quantity());
        assertEquals("100", sim.items().get(0).frozenSellQty());
        assertEquals("200", sim.items().get(0).availableSellQty());
        assertTrue(sim.items().get(0).triggers().stream().anyMatch(t -> "TAKE_PROFIT".equals(t.code())));

        when(watch.list(USER_ID, 1, 100)).thenReturn(new WatchlistPage(
                List.of(new WatchlistItem("SH600030", Instant.now())), 1, 100, 1));
        var watchResp = svc.evaluate(AUTH, "WATCH");
        assertFalse(watchResp.items().get(0).owned());
        assertEquals("WATCH", watchResp.items().get(0).level());
        assertTrue(watchResp.items().get(0).triggers().stream().noneMatch(t -> "STOP_LOSS".equals(t.code()) || "TAKE_PROFIT".equals(t.code())));
    }

    @Test
    void degradesGracefullyWhenMarketServiceFails() {
        var positions = mock(PositionService.class);
        var market = mock(MomentumSignalsClient.class);
        when(positions.list(any())).thenReturn(new PositionBook("1", List.of(
                new PositionView("p1", "SH600030", "100", "10.00", "1", Instant.now(), Instant.now()))));
        when(market.batch(any(), anyString())).thenThrow(new RuntimeException("offline"));

        var svc = new PositionSignalsService(positions, mock(PersonalStorage.class), mock(SimulationOrders.class),
                mock(WatchlistRepository.class), market, "tok");
        var resp = svc.evaluate(AUTH, "REAL");
        assertTrue(resp.marketUnavailable());
        assertEquals(1, resp.items().size());
        assertEquals("UNAVAILABLE", resp.items().get(0).level());
    }
}
