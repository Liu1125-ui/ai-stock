package com.aistock.market.refresh;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aistock.market.calendar.CalendarRecords;
import com.aistock.market.calendar.CalendarService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TushareCloseScheduleTest {
    private static final LocalDate DAY = LocalDate.parse("2026-12-04");
    private static final Instant NOW = Instant.parse("2026-12-04T12:01:00Z");
    private final CalendarService calendar = mock(CalendarService.class);
    private final TushareCloseLedger ledger = mock(TushareCloseLedger.class);
    private final TushareDailyBatchClient source = mock(TushareDailyBatchClient.class);

    @Test
    void noExternalRequestBeforeConfiguredFirstClose() {
        job(NOW.minusSeconds(120)).tick();
        verifyNoInteractions(calendar, ledger, source);
    }

    @Test
    void verifiedSessionAndClaimNeededBeforeFetching() {
        when(calendar.covering(DAY, DAY)).thenReturn(openCalendar());
        when(source.configured()).thenReturn(true);
        when(ledger.claim(DAY, NOW)).thenReturn(Optional.empty());
        job(NOW).tick();
        verify(ledger).claim(DAY, NOW);
        verify(source, never()).collect(any(), anySet());
    }

    @Test
    void authenticationFailureFinishesClaimWithoutSchedulingRetry() {
        when(calendar.covering(DAY, DAY)).thenReturn(openCalendar());
        when(source.configured()).thenReturn(true);
        var attempt = new TushareCloseLedger.Attempt(DAY, UUID.randomUUID().toString(), 1);
        when(ledger.claim(DAY, NOW)).thenReturn(Optional.of(attempt));
        when(ledger.directory()).thenReturn(Set.of("SH600021"));
        when(source.collect(DAY, Set.of("SH600021"))).thenThrow(
                new TushareDailyBatchClient.Failure("TUSHARE_AUTH_REJECTED", false));
        job(NOW).tick();
        verify(ledger).fail(attempt, NOW, "TUSHARE_AUTH_REJECTED", false);
    }

    @Test
    void validatesCodeDateAndAmountUnits() throws Exception {
        var json = new ObjectMapper().readTree("""
                {"code":0,"data":{"fields":["ts_code","trade_date","open","high","low","close","vol","amount"],
                "items":[["600021.SH","20261204",10,12,9,11,12.34,10.5]]}}
                """);
        var batch = TushareDailyBatchClient.normalize(json, DAY, Set.of("SH600021"));
        assertEquals(1, batch.rows());
        assertTrue(batch.json().contains("1234"));
        assertTrue(batch.json().contains("10500"));
        assertEquals("TUSHARE_BATCH_INVALID", assertThrows(TushareDailyBatchClient.Failure.class,
                () -> TushareDailyBatchClient.normalize(json, DAY.minusDays(1), Set.of("SH600021"))).code());
    }

    private Optional<CalendarRecords.Snapshot> openCalendar() {
        return Optional.of(new CalendarRecords.Snapshot(UUID.randomUUID(),
                new CalendarRecords.Candidate("baostock", DAY, DAY, NOW, "test",
                        List.of(new CalendarRecords.Day(DAY, true)))));
    }

    private TushareCloseSchedule job(Instant time) {
        return new TushareCloseSchedule(calendar, ledger, source, Clock.fixed(time, ZoneOffset.UTC), true,
                DAY.toString(), 20);
    }
}
