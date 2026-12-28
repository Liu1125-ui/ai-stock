package com.aistock.user.strategy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 投资策略 06—40 领域模型与接口记录。金额一律以整数分（fen）计算。 */
public final class StrategyDomainRecords {
    private StrategyDomainRecords() {}

    // ===== Phase 2: Entry Plans (06-10) =====
    public record TranchePlanConfig(long budgetFen, List<Integer> tranchePcts, int minIntervalDays, LocalDate endDate) {}

    public record GridPlanConfig(
            long basePriceFen,
            String spacingMode, // "AMOUNT" | "RATIO"
            long spacingValue, // fen for AMOUNT, bps (100 = 1%) for RATIO
            int maxLevels,
            long perLevelBudgetFen,
            long totalBudgetCapFen,
            long floorPriceFen,
            boolean allowRepeat
    ) {}

    public record DcaPlanConfig(
            String frequency, // "WEEKLY" | "MONTHLY" | "EVERY_N_DAYS"
            int intervalValue, // weekday 1-5, dayOfMonth 1-31, or N trading days
            String amountMode, // "AMOUNT" | "QTY"
            long fixedValue, // fen or shares
            LocalDate startDate,
            LocalDate endDate
    ) {}

    public record EntryPlanConfig(
            String planKind, // "TRANCHE" | "GRID" | "DCA" | "SINGLE"
            long budgetFen,
            TranchePlanConfig tranche,
            GridPlanConfig grid,
            DcaPlanConfig dca,
            int cooldownDays,
            String entryBias, // "LEFT" | "RIGHT" | "HYBRID" | null
            Integer leftBudgetPct,
            Integer rightBudgetPct
    ) {
        public EntryPlanConfig(
                String planKind, long budgetFen, TranchePlanConfig tranche,
                GridPlanConfig grid, DcaPlanConfig dca, int cooldownDays) {
            this(planKind, budgetFen, tranche, grid, dca, cooldownDays, null, null, null);
        }
    }

    public record BucketAllocation(String bucket, int targetPct, List<String> instrumentIds) {}

    // ===== Phase 3: Exit & Thesis Plans (11-17) =====
    public record TakeProfitTier(int profitPct, int sellPct, boolean sellRemaining) {}

    public record ExitPlanConfig(
            Integer fixedTakeProfitPct,
            Integer fixedTakeProfitSellPct,
            List<TakeProfitTier> tieredTakeProfit,
            Integer trailingActivationPct,
            Integer trailingDrawdownPct,
            Long fixedStopLossPriceFen,
            Integer fixedStopLossPct,
            Long maxLossAmountFen,
            boolean techSellMaDeadCross,
            boolean techSellMacdDeadCross,
            Integer techSellRsiFromHigh,
            boolean techSellBreakRecentLow,
            boolean techSellVolumeDrop,
            Integer maxHoldTradingDays,
            boolean remindOnPredictionVerified
    ) {}

    public record HoldThesisConfig(
            List<String> buyReasons,
            int expectedHoldDays,
            String invalidationNote,
            LocalDate nextReviewDate
    ) {}

    // ===== Phase 4: Risk Limits (18-22) =====
    public record RiskLimitsConfig(
            int maxTotalPositionPct,
            int minCashReservePct,
            int maxSingleStockPct,
            Integer maxIndustryPct,
            Long dailyMaxBuyFen,
            Integer dailyMaxTrades,
            Integer maxConsecutiveAddOns,
            Integer maxDrawdownStopBuyPct,
            Integer consecutiveLossCooldownCount,
            int cooldownTradingDays
    ) {}

    // ===== Phase 5: Conditions (23) & Transformer (32) =====
    public record ConditionLeaf(
            String field, // e.g. "ma5CrossMa20", "macdGoldenCross", "rsi14", "closeBelowMa20Pct", "drawdown20Pct", "consecutiveDownDays", "volRatio5v20", "breakoutHigh20", "pred5dChangePct", "predUpDays", "predMinDropPct"
            String op, // "EQ" | "GT" | "GTE" | "LT" | "LTE"
            BigDecimal threshold,
            String unit, // "BOOL" | "PCT" | "SCORE" | "DAYS" | "RATIO"
            Integer windowDays,
            String budgetSide // "LEFT" | "RIGHT" | null (required per branch in HYBRID strategies)
    ) {
        public ConditionLeaf(String field, String op, BigDecimal threshold, String unit, Integer windowDays) {
            this(field, op, threshold, unit, windowDays, null);
        }
    }

    public record ConditionGroup(
            String logic, // "ALL" | "ANY"
            List<ConditionLeaf> conditions,
            String budgetSide // "LEFT" | "RIGHT" | null
    ) {
        public ConditionGroup(String logic, List<ConditionLeaf> conditions) {
            this(logic, conditions, null);
        }
    }

    public record ConditionTree(
            String rootLogic, // "ALL" | "ANY"
            List<ConditionGroup> groups
    ) {}

    // ===== Evaluation Snapshot Inputs =====
    public record PredictionSnapshot(
            String predictionId,
            String modelId,
            String modelArtifactId,
            LocalDate originDate,
            List<LocalDate> targetDates,
            Instant createdAt,
            BigDecimal day5ChangePct,
            Integer upDaysCount,
            BigDecimal minDropPct,
            boolean compatible,
            boolean expired,
            int verifiedDays,
            int totalDays,
            BigDecimal modelMae,
            BigDecimal baselineMae,
            String unavailableReason
    ) {}

    public record MarketBarSnapshot(
            String instrumentId,
            LocalDate tradeDate,
            String dataVersionId,
            boolean suspended,
            boolean staleDate,
            boolean abnormalJump,
            long closeFen,
            Long prevCloseFen,
            BigDecimal ma5,
            BigDecimal prevMa5,
            BigDecimal ma20,
            BigDecimal prevMa20,
            BigDecimal dif,
            BigDecimal prevDif,
            BigDecimal dea,
            BigDecimal prevDea,
            BigDecimal rsi14,
            BigDecimal prevRsi14,
            BigDecimal volRatio5v20,
            BigDecimal drawdown20Pct,
            Long highClose20ExclTodayFen,
            Long lowClose20ExclTodayFen,
            Integer consecutiveDownDays,
            BigDecimal ret1dPct,
            String industry,
            String industryDate
    ) {}

    public record StrategySummary(
            String strategyId,
            String name,
            String scopeType,
            List<String> targetIds,
            String bucket,
            String status,
            int currentVersion,
            long revision,
            String templateSource,
            String templateVersion,
            EntryPlanConfig entryPlan,
            ExitPlanConfig exitPlan,
            RiskLimitsConfig riskLimits,
            ConditionTree conditionTree,
            HoldThesisConfig holdThesis,
            Instant effectiveAt,
            Instant updatedAt
    ) {}

    public record SignalView(
            String signalId,
            String strategyId,
            int strategyVersion,
            String instrumentId,
            LocalDate tradeDate,
            String direction,
            String tierKey,
            String status,
            String readState,
            long suggestedQty,
            Long referencePriceFen,
            Map<String, Object> evidence,
            String dataVersionId,
            String revisionReason,
            String notifyInAppStatus,
            String notifyEmailStatus,
            int notifyEmailAttempts,
            Instant createdAt
    ) {}

    public record ExecutionView(
            String executionId,
            String strategyId,
            int strategyVersion,
            String signalId,
            String predictionId,
            String orderId,
            Integer tradeSeq,
            String linkKind,
            int side,
            long qty,
            long priceFen,
            long feeFen,
            LocalDate tradeDate,
            String correctedFromId,
            Instant createdAt,
            String budgetSide
    ) {
        public ExecutionView(
                String executionId, String strategyId, int strategyVersion, String signalId,
                String predictionId, String orderId, Integer tradeSeq, String linkKind,
                int side, long qty, long priceFen, long feeFen, LocalDate tradeDate,
                String correctedFromId, Instant createdAt) {
            this(executionId, strategyId, strategyVersion, signalId, predictionId, orderId,
                    tradeSeq, linkKind, side, qty, priceFen, feeFen, tradeDate, correctedFromId, createdAt, null);
        }
    }

    public record PlanProgressView(
            String strategyId,
            String instrumentId,
            String bucket,
            String planKind,
            long budgetFen,
            long filledCostFen,
            long reservedFen,
            long remainingFen,
            long initialHoldQty,
            List<String> executedLevels,
            Long peakCloseFen,
            LocalDate firstFillDate,
            String status,
            StrategyHybridBudget.HybridBudgetSnapshot hybridBudget
    ) {
        public PlanProgressView(
                String strategyId, String instrumentId, String bucket, String planKind,
                long budgetFen, long filledCostFen, long reservedFen, long remainingFen,
                long initialHoldQty, List<String> executedLevels, Long peakCloseFen,
                LocalDate firstFillDate, String status) {
            this(strategyId, instrumentId, bucket, planKind, budgetFen, filledCostFen, reservedFen,
                    remainingFen, initialHoldQty, executedLevels, peakCloseFen, firstFillDate, status, null);
        }
    }

    public record ThesisReviewView(
            String reviewId,
            String strategyId,
            String instrumentId,
            List<String> buyReasons,
            int expectedHoldDays,
            String invalidationNote,
            LocalDate nextReviewDate,
            String decision,
            String userNote,
            Instant createdAt
    ) {}

    public record EvalBatchView(
            String batchId,
            String triggerSource,
            LocalDate tradeDate,
            String state,
            int eligibleCount,
            int checkedCount,
            int triggeredCount,
            int pendingDataCount,
            int failedCount,
            long durationMs,
            String errorSummary,
            Instant startedAt,
            Instant finishedAt,
            boolean eligibleRecorded,
            Integer eligibleStrategyCount,
            String skipReason,
            String failureUnit,
            String metricsVersion
    ) {
        public EvalBatchView(
                String batchId, String triggerSource, LocalDate tradeDate, String state,
                int eligibleCount, int checkedCount, int triggeredCount, int pendingDataCount,
                int failedCount, long durationMs, String errorSummary, Instant startedAt, Instant finishedAt) {
            this(batchId, triggerSource, tradeDate, state, eligibleCount, checkedCount,
                    triggeredCount, pendingDataCount, failedCount, durationMs, errorSummary, startedAt, finishedAt,
                    true, eligibleCount, null, "USER", "batch-v2");
        }

        public EvalBatchView(
                String batchId, String triggerSource, LocalDate tradeDate, String state,
                int checkedCount, int triggeredCount, int pendingDataCount, int failedCount,
                long durationMs, String errorSummary, Instant startedAt, Instant finishedAt) {
            this(batchId, triggerSource, tradeDate, state, checkedCount, checkedCount,
                    triggeredCount, pendingDataCount, failedCount, durationMs, errorSummary, startedAt, finishedAt,
                    true, checkedCount, null, "USER", "batch-v2");
        }
    }

    public record StrategyStatsView(
            String strategyId,
            int triggerCount,
            int executedCount,
            String executionRatePct,
            int closedTrades,
            int winningTrades,
            String winRatePct,
            String profitFactor,
            String avgHoldDays,
            long totalFeesFen,
            long realizedPnlFen,
            String attributionNote
    ) {}

    public record ValuationCapabilityView(
            String status, // "BLOCKED_BY_DATA"
            String message,
            List<String> availableNow,
            List<String> missingDependencies
    ) {}
}
