package com.aistock.scheduler.strategy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class StrategyEvalPlanTest {
    @Test
    void checksOnlyAfterShanghaiCloseScheduleAndDefersWhenCalendarIsMissing() {
        assertEquals(0, callsAt("2026-12-28T12:59:59Z", true));
        assertEquals(1, callsAt("2026-12-28T13:00:00Z", true));
        assertEquals(0, callsAt("2026-12-28T13:00:00Z", false));
        assertEquals(0, callsAt("2026-12-28T13:00:00Z", null));
        assertEquals(0, callsAt("2026-12-27T13:00:00Z", true));
    }

    private int callsAt(String instant, Boolean opening) {
        var attempts = new AtomicInteger();
        var plan = new StrategyEvalPlan(true, 21, "http://localhost", "http://localhost", "fixture",
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), new ObjectMapper()) {
            @Override Boolean checkTradingDay(LocalDate date) {
                return opening;
            }

            @Override void triggerEvalBatch(LocalDate date) {
                assertEquals(LocalDate.of(2026, 12, 28), date);
                attempts.incrementAndGet();
            }
        };
        plan.tick();
        return attempts.get();
    }
}
