package com.aistock.user.strategy;

import java.time.LocalDate;
import java.util.List;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StrategyAvailabilityTest {
    @Test void subtractTodayPurchasesAndReservationsOnce() {
        var today = LocalDate.of(2026,12,28);
        var rows = List.of(new Trade("SZ300921",today.minusDays(3),300,1000,500),
                new Trade("SZ300921",today,100,1000,500),
                new Trade("SZ300921",today,-50,1000,500),
                new Trade("SZ300921",today.plusDays(1),-100,1000,500),
                new Trade(5,"SZ300921",today,-80,1000,500,"",true),
                new Trade("SH600030",today,-100,1000,500));
        assertEquals(150,StrategyAvailability.sellable(rows,"SZ300921",today,100));
        assertEquals(0,StrategyAvailability.sellable(rows,"SZ300921",today,300));
    }
}
