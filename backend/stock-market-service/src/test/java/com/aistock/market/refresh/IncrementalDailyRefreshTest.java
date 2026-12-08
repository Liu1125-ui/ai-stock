package com.aistock.market.refresh;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.Publication;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.quotation.RawBar;
import com.aistock.market.quotation.TradingDay;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IncrementalDailyRefreshTest {
    private static final String STOCK = "SH600016";
    private static final LocalDate FIRST = LocalDate.parse("2026-06-10");
    private static final LocalDate PREVIOUS = FIRST.plusDays(1);
    private static final LocalDate TARGET = PREVIOUS.plusDays(1);
    private static final Instant NOW = Instant.parse("2026-06-13T00:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final RefreshRepository repository = mock(RefreshRepository.class);
    private final PublicationService publisher = mock(PublicationService.class);
    private final MarketCollector collector = mock(MarketCollector.class);
    private final RefreshService service = new RefreshService(repository, publisher, collector, clock);
    private final RefreshRequest request =
            new RefreshRequest("op", STOCK, TARGET, NOW.plusSeconds(60), null, null, true);

    @BeforeEach
    void seed() {
        when(repository.currentHead(STOCK)).thenReturn(new RefreshRepository.Head("old-version", 7, FIRST, PREVIOUS));
        when(repository.incrementBase("old-version")).thenReturn(
                new RefreshRepository.IncrementBase(List.of(bar(FIRST), bar(PREVIOUS)),
                        List.of(day(FIRST, true), day(PREVIOUS, true))));
        when(repository.finish(any(), eq(NOW))).thenAnswer(call -> call.getArgument(0));
        when(publisher.publish(any(), eq(request.leaseUntil()), eq(clock), eq("old-version")))
                .thenReturn(new Publication("op", "new-version", "AVAILABLE", false, 8));
    }

    @Test
    void downloadsOnlyOverlapAndNewBarsAndPublishesFullHistory() {
        source(List.of(bar(PREVIOUS), bar(TARGET)), true);
        assertEquals("AVAILABLE", service.refresh(request).state());
        verify(collector).collect("op", STOCK, PREVIOUS, TARGET);
        var saved = published();
        assertEquals(List.of(bar(FIRST), bar(PREVIOUS), bar(TARGET)), saved.bars());
        assertEquals(List.of(day(FIRST, true), day(PREVIOUS, true), day(TARGET, true)), saved.calendar());
        assertEquals(7L, saved.expectedRevision());
    }

    @Test
    void retainsLatestBarAcrossAConfirmedNonTradingDay() {
        source(List.of(bar(PREVIOUS)), false);
        assertEquals("AVAILABLE", service.refresh(request).state());
        var saved = published();
        assertEquals(List.of(bar(FIRST), bar(PREVIOUS)), saved.bars());
        assertEquals(day(TARGET, false), saved.calendar().get(2));
    }

    @Test
    void rejectsAnOpenDayWithoutABarAndKeepsCurrentVersion() {
        source(List.of(bar(PREVIOUS)), true);
        assertEquals("MARKET_DATA_INCOMPLETE", service.refresh(request).errorCode());
        verifyNoInteractions(publisher);
        verify(repository).failure(STOCK, 7, "MARKET_DATA_INCOMPLETE");
    }

    private MarketCandidate published() {
        var capture = ArgumentCaptor.forClass(MarketCandidate.class);
        verify(publisher).publish(capture.capture(), eq(request.leaseUntil()), eq(clock), eq("old-version"));
        return capture.getValue();
    }

    private void source(List<RawBar> bars, boolean open) {
        var candidate = new MarketCandidate("op", STOCK, STOCK, STOCK, false, "UNKNOWN", "baostock", "RAW",
                NOW, "source", "a".repeat(64), bars, List.of(day(PREVIOUS, true), day(TARGET, open)), null);
        when(collector.collect("op", STOCK, PREVIOUS, TARGET))
                .thenReturn(new MarketCollector.Collected("op", "AVAILABLE", candidate, null));
    }

    private RawBar bar(LocalDate date) {
        var p = BigDecimal.TEN;
        return new RawBar(date, p, p, p, p, p, p, 1, null);
    }

    private TradingDay day(LocalDate date, boolean open) {
        return new TradingDay(date, open);
    }
}
