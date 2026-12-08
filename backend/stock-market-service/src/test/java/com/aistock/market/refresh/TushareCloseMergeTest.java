package com.aistock.market.refresh;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.market.quotation.RawBar;
import com.aistock.market.quotation.TradingDay;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class TushareCloseMergeTest {
    private static final LocalDate FRIDAY = LocalDate.parse("2026-12-04");
    private static final LocalDate MONDAY = FRIDAY.plusDays(3);

    @Test
    void appendsOneSessionAfterVerifiedWeekendWithoutMutatingHistory() {
        var old = bar(FRIDAY);
        var prior = List.of(old);
        var calendar = List.of(day(FRIDAY, true));
        var result = TushareCloseMerge.append(prior, calendar, MONDAY, bar(MONDAY),
                List.of(day(FRIDAY.plusDays(1), false), day(FRIDAY.plusDays(2), false), day(MONDAY, true)));
        assertEquals(TushareCloseMerge.State.READY, result.state());
        assertEquals(List.of(old, bar(MONDAY)), result.bars());
        assertEquals(4, result.calendar().size());
        assertEquals(List.of(old), prior);
        assertEquals(1, calendar.size());
    }

    @Test
    void holdsOldVersionWhenARequiredOpenDayIsMissing() {
        var result = TushareCloseMerge.append(List.of(bar(FRIDAY)), List.of(day(FRIDAY, true)),
                MONDAY.plusDays(1), bar(MONDAY.plusDays(1)), List.of(day(FRIDAY.plusDays(1), false),
                        day(FRIDAY.plusDays(2), false), day(MONDAY, true), day(MONDAY.plusDays(1), true)));
        assertEquals(TushareCloseMerge.State.HISTORY_GAP, result.state());
        assertTrue(result.bars().isEmpty());
    }

    @Test
    void absentTodayDoesNotEraseHistoryAndSameDayIsNotAppendedAgain() {
        var prior = List.of(bar(FRIDAY));
        var calendar = List.of(day(FRIDAY, true));
        assertEquals(TushareCloseMerge.State.MISSING_DAILY_ROW,
                TushareCloseMerge.append(prior, calendar, MONDAY, null, List.of()).state());
        assertEquals(TushareCloseMerge.State.ALREADY_COVERED,
                TushareCloseMerge.append(prior, calendar, FRIDAY, bar(FRIDAY), List.of()).state());
    }

    @Test
    void refusesUnknownAndConflictingCalendarEvidence() {
        var prior = List.of(bar(FRIDAY));
        var calendar = List.of(day(FRIDAY, true), day(FRIDAY.plusDays(1), false), day(FRIDAY.plusDays(2), false));
        assertEquals(TushareCloseMerge.State.CALENDAR_UNVERIFIED, TushareCloseMerge.append(
                prior, calendar, MONDAY, bar(MONDAY), List.of(day(MONDAY, true))).state());
        assertEquals(TushareCloseMerge.State.CALENDAR_UNVERIFIED, TushareCloseMerge.append(
                prior, calendar, MONDAY, bar(MONDAY), List.of(day(FRIDAY.plusDays(1), true),
                        day(FRIDAY.plusDays(2), false), day(MONDAY, true))).state());
    }

    private RawBar bar(LocalDate date) {
        var value = BigDecimal.TEN;
        return new RawBar(date, value, value, value, value, value, value, 1, null);
    }

    private TradingDay day(LocalDate date, boolean open) {
        return new TradingDay(date, open);
    }
}
