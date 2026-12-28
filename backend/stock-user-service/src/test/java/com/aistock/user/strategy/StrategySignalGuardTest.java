package com.aistock.user.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aistock.user.strategy.StrategySignalGuard.Input;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T04/T05 / B01—B05：策略状态、版本、时效、日历未知与重复委托守卫测试。 */
class StrategySignalGuardTest {
    private static final LocalDate DEC_28 = LocalDate.of(2026, 12, 28);
    private static final LocalDate DEC_29 = LocalDate.of(2026, 12, 29);

    private static Input base() {
        return new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"),
                List.of(DEC_28), true);
    }

    @Test
    void allowsActiveSameVersionTriggeredFreshSignal() {
        var r = StrategySignalGuard.check(base());
        assertTrue(r.allowed());
        assertEquals("OK", r.code());
    }

    @Test
    void blocksPausedArchivedAndDraftStrategies() {
        assertEquals("STRATEGY_PAUSED", StrategySignalGuard.check(new Input(
                "PAUSED", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
        assertEquals("STRATEGY_ARCHIVED", StrategySignalGuard.check(new Input(
                "ARCHIVED", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
        assertEquals("STRATEGY_NOT_ACTIVE", StrategySignalGuard.check(new Input(
                "DRAFT", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
    }

    @Test
    void blocksOldVersionSupersededAndNonTriggeredSignals() {
        assertEquals("SIGNAL_VERSION_OUTDATED", StrategySignalGuard.check(new Input(
                "ACTIVE", 3, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
        assertEquals("SIGNAL_SUPERSEDED", StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, true,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
        assertEquals("SIGNAL_NOT_EXECUTABLE", StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "RISK_LIMITED", "BUY", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
        assertEquals("SIGNAL_DIRECTION_INVALID", StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "CONFLICT", DEC_28, false,
                null, null, DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true)).code());
    }

    @Test
    void blocksAlreadyOrderedAndCancelledOrderReuse() {
        var active = StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                "11111111-2222-3333-4444-555555555555", "PENDING",
                DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true));
        assertFalse(active.allowed());
        assertEquals("SIGNAL_ALREADY_ORDERED", active.code());

        var closed = StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                "11111111-2222-3333-4444-555555555555", "CANCELLED",
                DEC_28, Instant.parse("2026-12-28T14:00:00Z"), List.of(DEC_28), true));
        assertFalse(closed.allowed());
        assertEquals("SIGNAL_ORDER_CLOSED", closed.code());
    }

    @Test
    void enforcesNextTradingDayCutoffAndCalendarUnknownSafety() {
        // Before 09:30 Asia/Shanghai on Dec 29 (01:00Z = 09:00 CST) -> allowed
        var beforeOpen = StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_29, Instant.parse("2026-12-29T01:00:00Z"), List.of(DEC_28, DEC_29), true));
        assertTrue(beforeOpen.allowed());
        assertEquals(DEC_29, beforeOpen.expiresAfterDate());

        // At 09:30 Asia/Shanghai on Dec 29 (01:30Z = 09:30 CST) -> expired
        var afterOpen = StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_29, Instant.parse("2026-12-29T01:30:00Z"), List.of(DEC_28, DEC_29), true));
        assertFalse(afterOpen.allowed());
        assertEquals("SIGNAL_EXPIRED", afterOpen.code());

        // Calendar does not cover through today after signalDate -> block instead of guessing Mon-Fri
        var unknown = StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", DEC_28, false,
                null, null, DEC_29, Instant.parse("2026-12-29T01:00:00Z"), List.of(DEC_28), false));
        assertFalse(unknown.allowed());
        assertTrue(unknown.calendarUnknown());
        assertEquals("CALENDAR_UNKNOWN", unknown.code());

        // Weekend with calendar confirming no trading day between Fri Dec 25 and Sun Dec 27 -> allowed
        var weekend = StrategySignalGuard.check(new Input(
                "ACTIVE", 2, 2, "TRIGGERED", "BUY", LocalDate.of(2026, 12, 25), false,
                null, null, LocalDate.of(2026, 12, 27), Instant.parse("2026-12-27T08:00:00Z"),
                List.of(LocalDate.of(2026, 12, 25)), true));
        assertTrue(weekend.allowed());
    }
}
