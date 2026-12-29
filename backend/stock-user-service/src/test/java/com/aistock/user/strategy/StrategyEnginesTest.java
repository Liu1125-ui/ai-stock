package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 覆盖 06—23 与 32 全部纯计算引擎的关键边界条件（无浮点误差、三值逻辑、冲突优先级、前瞻隔离）。 */
class StrategyEnginesTest {
    private static MarketBarSnapshot bar(
            LocalDate date, long closeFen, boolean suspended, boolean abnormalJump,
            BigDecimal ma5, BigDecimal prevMa5, BigDecimal ma20, BigDecimal prevMa20,
            BigDecimal dif, BigDecimal prevDif, BigDecimal dea, BigDecimal prevDea,
            Long high20Excl, Long low20Excl) {
        return new MarketBarSnapshot(
                "SH600036", date, "v1", suspended, false, abnormalJump,
                closeFen, null, ma5, prevMa5, ma20, prevMa20,
                dif, prevDif, dea, prevDea,
                new BigDecimal("55"), new BigDecimal("72"), new BigDecimal("1.8"),
                new BigDecimal("5.0"), high20Excl, low20Excl, 2, new BigDecimal("-3.5"),
                "银行", "2026-12-25"
        );
    }

    @Test
    void trancheGridDcaAndBucketRulesWorkExactly() {
        // 06: 10000元 按 40/30/20/10 分配
        var trancheCfg = new TranchePlanConfig(1_000_000L, List.of(40, 30, 20, 10), 3, LocalDate.of(2027, 6, 30));
        var t1 = StrategyEntryEngine.evaluateTranche(trancheCfg, 0, 0, 0, 0, LocalDate.of(2026, 12, 28), 3500, "SH600036");
        assertTrue(t1.eligible());
        assertEquals(1, t1.nextTrancheIndex());
        assertEquals(400_000L, t1.allocatedBudgetFen());
        assertEquals(100L, t1.suggestedQty()); // floor(4000 / 35 / 100) * 100 = 100

        // 未满间隔 3 日时阻止
        var tooSoon = StrategyEntryEngine.evaluateTranche(trancheCfg, 400_000L, 0, 1, 2, LocalDate.of(2026, 12, 30), 3500, "SH600036");
        assertFalse(tooSoon.eligible());

        // 07: 100 跳至 89，跨过 95 与 90 两档汇总一次提醒
        var gridCfg = new GridPlanConfig(10_000L, "RATIO", 500, 4, 200_000L, 800_000L, 8_000L, false);
        var g = StrategyEntryEngine.evaluateGrid(gridCfg, 8_900L, 0, 0, Set.of());
        assertTrue(g.triggered());
        assertEquals(2, g.newlyCrossedLevels().size());
        assertEquals("GRID_1_2", g.tierKey());
        assertEquals(400_000L, g.combinedBudgetFen());

        // 低于下限暂停
        var floor = StrategyEntryEngine.evaluateGrid(gridCfg, 7_900L, 0, 0, Set.of());
        assertFalse(floor.triggered());
        assertTrue(floor.pausedBelowFloor());

        // 08: 月末缺日取当月末 + 节假日顺延 + 同日合并
        var dcaCfg = new DcaPlanConfig("MONTHLY", 31, "AMOUNT", 100_000L,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 5));
        var openDays = List.of(
                LocalDate.of(2026, 2, 2),
                LocalDate.of(2026, 3, 2)
        );
        var schedule = StrategyEntryEngine.buildDcaSchedule(dcaCfg, openDays);
        assertEquals(2, schedule.size());
        assertEquals(LocalDate.of(2026, 1, 31), schedule.get(0).plannedDate());
        assertEquals(LocalDate.of(2026, 2, 2), schedule.get(0).executionDate());
        assertTrue(schedule.get(0).rolledForward());
        assertEquals(LocalDate.of(2026, 2, 28), schedule.get(1).plannedDate());
        assertEquals(LocalDate.of(2026, 3, 2), schedule.get(1).executionDate());

        // 10: 三层配置校验合计 100% 与未归属单列
        var buckets = StrategyEntryEngine.reconcileBuckets(1_000_000L, List.of(
                new BucketAllocation("CORE", 50, List.of("SH600036")),
                new BucketAllocation("FLEXIBLE", 30, List.of("SH600030")),
                new BucketAllocation("THEME", 20, List.of())
        ), Set.of("SH600036", "SH600030", "SZ000001"));
        assertEquals(List.of("SZ000001"), buckets.get("UNASSIGNED").instrumentIds());
        assertThrows(IllegalArgumentException.class, () -> StrategyEntryEngine.reconcileBuckets(
                1_000_000L, List.of(new BucketAllocation("CORE", 60, List.of())), Set.of()));
    }

    @Test
    void exitRulesHandleExactBoundariesTrailingPeakJumpAndTieredTakeProfit() {
        var cfg = new ExitPlanConfig(
                20, 50,
                List.of(new TakeProfitTier(10, 30, false), new TakeProfitTier(20, 30, false), new TakeProfitTier(30, 0, true)),
                0, 8,
                null, 8, null,
                true, true, 70, true, true,
                10, true
        );
        // 13: 峰值 130.00，回撤 8% 观察线 119.60，收盘刚好 119.60 触发移动止盈
        var trailingBar = bar(LocalDate.of(2026, 12, 25), 11_960L, false, false,
                new BigDecimal("120"), new BigDecimal("122"), new BigDecimal("121"), new BigDecimal("121"),
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 13_000L, 12_000L);
        var predDone = new PredictionSnapshot("p1", "m1", "a1", LocalDate.of(2026, 12, 18),
                List.of(), Instant.now(), new BigDecimal("3.0"), 4, new BigDecimal("-1.0"),
                true, false, 5, 5, null, null, null);
        var res = StrategyExitEngine.evaluate(cfg, trailingBar, 1000, 1000, 10_000L, 1000,
                13_000L, LocalDate.of(2026, 12, 20), Set.of(), 10, predDone, false);
        assertTrue(res.triggers().stream().anyMatch(t -> "TRAILING_STOP".equals(t.ruleCode())));
        assertTrue(res.triggers().stream().anyMatch(t -> "TP_TIER_1".equals(t.tierKey()) && t.suggestedSellQty() == 300));
        assertTrue(res.triggers().stream().anyMatch(t -> "TIME_EXIT".equals(t.ruleCode())));

        // 13: 疑似除权跳变 -> 移动止盈暂停并转人工复核
        var jumpBar = bar(LocalDate.of(2026, 12, 25), 10_500L, false, true,
                null, null, null, null, null, null, null, null, null, null);
        var jumpRes = StrategyExitEngine.evaluate(cfg, jumpBar, 1000, 1000, 10_000L, 1000,
                13_000L, LocalDate.of(2026, 12, 20), Set.of(), 3, null, false);
        assertTrue(jumpRes.triggers().stream().anyMatch(t -> t.pausedForReview() && "REVIEW".equals(t.ruleCode())));
        assertEquals(13_000L, jumpRes.updatedPeakCloseFen());

        // 14: 固定止损精确边界 -8%，以及零可卖数量提示
        var slBar = bar(LocalDate.of(2026, 12, 25), 9_200L, false, false,
                null, null, null, null, null, null, null, null, null, null);
        var slRes = StrategyExitEngine.evaluate(cfg, slBar, 1000, 0, 10_000L, 1000,
                null, null, Set.of(), 1, null, false);
        assertTrue(slRes.triggers().stream().anyMatch(t -> "STOP_LOSS".equals(t.ruleCode())));
        assertTrue(slRes.restrictions().get(0).contains("可卖数量为 0"));
    }

    @Test
    void riskEngineBlocksIncompleteValuationMergesExposureAndOrdersConflicts() {
        var limits = new RiskLimitsConfig(80, 20, 25, 30, 500_000L, 2, 2, 10, 3, 2);
        var incomplete = new StrategyRiskEngine.AccountSnapshot(
                500_000L, 100_000L, 400_000L, false,
                Map.of("SH600036", 200_000L), Map.of("银行", 200_000L), "2026-12-25",
                0, 0, 0, 1_100_000L, false, 0
        );
        var incRes = StrategyRiskEngine.checkBuy(limits, incomplete, "SH600036", "银行", 100_000L, 5);
        assertFalse(incRes.buyAllowed());
        assertTrue(incRes.indeterminate());

        // 19 + 21: 多策略合并超单股上限、行业超上限、账户回撤达 10% 进入冷静期
        var complete = new StrategyRiskEngine.AccountSnapshot(
                500_000L, 0L, 500_000L, true,
                Map.of("SH600036", 200_000L), Map.of("银行", 260_000L), "2026-12-25",
                0, 0, 0, 1_200_000L, true, 3
        );
        var blk = StrategyRiskEngine.checkBuy(limits, complete, "SH600036", "银行", 100_000L, 5);
        assertFalse(blk.buyAllowed());
        assertTrue(blk.coolingDown());
        assertTrue(blk.blockReasons().stream().anyMatch(r -> r.contains("单股仓位")));
        assertTrue(blk.blockReasons().stream().anyMatch(r -> r.contains("行业")));
        assertTrue(blk.blockReasons().stream().anyMatch(r -> r.contains("连续亏损")));

        // 22: 买卖同日同时触发 -> 合并成一次 CONFLICT 且卖出股数不超过可卖数量
        var conflict = StrategyRiskEngine.resolveConflict(
                true, List.of("右侧金叉"),
                List.of(new StrategyExitEngine.ExitTrigger("STOP_LOSS", "止损", "SL", 300, "破位", false),
                        new StrategyExitEngine.ExitTrigger("TECH_SELL", "死叉", "TD", 300, "死叉", false)),
                List.of(), 400
        );
        assertEquals("CONFLICT", conflict.outcome());
        assertEquals(400L, conflict.cappedSellQty());
        assertTrue(conflict.priorityOrderedReasons().get(0).contains("止损"));
    }

    @Test
    void conditionEvaluatorSupportsKleeneThreeValuedLogicAndPredictionGating() {
        var b = bar(LocalDate.of(2026, 12, 25), 10_500L, false, false,
                new BigDecimal("10.2"), new BigDecimal("10.0"), new BigDecimal("10.1"), new BigDecimal("10.0"),
                new BigDecimal("0.3"), new BigDecimal("0.1"), new BigDecimal("0.2"), new BigDecimal("0.2"),
                10_400L, 9_800L);
        var expiredPred = new PredictionSnapshot("p1", "m1", "a1", LocalDate.of(2026, 12, 1),
                List.of(), Instant.now(), new BigDecimal("3.0"), 4, new BigDecimal("-1.0"),
                true, true, 5, 5, null, null, null);
        // ALL: 均线上穿 TRUE + 预测过期 INDETERMINATE -> INDETERMINATE
        var allTree = new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                new ConditionLeaf("ma5CrossMa20", "EQ", BigDecimal.ONE, "BOOL", 20),
                new ConditionLeaf("pred5dChangePct", "GT", new BigDecimal("2"), "PCT", 5)
        ))));
        assertEquals(StrategyConditionEvaluator.TriState.INDETERMINATE,
                StrategyConditionEvaluator.evaluate(allTree, b, expiredPred).state());

        // ANY: 均线上穿 TRUE + 预测过期 INDETERMINATE -> TRUE
        var anyTree = new ConditionTree("ANY", List.of(new ConditionGroup("ANY", List.of(
                new ConditionLeaf("ma5CrossMa20", "EQ", BigDecimal.ONE, "BOOL", 20),
                new ConditionLeaf("pred5dChangePct", "GT", new BigDecimal("2"), "PCT", 5)
        ))));
        assertEquals(StrategyConditionEvaluator.TriState.TRUE,
                StrategyConditionEvaluator.evaluate(anyTree, b, expiredPred).state());

        // ALL: 突破失败 FALSE + 预测缺失 INDETERMINATE -> FALSE
        var falseTree = new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                new ConditionLeaf("rsi14", "LT", new BigDecimal("30"), "SCORE", 14),
                new ConditionLeaf("pred5dChangePct", "GT", new BigDecimal("2"), "PCT", 5)
        ))));
        assertEquals(StrategyConditionEvaluator.TriState.FALSE,
                StrategyConditionEvaluator.evaluate(falseTree, b, null).state());
    }
}
