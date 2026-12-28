package com.aistock.scheduler.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CatalogueDailyBackfillTest {
    private final Instant now = Instant.parse("2026-12-04T08:30:00Z");
    private final CatalogueDailyBackfillRepository repository = mock(CatalogueDailyBackfillRepository.class);
    private final CatalogueDailyBackfillRepository.Cursor cursor =
            new CatalogueDailyBackfillRepository.Cursor("SH600021", 4, Instant.EPOCH);

    @Test
    void alternatesMarketsEvenWithOneFreeSlot() throws Exception {
        var sh = new CatalogueDailyBackfillRepository.Cursor("SH600021", 1, Instant.EPOCH);
        var sz = new CatalogueDailyBackfillRepository.Cursor("", 1, Instant.EPOCH);
        when(repository.cursor(2)).thenReturn(sh);
        when(repository.cursor(3)).thenReturn(sz);
        when(repository.pending()).thenReturn(11);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/instruments/daily-due", exchange -> {
            try (exchange) {
                String id = exchange.getRequestURI().getQuery().startsWith("after=SH999999&")
                        ? "SZ000001" : "SH600022";
                var bytes = new ObjectMapper().writeValueAsBytes(java.util.Map.of("code","OK","data",List.of(id)));
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var job = new CatalogueDailyBackfill(repository, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC),
                    "internal-test", "http://127.0.0.1:" + server.getAddress().getPort(), false, true, 1, 12);
            job.splitMarkets = true;
            job.tick();
            job.tick();
            var calls = inOrder(repository);
            calls.verify(repository).register(3, sz, List.of("SZ000001"), LocalDate.of(2026,12,3), now, 12);
            calls.verify(repository).register(2, sh, List.of("SH600022"), LocalDate.of(2026,12,3), now, 12);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void requestsOnlyAvailableCapacityAndUsesSavedPosition() throws Exception {
        when(repository.cursor(1)).thenReturn(cursor);
        when(repository.pending()).thenReturn(10);
        var request = new AtomicReference<String>();
        var server = server("""
                {"code":"OK","data":["SH600022","SH600023"]}
                """, request);
        try {
            scanner(server).tick();
            assertEquals("after=SH600021&limit=2:internal-test", request.get());
            verify(repository).register(eq(1), eq(cursor), eq(List.of("SH600022", "SH600023")),
                    eq(LocalDate.of(2026, 12, 3)), eq(now), eq(12));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void leavesSavedPositionWhenBatchIsOutOfOrder() throws Exception {
        when(repository.cursor(1)).thenReturn(cursor);
        var server = server("""
                {"code":"OK","data":["SH600023","SH600022"]}
                """, new AtomicReference<>());
        try {
            scanner(server).tick();
            verify(repository, never()).register(anyInt(), any(), any(), any(), any(), anyInt());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void skipsDiscoveryWhenExistingMarketTasksFillTheQueue() {
        when(repository.cursor(1)).thenReturn(cursor);
        when(repository.pending()).thenReturn(12);
        new CatalogueDailyBackfill(repository, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC),
                "internal-test", "", true, false, 6, 12).tick();
        verify(repository).cursor(1);
        verify(repository).pending();
        verifyNoMoreInteractions(repository);
    }

    @Test
    void sharesTheBatchBetweenIncrementAndBackfill() throws Exception {
        var incrementCursor = new CatalogueDailyBackfillRepository.Cursor("SH600008", 2, Instant.EPOCH);
        when(repository.cursor(2)).thenReturn(incrementCursor);
        when(repository.cursor(1)).thenReturn(cursor);
        var incrementQuery = new AtomicReference<String>();
        var backfillQuery = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        respond(server, "/daily-due", incrementQuery, "{\"code\":\"OK\",\"data\":[\"SH600009\"]}");
        respond(server, "/missing-daily", backfillQuery, "{\"code\":\"OK\",\"data\":[\"SH600022\"]}");
        server.start();
        try {
            new CatalogueDailyBackfill(repository, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC),
                    "internal-test", "http://127.0.0.1:" + server.getAddress().getPort(), true, true, 6, 12).tick();
            assertEquals("after=SH600008&limit=3&through=2026-12-03:internal-test", incrementQuery.get());
            assertEquals("after=SH600021&limit=5:internal-test", backfillQuery.get());
            verify(repository).register(2, incrementCursor, List.of("SH600009"), LocalDate.of(2026, 12, 3), now, 12);
            verify(repository).register(1, cursor, List.of("SH600022"), LocalDate.of(2026, 12, 3), now, 12);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void givesUnusedBackfillSlotsToDueStocksWithoutExceedingTheSharedLimit() throws Exception {
        var first = new CatalogueDailyBackfillRepository.Cursor("", 1, Instant.EPOCH);
        var next = new CatalogueDailyBackfillRepository.Cursor("SH600003", 2, Instant.EPOCH);
        when(repository.cursor(2)).thenReturn(first, next);
        when(repository.cursor(1)).thenReturn(
                new CatalogueDailyBackfillRepository.Cursor("SZ300001", 3, now.plusSeconds(500)));
        var queries = new java.util.ArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/instruments/daily-due", exchange -> {
            try (exchange) {
                String query = exchange.getRequestURI().getQuery();
                queries.add(query);
                String codes = query.startsWith("after=&") ? """
                        ["SH600001","SH600002","SH600003"]
                        """ : """
                        ["SH600004","SH600005","SH600006"]
                        """;
                var bytes = ("{\"code\":\"OK\",\"data\":" + codes + "}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            new CatalogueDailyBackfill(repository, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC),
                    "internal-test", "http://127.0.0.1:" + server.getAddress().getPort(), true, true, 6, 12).tick();
            assertEquals(List.of("after=&limit=3&through=2026-12-03",
                    "after=SH600003&limit=3&through=2026-12-03"), queries);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rollsWeekendTargetBackToFridayForDueCheck() throws Exception {
        // 2026-12-19T12:30:00Z is Saturday 20:30 Asia/Shanghai
        var saturdayNight = Instant.parse("2026-12-19T12:30:00Z");
        var incrementCursor = new CatalogueDailyBackfillRepository.Cursor("", 1, Instant.EPOCH);
        when(repository.cursor(2)).thenReturn(incrementCursor);
        var query = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        respond(server, "/daily-due", query, "{\"code\":\"OK\",\"data\":[\"SH600001\"]}");
        server.start();
        try {
            new CatalogueDailyBackfill(repository, new ObjectMapper(), Clock.fixed(saturdayNight, ZoneOffset.UTC),
                    "internal-test", "http://127.0.0.1:" + server.getAddress().getPort(), false, true, 6, 12).tick();
            assertEquals("after=&limit=6&through=2026-12-18:internal-test", query.get());
            verify(repository).register(2, incrementCursor, List.of("SH600001"),
                    LocalDate.of(2026, 12, 18), saturdayNight, 12);
        } finally {
            server.stop(0);
        }
    }

    private CatalogueDailyBackfill scanner(HttpServer server) {
        return new CatalogueDailyBackfill(repository, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC),
                "internal-test", "http://127.0.0.1:" + server.getAddress().getPort(), true, false, 6, 12);
    }

    private HttpServer server(String response, AtomicReference<String> request) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        respond(server, "/missing-daily", request, response);
        server.start();
        return server;
    }

    private void respond(HttpServer server, String endpoint, AtomicReference<String> request, String response) {
        server.createContext("/internal/v1/instruments" + endpoint, exchange -> {
            try (exchange) {
                request.set(exchange.getRequestURI().getQuery() + ":" +
                        exchange.getRequestHeaders().getFirst("X-Service-Token"));
                var bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
    }
}
