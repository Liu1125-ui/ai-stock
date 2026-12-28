package com.aistock.market.quotation;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** HKEX SEHK CT/075/25 and HK government 2027 gazette P2026051400300.
 * Weekday closures only. Early closes still produce daily bars.
 */
public final class HongKongSessions {
    private static final Set<Integer> CLOSED = Set.of(
        20260101,20260217,20260218,20260219,20260403,20260406,20260407,
        20260501,20260525,20260619,20260701,20261001,20261019,20261225,
        20270101,20270208,20270209,20270326,20270329,20270405,20270513,
        20270609,20270701,20270916,20271001,20271008,20271227);

    public static List<TradingDay> through(LocalDate end) {
        LocalDate start=end.minusDays(29);
        if(start.getYear()<2026 || end.getYear()>2027) return List.of();
        return start.datesUntil(end.plusDays(1)).map(day -> {
            int key=day.getYear()*10000+day.getMonthValue()*100+day.getDayOfMonth();
            return new TradingDay(day,day.getDayOfWeek().getValue()<=5 && !CLOSED.contains(key));
        }).toList();
    }
}