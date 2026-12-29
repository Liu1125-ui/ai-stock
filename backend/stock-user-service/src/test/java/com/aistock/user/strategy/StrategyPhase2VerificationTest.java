package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import com.aistock.user.backtest.BacktestEngine;
import com.aistock.user.backtest.BacktestRecords;
import com.aistock.user.watchlist.PersonalStorage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 覆盖第二阶段计划（C01—D08、F05、F08、T06—T15、T21—T22）全部关键边界与金额算术样例。 */
class StrategyPhase2VerificationTest {
    private static MarketBarSnapshot simpleBar(LocalDate date, long closeFen) {
        return new MarketBarSnapshot(
                "SH600036", date, "v1", false, false, false,
                closeFen, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, "银行", "2026-12-28"
        );
    }

    @Test
    void c01TrancheBudgetIncludesFeesAndMatchesExactPlanExample() {
        // Plan example: total budget 20,000 yuan, 40/30/20/10 -> batch 1 = 8,000 yuan at 44.22 yuan.
        var cfg = new TranchePlanConfig(2_000_000L, List.of(40, 30, 20, 10), 3, null);
        var first = StrategyEntryEngine.evaluateTranche(cfg, 0, 0, 0, 0, LocalDate.of(2026, 12, 28), 4_422L, "SH600036");
        assertTrue(first.eligible());
        assertEquals(800_000L, first.allocatedBudgetFen());
        assertEquals(100L, first.suggestedQty()); // 200 shares principal alone is 8,844 > 8,000.

        // Budget exactly equal to principal (4,422.00) cannot cover buy fee (5.04) -> 0 shares.
        assertEquals(0L, StrategyEntryEngine.maxAffordableLotQty("SH600036", 442_200L, 4_422L));
        // Budget covering principal + fee (4,422.00 + 5.04 = 4,427.04) -> 100 shares.
        assertEquals(100L, StrategyEntryEngine.maxAffordableLotQty("SH600036", 442_704L, 4_422L));
    }

    @Test
    void c02GridMultiLevelRepeatProtectionAndFloor() {
        var cfg = new GridPlanConfig(10_000L, "RATIO", 500, 4, 200_000L, 800_000L, 8_000L, false);
        var cross2 = StrategyEntryEngine.evaluateGrid(cfg, 8_900L, 0, 0, Set.of());
        assertTrue(cross2.triggered());
        assertEquals("GRID_1_2", cross2.tierKey());
        // Same day/price after executing levels 1 and 2 does not re-trigger.
        var repeat = StrategyEntryEngine.evaluateGrid(cfg, 8_900L, 400_000L, 0, Set.of(1, 2));
        assertFalse(repeat.triggered());
        // Below floor pauses buys.
        var belowFloor = StrategyEntryEngine.evaluateGrid(cfg, 7_900L, 0, 0, Set.of());
        assertTrue(belowFloor.pausedBelowFloor());
    }

    @Test
    void c03DcaAnchorsEveryNDaysAndFlagsMergedSameDayWithoutRollingPastEnd() {
        var openDays = List.of(
                LocalDate.of(2026, 12, 28),
                LocalDate.of(2026, 12, 29),
                LocalDate.of(2026, 12, 30),
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2027, 1, 4)
        );
        var every2 = new DcaPlanConfig("EVERY_N_DAYS", 2, "AMOUNT", 100_000L,
                LocalDate.of(2026, 12, 29), LocalDate.of(2027, 1, 4));
        var sched = StrategyEntryEngine.buildDcaSchedule(every2, openDays);
        assertEquals(List.of(LocalDate.of(2026, 12, 29), LocalDate.of(2026, 12, 31)),
                sched.stream().map(StrategyEntryEngine.DcaScheduleEntry::executionDate).toList());

        // Cross-year holiday weekend merges two weekly dates onto 2027-01-04 when endDate allows.
        var weeklyMerge = new DcaPlanConfig("WEEKLY", 5, "AMOUNT", 100_000L,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 4));
        var mergeSched = StrategyEntryEngine.buildDcaSchedule(weeklyMerge, openDays);
        assertEquals(1, mergeSched.size());
        assertEquals(LocalDate.of(2027, 1, 4), mergeSched.get(0).executionDate());
        assertTrue(mergeSched.get(0).rolledForward());

        // If no open trading day <= endDate after roll, do not emit past endDate.
        var clipped = new DcaPlanConfig("MONTHLY", 31, "AMOUNT", 100_000L,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31));
        assertTrue(StrategyEntryEngine.buildDcaSchedule(clipped, openDays).isEmpty());
    }

    @Test
    void c04C05C07ConditionsRejectNullsAndInvalidBuckets() {
        var missingDown = simpleBar(LocalDate.of(2026, 12, 28), 1000L);
        var downTree = new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                new ConditionLeaf("consecutiveDownDays", "LT", BigDecimal.valueOf(3), "DAYS", 5)))));
        assertEquals(StrategyConditionEvaluator.TriState.INDETERMINATE,
                StrategyConditionEvaluator.evaluate(downTree, missingDown, null).state());

        // Already above MA20 is NOT a crossover.
        var alreadyAbove = new MarketBarSnapshot("SH600036", LocalDate.of(2026, 12, 28), "v1", false, false, false,
                1050L, 1040L, new BigDecimal("10.5"), new BigDecimal("10.4"),
                new BigDecimal("10.0"), new BigDecimal("10.0"),
                new BigDecimal("0.3"), new BigDecimal("0.2"), new BigDecimal("0.2"), new BigDecimal("0.1"),
                new BigDecimal("60"), new BigDecimal("58"), new BigDecimal("1.2"), new BigDecimal("1.0"),
                1050L, 980L, 0, BigDecimal.ONE, "银行", "2026-12-28");
        assertEquals(Boolean.FALSE, StrategyEntryEngine.isMaCrossUp(alreadyAbove));
        assertEquals(Boolean.FALSE, StrategyEntryEngine.isBreakoutHigh20(alreadyAbove)); // equal to 20d high != breakout
        assertEquals(Boolean.FALSE, StrategyEntryEngine.isMacdGoldenCross(alreadyAbove));

        // Non-EQ op on BOOL field rejected.
        var badBoolTree = new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                new ConditionLeaf("ma5CrossMa20", "GT", BigDecimal.ZERO, "BOOL", 20)))));
        assertThrows(IllegalArgumentException.class, () -> StrategyConditionEvaluator.validateTree(badBoolTree));

        // Buckets reject duplicates, negatives, and unknown names.
        assertThrows(IllegalArgumentException.class, () -> StrategyEntryEngine.reconcileBuckets(100_000L,
                List.of(new BucketAllocation("CORE", 120, List.of()), new BucketAllocation("FLEXIBLE", -20, List.of())), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> StrategyEntryEngine.reconcileBuckets(100_000L,
                List.of(new BucketAllocation("CORE", 50, List.of()), new BucketAllocation("CORE", 50, List.of())), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> StrategyEntryEngine.reconcileBuckets(100_000L,
                List.of(new BucketAllocation("UNKNOWN", 100, List.of())), Set.of()));
    }

    @Test
    void d01D02D03D04D05D06D08ExitRoundingTrailingResetSignAndSellable() {
        var exitCfg = new ExitPlanConfig(
                20, 100, List.of(), 0, 8, null, 8, null,
                true, true, null, true, true, 10, false);

        // Unrounded profit ratio: cost 100,000 fen, close 119,996 fen -> +19.996% rounds to 20.00% display, must NOT trigger +20%.
        var nearTp = simpleBar(LocalDate.of(2026, 12, 28), 119_996L);
        var nearTpEval = StrategyExitEngine.evaluate(exitCfg, nearTp, 100, 100, 100_000L, 100,
                null, null, Set.of(), 1, null, false);
        assertFalse(nearTpEval.triggers().stream().anyMatch(t -> "TAKE_PROFIT".equals(t.ruleCode())));
        assertTrue(nearTpEval.pendingData()); // missing tech sell inputs surface pendingData honestly.

        // Trailing stop example: 10 -> 12 -> 11.04 (8% drawdown triggers exactly).
        var trailHit = simpleBar(LocalDate.of(2026, 12, 28), 1_104L);
        var trailEval = StrategyExitEngine.evaluate(exitCfg, trailHit, 100, 100, 1_000L, 100,
                1_200L, LocalDate.of(2026, 12, 24), Set.of(), 2, null, false);
        assertTrue(trailEval.triggers().stream().anyMatch(t -> "TRAILING_STOP".equals(t.ruleCode())));

        // Flat resets peak close & date.
        var flatEval = StrategyExitEngine.evaluate(exitCfg, trailHit, 0, 0, 0L, 0,
                1_200L, LocalDate.of(2026, 12, 24), Set.of(), 0, null, false);
        assertEquals(0L, flatEval.updatedPeakCloseFen());
        assertNull(flatEval.updatedPeakDate());

        // Stop-loss with zero sellable qty still resolves to actionable SELL alert (not swallowed).
        var slBar = simpleBar(LocalDate.of(2026, 12, 28), 920L);
        var slEval = StrategyExitEngine.evaluate(exitCfg, slBar, 100, 0, 1_000L, 100,
                null, null, Set.of(), 0, null, false);
        var slConflict = StrategyRiskEngine.resolveConflict(false, List.of(), slEval.triggers(), List.of(), 0);
        assertEquals("SELL", slConflict.outcome());
        assertEquals(0L, slConflict.cappedSellQty());

        // TIME_EXIT resolves to REVIEW (not swallowed into NONE) and dedupes via executedTierKeys.
        var timeEval = StrategyExitEngine.evaluate(exitCfg, simpleBar(LocalDate.of(2026, 12, 28), 1_010L),
                100, 100, 1_000L, 100, null, null, Set.of(), 10, null, false);
        assertEquals("REVIEW", StrategyRiskEngine.resolveConflict(false, List.of(), timeEval.triggers(), List.of(), 100).outcome());
        var timeDeduped = StrategyExitEngine.evaluate(exitCfg, simpleBar(LocalDate.of(2026, 12, 28), 1_010L),
                100, 100, 1_000L, 100, null, null, Set.of("TIME_MAX_10"), 12, null, false);
        assertFalse(timeDeduped.triggers().stream().anyMatch(t -> "TIME_EXIT".equals(t.ruleCode())));

        // STAR board odd-lot (<200 shares) forces all-at-once closeout.
        var starCfg = new ExitPlanConfig(10, 50, List.of(), 0, null, null, null, null,
                false, false, null, false, false, null, false);
        var starBar = new MarketBarSnapshot("SH688001", LocalDate.of(2026, 12, 28), "v1", false, false, false,
                1_200L, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, "科创", "2026-12-28");
        var starEval = StrategyExitEngine.evaluate(starCfg, starBar, 150, 150, 1_000L, 150,
                null, null, Set.of(), 2, null, false);
        assertEquals(150L, starEval.triggers().get(0).suggestedSellQty());

        // D08 / T14: 300 shares held incl. 100 bought today + 100 frozen => 100 sellable.
        var trades = List.of(
                new PersonalStorage.Trade(1, "SH600036", LocalDate.of(2026, 12, 25), 200, 4400, 500, "", false, null, "ORDER", "o1", null, null),
                new PersonalStorage.Trade(2, "SH600036", LocalDate.of(2026, 12, 28), 100, 4422, 504, "", false, null, "ORDER", "o2", null, null)
        );
        assertEquals(100L, StrategyAvailability.sellable(trades, "SH600036", LocalDate.of(2026, 12, 28), 100L));
    }

    @Test
    void drawdownTenPercentAndTwoDayCooldownWorkExactly() {
        var limits = new RiskLimitsConfig(100, 0, 100, null, null, null, null, 10, null, 2);
        var acct = new StrategyRiskEngine.AccountSnapshot(
                900_000L, 0L, 0L, true, Map.of(), Map.of(), null,
                0L, 0, 0, 1_000_000L, true, 0);
        var ddHit = StrategyRiskEngine.checkBuy(limits, acct, "SH600036", null, 100_000L, 5);
        assertFalse(ddHit.buyAllowed());
        assertTrue(ddHit.coolingDown());

        var healthy = new StrategyRiskEngine.AccountSnapshot(
                1_000_000L, 0L, 0L, true, Map.of(), Map.of(), null,
                0L, 0, 0, 1_000_000L, true, 0);
        assertTrue(StrategyRiskEngine.checkBuy(limits, healthy, "SH600036", null, 100_000L, 1).coolingDown());
        assertTrue(StrategyRiskEngine.checkBuy(limits, healthy, "SH600036", null, 100_000L, 2).buyAllowed());
    }

    @Test
    void validateWriteRejectsNegativeStopLossInvalidTranchesAndOverAllocatedLimits() {
        var goodCond = new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                new ConditionLeaf("rsi14", "LT", new BigDecimal("35"), "SCORE", 14)))));
        var goodRisk = new RiskLimitsConfig(80, 20, 25, 40, null, null, null, 10, 3, 2);
        var goodExit = new ExitPlanConfig(20, 100, List.of(), 0, 8, null, 8, null,
                false, false, null, false, false, 20, false);
        var goodEntry = new EntryPlanConfig("TRANCHE", 1_000_000L,
                new TranchePlanConfig(1_000_000L, List.of(40, 30, 20, 10), 3, null), null, null, 2);

        // Negative stop-loss (sign inversion bug) rejected!
        var negSl = new ExitPlanConfig(20, 100, List.of(), 0, 8, null, -8, null,
                false, false, null, false, false, 20, false);
        assertThrows(BusinessException.class, () -> StrategyService.validateWrite(
                new StrategyService.StrategyWriteInput("t", "INSTRUMENTS", List.of("SH600036"), "CORE", "ACTIVE", "CUSTOM",
                        goodEntry, negSl, goodRisk, goodCond, null, null)));

        // Tranche [120, -20] rejected even though sum == 100!
        var badTranche = new EntryPlanConfig("TRANCHE", 1_000_000L,
                new TranchePlanConfig(1_000_000L, List.of(120, -20), 3, null), null, null, 2);
        assertThrows(BusinessException.class, () -> StrategyService.validateWrite(
                new StrategyService.StrategyWriteInput("t", "INSTRUMENTS", List.of("SH600036"), "CORE", "ACTIVE", "CUSTOM",
                        badTranche, goodExit, goodRisk, goodCond, null, null)));

        // maxTotalPositionPct + minCashReservePct > 100 rejected!
        var badRisk = new RiskLimitsConfig(85, 20, 25, 40, null, null, null, 10, 3, 2);
        assertThrows(BusinessException.class, () -> StrategyService.validateWrite(
                new StrategyService.StrategyWriteInput("t", "INSTRUMENTS", List.of("SH600036"), "CORE", "ACTIVE", "CUSTOM",
                        goodEntry, goodExit, badRisk, goodCond, null, null)));
    }

    @Test
    void f08BacktestIsInvariantToFutureBarMutations() {
        var baseBars = new ArrayList<BacktestEngine.Bar>();
        var mutatedBars = new ArrayList<BacktestEngine.Bar>();
        LocalDate d = LocalDate.of(2026, 6, 1);
        for (int i = 0; i < 60; i++) {
            while (d.getDayOfWeek().getValue() >= 6) d = d.plusDays(1);
            long px = 1000L + (i < 30 ? i * 10L : (60 - i) * 15L);
            baseBars.add(new BacktestEngine.Bar(d, px, px, px + 20, px - 20));
            long mpx = i >= 45 ? px * 3 : px;
            mutatedBars.add(new BacktestEngine.Bar(d, mpx, mpx, mpx + 20, mpx - 20));
            d = d.plusDays(1);
        }
        LocalDate cutoff = baseBars.get(40).date();
        var fees = new BacktestRecords.StrategyFees(250, 500, 500, 10, 0);
        var params = new BacktestRecords.StrategyParameters(5, 10);
        var cfg = new BacktestEngine.Config("DUAL_MA", baseBars.get(0).date(), baseBars.get(59).date(),
                1_000_000L, fees, params, "SH600036", false);

        var outA = BacktestEngine.run(cfg, baseBars);
        var outB = BacktestEngine.run(cfg, mutatedBars);

        var tradesA = outA.trades().stream().filter(t -> !LocalDate.parse(t.executedDate()).isAfter(cutoff)).toList();
        var tradesB = outB.trades().stream().filter(t -> !LocalDate.parse(t.executedDate()).isAfter(cutoff)).toList();
        assertEquals(tradesA, tradesB);
    }
}
