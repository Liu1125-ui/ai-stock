package com.aistock.user.strategy;

import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.LocalDate;
import java.util.List;

public final class StrategyAvailability {
    private StrategyAvailability() {}

    public static long sellable(List<Trade> rows, String id, LocalDate day, long reserved) {
        long available = 0;
        for (var trade : rows) {
            if (trade.voided() || !id.equals(trade.id()) || trade.date().isAfter(day)) continue;
            if (trade.qty() > 0 && trade.date().equals(day)) continue;
            available += trade.qty();
        }
        return Math.max(0, available - reserved);
    }
}
