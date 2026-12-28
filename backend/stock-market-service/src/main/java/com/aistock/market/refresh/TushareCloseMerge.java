package com.aistock.market.refresh;

import com.aistock.market.quotation.RawBar;
import com.aistock.market.quotation.TradingDay;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Prepare a new immutable version from one close bar. The close bar is
 * validated against the same RAW basis; with full-market fallback enabled the
 * base history may come from BaoStock while the appended close comes from
 * Tushare (cross-source close fallback, verified by date/OHLC/volume checks).
 */
public final class TushareCloseMerge {
    private TushareCloseMerge() {}

    public enum State { READY, HISTORY_NOT_READY, ALREADY_COVERED, MISSING_DAILY_ROW, CALENDAR_UNVERIFIED, HISTORY_GAP }

    public record Result(State state, List<RawBar> bars, List<TradingDay> calendar) {}

    public static Result append(List<RawBar> history, List<TradingDay> priorCalendar, LocalDate target,
            RawBar daily, List<TradingDay> verified) {
        if (history.isEmpty()) return stopped(State.HISTORY_NOT_READY);
        var last = history.get(history.size() - 1).date();
        if (!target.isAfter(last)) return stopped(State.ALREADY_COVERED);
        if (daily == null) return stopped(State.MISSING_DAILY_ROW);
        if (!target.equals(daily.date()) || daily.tradeStatus() != 1) return stopped(State.CALENDAR_UNVERIFIED);
        if (!completeHistory(history, priorCalendar)) return stopped(State.HISTORY_GAP);

        var previousFlags = new HashMap<LocalDate, Boolean>();
        priorCalendar.forEach(day -> previousFlags.put(day.date(), day.open()));
        var combined = new ArrayList<>(priorCalendar.stream().filter(day -> !day.date().isAfter(last)).toList());
        var expected = last.plusDays(1);
        for (var day : verified) {
            if (day.date().isBefore(expected) || day.date().isAfter(target) || !day.date().equals(expected)) {
                return stopped(State.CALENDAR_UNVERIFIED);
            }
            Boolean known = previousFlags.get(day.date());
            if (known != null && known != day.open()) return stopped(State.CALENDAR_UNVERIFIED);
            if (day.open() && !day.date().equals(target)) return stopped(State.HISTORY_GAP);
            if (day.date().equals(target) && !day.open()) return stopped(State.CALENDAR_UNVERIFIED);
            combined.add(day);
            expected = expected.plusDays(1);
        }
        if (!expected.equals(target.plusDays(1))) return stopped(State.CALENDAR_UNVERIFIED);
        var bars = new ArrayList<>(history);
        bars.add(daily);
        return new Result(State.READY, List.copyOf(bars), List.copyOf(combined));
    }

    private static boolean completeHistory(List<RawBar> history, List<TradingDay> calendar) {
        var expected = history.get(0).date();
        int bar = 0;
        for (var day : calendar) {
            if (!day.date().equals(expected)) return false;
            if (day.open()) {
                if (bar >= history.size() || !day.date().equals(history.get(bar).date())) return false;
                bar++;
            }
            expected = expected.plusDays(1);
        }
        return bar == history.size();
    }

    private static Result stopped(State state) {
        return new Result(state, List.of(), List.of());
    }
}
