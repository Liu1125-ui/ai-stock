package com.aistock.market.refresh;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aistock.market.calendar.CalendarRecords;
import com.aistock.market.calendar.CalendarService;
import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.quotation.RawBar;
import com.aistock.market.quotation.TradingDay;
import com.aistock.market.version.MarketVersionRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TushareClosePublisherTest {
    private static final String STOCK = "SZ000001";
    private static final LocalDate FRIDAY = LocalDate.parse("2026-12-04");
    private static final LocalDate MONDAY = FRIDAY.plusDays(3);
    private static final Instant FETCHED = Instant.parse("2026-12-07T12:01:00Z");
    private static final String HASH = "a".repeat(64);
    private final TushareCloseLedger ledger = mock(TushareCloseLedger.class);
    private final CalendarService calendar = mock(CalendarService.class);
    private final MarketVersionRepository versions = mock(MarketVersionRepository.class);
    private final PublicationService publication = mock(PublicationService.class);

    @Test
    void appendsOnlyAllowlistedStockWithVerifiedWeekendAndPinsRevision() {
        seed(STOCK, true, true);
        when(ledger.closeHead("SZ000006")).thenReturn(Optional.empty());

        job(true, "SZ000001,SZ000006").tick();

        var capture = ArgumentCaptor.forClass(MarketCandidate.class);
        verify(publication).publishTushareClose(capture.capture());
        var candidate = capture.getValue();
        assertEquals(STOCK, candidate.instrumentId());
        assertEquals("tushare", candidate.provider());
        assertEquals(4L, candidate.expectedRevision());
        assertEquals(FETCHED, candidate.fetchedAt());
        assertEquals("tushare-close-2026-12-07-SZ000001", candidate.operationId());
        assertEquals(List.of(bar(FRIDAY), bar(MONDAY)), candidate.bars());
        assertEquals(List.of(new TradingDay(FRIDAY, true), new TradingDay(FRIDAY.plusDays(1), false),
                new TradingDay(FRIDAY.plusDays(2), false), new TradingDay(MONDAY, true)), candidate.calendar());
        assertFalse(candidate.displayNameVerified());
        assertEquals("UNKNOWN", candidate.listingStatus());
        verify(ledger, never()).closeHead("SH600021");
    }

    @Test
    void missingBarOrUnverifiedCalendarLeavesTheExistingHeadAlone() {
        seed(STOCK, false, false);
        seed("SZ000006", true, false);
        job(true, "SZ000001,SZ000006").tick();
        verifyNoInteractions(publication);
    }

    @Test
    void retryAfterLocalFailureReusesOperationAndOtherStocksCanStillPublish() {
        seed(STOCK, true, true);
        seed("SZ000006", true, true);
        when(publication.publishTushareClose(argThat(c -> c != null && c.instrumentId().equals(STOCK))))
                .thenThrow(new IllegalStateException("temporary failure")).thenReturn(null);
        var job = job(true, "SZ000001,SZ000006");
        job.tick();
        job.tick();
        var capture = ArgumentCaptor.forClass(MarketCandidate.class);
        verify(publication, times(4)).publishTushareClose(capture.capture());
        var candidates = capture.getAllValues();
        assertEquals(candidates.get(0), candidates.get(2));
        assertEquals(candidates.get(1), candidates.get(3));
        assertNotEquals(candidates.get(0).instrumentId(), candidates.get(1).instrumentId());
    }

    @Test
    void disabledOrAlreadyCurrentDoesNotPublish() {
        job(false, STOCK).tick();
        verifyNoInteractions(ledger, publication);
        when(ledger.closeHead(STOCK)).thenReturn(Optional.of(new TushareCloseLedger.CloseHead("v", 5,
                "Ping An", MONDAY, HASH, "tushare")));
        when(ledger.nextCloseBar(STOCK, MONDAY, MONDAY)).thenReturn(Optional.empty());
        job(true, STOCK).tick();
        verifyNoInteractions(publication, versions, calendar);
    }

    @Test
    void fullMarketPublicationUsesActiveVerifiedCatalogueAndSkipsNonEquityCodes() {
        seed(STOCK, true, true);
        when(ledger.directory()).thenReturn(Set.of("SZ000001", "SZ000006", "HK00700"));
        when(ledger.closeHead("SZ000006")).thenReturn(Optional.empty());
        fullJob(true, "", true).tick();
        verify(ledger).closeHead("SZ000001");
        verify(ledger).closeHead("SZ000006");
        verify(ledger, never()).closeHead("HK00700");
        verify(publication).publishTushareClose(any(MarketCandidate.class));
    }

    @Test
    void baostockBaseHistoryCreatesANewTushareHeadAtRevisionZero() {
        seed(STOCK, true, true);
        when(ledger.closeHead(STOCK)).thenReturn(Optional.of(new TushareCloseLedger.CloseHead("base-" + STOCK, 7,
                "Example stock", FRIDAY, HASH, "baostock")));
        job(true, STOCK).tick();
        var capture = ArgumentCaptor.forClass(MarketCandidate.class);
        verify(publication).publishTushareClose(capture.capture());
        assertEquals(0L, capture.getValue().expectedRevision());
        assertEquals("tushare", capture.getValue().provider());
    }

    private void seed(String stock, boolean hasBar, boolean verified) {
        var version = "base-" + stock;
        when(ledger.closeHead(stock)).thenReturn(Optional.of(new TushareCloseLedger.CloseHead(version, 4,
                "Example stock", FRIDAY, HASH, "tushare")));
        when(ledger.nextCloseBar(stock, FRIDAY, MONDAY)).thenReturn(Optional.of(
                new TushareCloseLedger.StagedClose(MONDAY, FETCHED, HASH, hasBar ? bar(MONDAY) : null)));
        when(versions.bars(version)).thenReturn(List.of(bar(FRIDAY)));
        when(versions.calendar(version)).thenReturn(List.of(new TradingDay(FRIDAY, true)));
        if (verified) {
            var days = List.of(new CalendarRecords.Day(FRIDAY.plusDays(1), false),
                    new CalendarRecords.Day(FRIDAY.plusDays(2), false), new CalendarRecords.Day(MONDAY, true));
            when(calendar.covering(FRIDAY.plusDays(1), MONDAY)).thenReturn(Optional.of(new CalendarRecords.Snapshot(
                    UUID.randomUUID(), new CalendarRecords.Candidate("baostock", FRIDAY.plusDays(1), MONDAY,
                            FETCHED, CalendarService.hash(days), days))));
        }
    }

    private RawBar bar(LocalDate day) {
        return new RawBar(day, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.ONE, BigDecimal.ONE, 1, null);
    }

    private TushareClosePublisher job(boolean enabled, String scope) {
        return new TushareClosePublisher(ledger, calendar, versions, publication,
                Clock.fixed(FETCHED, ZoneOffset.UTC), enabled, scope);
    }

    private TushareClosePublisher fullJob(boolean enabled, String canary, boolean publishAll) {
        return new TushareClosePublisher(ledger, calendar, versions, publication,
                Clock.fixed(FETCHED, ZoneOffset.UTC), enabled, canary, publishAll);
    }
}
