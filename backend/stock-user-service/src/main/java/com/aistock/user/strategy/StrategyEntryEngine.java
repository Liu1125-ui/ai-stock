package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import com.aistock.user.watchlist.BoardLotRules;
import com.aistock.user.watchlist.SimulationOrderFee;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 第二阶段（06—10）建仓计划纯计算引擎：分批建仓、网格买入、定期定额、左右侧条件与三层配置。 */
public final class StrategyEntryEngine {
    private StrategyEntryEngine() {}

    public record TrancheEvaluation(
            boolean eligible,
            int nextTrancheIndex, // 1-based, 0 if completed
            long allocatedBudgetFen,
            long remainingBudgetFen,
            long suggestedQty,
            String reason
    ) {}

    public record GridLevel(int levelIndex, long triggerPriceFen, long budgetFen, boolean executed) {}

    public record GridEvaluation(
            boolean triggered,
            boolean pausedBelowFloor,
            List<GridLevel> newlyCrossedLevels,
            long combinedBudgetFen,
            String tierKey,
            String reason
    ) {}

    public record DcaScheduleEntry(LocalDate plannedDate, LocalDate executionDate, boolean rolledForward, boolean mergedSameDay) {}

    public record BucketSummary(
            String bucket,
            int targetPct,
            long allocatedFen,
            List<String> instrumentIds
    ) {}

    /** 06 分批建仓：预算 - 已成交含费成本 - 挂单占用 = 剩余额度；严格检查最小交易日间隔与截止日。 */
    public static TrancheEvaluation evaluateTranche(
            TranchePlanConfig cfg,
            long filledCostFen,
            long reservedFen,
            int completedCount,
            int tradingDaysSinceLastFill,
            LocalDate tradeDate,
            long referencePriceFen,
            String instrumentId
    ) {
        long remaining = cfg.budgetFen() - filledCostFen - reservedFen;
        if (remaining <= 0) {
            return new TrancheEvaluation(false, 0, 0, 0, 0, "分批建仓预算已全部使用或占用");
        }
        if (cfg.endDate() != null && tradeDate.isAfter(cfg.endDate())) {
            return new TrancheEvaluation(false, 0, 0, remaining, 0, "已超过计划截止日期 " + cfg.endDate());
        }
        if (completedCount >= cfg.tranchePcts().size()) {
            return new TrancheEvaluation(false, 0, 0, remaining, 0, "全部建仓批次已完成");
        }
        if (completedCount > 0 && tradingDaysSinceLastFill < cfg.minIntervalDays()) {
            return new TrancheEvaluation(false, completedCount + 1, 0, remaining, 0,
                    "距上次建仓仅 " + tradingDaysSinceLastFill + " 个交易日，未满最小间隔 " + cfg.minIntervalDays() + " 日");
        }
        int nextPct = cfg.tranchePcts().get(completedCount);
        long rawAlloc = BigDecimal.valueOf(cfg.budgetFen())
                .multiply(BigDecimal.valueOf(nextPct))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN)
                .longValueExact();
        long allocated = Math.min(rawAlloc, remaining);
        long qty = maxAffordableLotQty(instrumentId, allocated, referencePriceFen);
        if (qty <= 0) {
            return new TrancheEvaluation(false, completedCount + 1, allocated, remaining, 0,
                    "本批额度不足买入一个最小申报单位");
        }
        return new TrancheEvaluation(true, completedCount + 1, allocated, remaining, qty,
                "第 " + (completedCount + 1) + "/" + cfg.tranchePcts().size() + " 批额度可用（占比 " + nextPct + "%）");
    }

    /** 07 网格买入：跌破多档时汇总为一次提醒；低于下限暂停；遵守总预算上限。 */
    public static GridEvaluation evaluateGrid(
            GridPlanConfig cfg,
            long closeFen,
            long filledCostFen,
            long reservedFen,
            Set<Integer> executedLevels
    ) {
        if (closeFen <= 0) {
            return new GridEvaluation(false, false, List.of(), 0, "GRID_INVALID", "行情价格无效");
        }
        if (cfg.floorPriceFen() > 0 && closeFen < cfg.floorPriceFen()) {
            return new GridEvaluation(false, true, List.of(), 0, "GRID_FLOOR",
                    "当前收盘价已低于网格下限，已暂停新增买入提醒");
        }
        long remaining = cfg.totalBudgetCapFen() - filledCostFen - reservedFen;
        if (remaining <= 0) {
            return new GridEvaluation(false, false, List.of(), 0, "GRID_CAP", "网格总资金上限已耗尽");
        }
        var crossed = new ArrayList<GridLevel>();
        long combined = 0L;
        for (int i = 1; i <= cfg.maxLevels(); i++) {
            long triggerPrice = levelPrice(cfg, i);
            if (cfg.floorPriceFen() > 0 && triggerPrice < cfg.floorPriceFen()) break;
            boolean alreadyDone = executedLevels != null && executedLevels.contains(i);
            if (alreadyDone && !cfg.allowRepeat()) continue;
            if (closeFen <= triggerPrice) {
                long alloc = Math.min(cfg.perLevelBudgetFen(), remaining - combined);
                if (alloc <= 0) break;
                crossed.add(new GridLevel(i, triggerPrice, alloc, false));
                combined += alloc;
            }
        }
        if (crossed.isEmpty()) {
            return new GridEvaluation(false, false, List.of(), 0, "GRID_NONE", "未触及新的网格档位");
        }
        String tierKey = "GRID_" + crossed.stream().map(l -> String.valueOf(l.levelIndex()))
                .reduce((a, b) -> a + "_" + b).orElse("0");
        String prices = crossed.stream()
                .map(l -> BigDecimal.valueOf(l.triggerPriceFen()).movePointLeft(2).toPlainString())
                .reduce((a, b) -> a + "、" + b).orElse("");
        String msg = crossed.size() > 1
                ? "价格一次跨过 " + crossed.size() + " 档（" + prices + "），已汇总提醒"
                : "触及第 " + crossed.get(0).levelIndex() + " 档（" + prices + "）";
        return new GridEvaluation(true, false, List.copyOf(crossed), combined, tierKey, msg);
    }

    private static long levelPrice(GridPlanConfig cfg, int index) {
        if ("AMOUNT".equals(cfg.spacingMode())) {
            return Math.max(1L, cfg.basePriceFen() - cfg.spacingValue() * index);
        }
        // RATIO: spacingValue in bps (e.g. 500 = 5%). Computed causally from base price: base * (1 - r)^i?
        // Simple linear step matching doc example (100, 95, 90, 85 for 5%): base * (1 - i * r).
        long bpsTotal = cfg.spacingValue() * index;
        if (bpsTotal >= 10_000L) return 1L;
        return BigDecimal.valueOf(cfg.basePriceFen())
                .multiply(BigDecimal.valueOf(10_000L - bpsTotal))
                .divide(BigDecimal.valueOf(10_000L), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    /** 08 定期定额：支持周/月/每 N 交易日；月末缺日取当月末；休市顺延；同日合并避免重复占用。 */
    public static List<DcaScheduleEntry> buildDcaSchedule(DcaPlanConfig cfg, List<LocalDate> sortedOpenDates) {
        if (cfg == null || sortedOpenDates == null || sortedOpenDates.isEmpty()) return List.of();
        var openSet = new TreeSet<>(sortedOpenDates);
        var rawPlanned = new ArrayList<LocalDate>();
        LocalDate end = cfg.endDate() == null ? openSet.last() : cfg.endDate();
        if ("EVERY_N_DAYS".equals(cfg.frequency())) {
            int step = Math.max(1, cfg.intervalValue());
            var orderedOpen = new ArrayList<>(openSet);
            int anchorIdx = -1;
            for (int i = 0; i < orderedOpen.size(); i++) {
                if (!orderedOpen.get(i).isBefore(cfg.startDate())) {
                    anchorIdx = i;
                    break;
                }
            }
            if (anchorIdx >= 0) {
                for (int i = anchorIdx; i < orderedOpen.size(); i += step) {
                    LocalDate d = orderedOpen.get(i);
                    if (d.isAfter(end)) break;
                    rawPlanned.add(d);
                }
            }
        } else if ("WEEKLY".equals(cfg.frequency())) {
            int targetDow = Math.max(1, Math.min(7, cfg.intervalValue()));
            LocalDate cursor = cfg.startDate();
            while (!cursor.isAfter(end)) {
                if (cursor.getDayOfWeek().getValue() == targetDow) rawPlanned.add(cursor);
                cursor = cursor.plusDays(1);
            }
        } else {
            // MONTHLY: clamp day-of-month to month length (e.g. 31 -> Feb 28/29).
            int dom = Math.max(1, Math.min(31, cfg.intervalValue()));
            LocalDate month = cfg.startDate().withDayOfMonth(1);
            while (!month.isAfter(end)) {
                int day = Math.min(dom, month.lengthOfMonth());
                LocalDate planned = month.withDayOfMonth(day);
                if (!planned.isBefore(cfg.startDate()) && !planned.isAfter(end)) rawPlanned.add(planned);
                month = month.plusMonths(1);
            }
        }
        var seenExec = new LinkedHashSet<LocalDate>();
        var result = new ArrayList<DcaScheduleEntry>();
        for (LocalDate planned : rawPlanned) {
            LocalDate exec = openSet.ceiling(planned);
            if (exec == null || (cfg.endDate() != null && exec.isAfter(cfg.endDate()))) continue;
            boolean merged = !seenExec.add(exec);
            result.add(new DcaScheduleEntry(planned, exec, !exec.equals(planned), merged));
        }
        return List.copyOf(result);
    }

    public enum DcaDayStatus { EXECUTE, NOT_DUE, PENDING_CALENDAR, PAST_END }

    public record DcaDayEvaluation(
            DcaDayStatus status,
            List<LocalDate> plannedDates,
            LocalDate executionDate,
            boolean rolledForward,
            boolean mergedSameDay,
            String reason
    ) {}

    /**
     * C03 严格基于连续已确认交易日历的定投判定：
     * - 严禁工作日兜底或跳过未知缺口；
     * - startDate..evalDate 区间内任意未知日期导致待确认时返回 PENDING_CALENDAR，不占预算、不推进计划期；
     * - 多个计划日顺延至同一确认开市日时标记 mergedSameDay，仍只执行单期金额。
     */
    public static DcaDayEvaluation evaluateDcaWithCalendar(
            DcaPlanConfig cfg,
            StrategyTradingCalendar.Coverage cal,
            LocalDate evalDate
    ) {
        if (cfg == null || cfg.startDate() == null || evalDate == null) {
            return new DcaDayEvaluation(DcaDayStatus.PENDING_CALENDAR, List.of(), null, false, false, "定投计划日期配置不完整");
        }
        if (cfg.endDate() != null && evalDate.isAfter(cfg.endDate())) {
            return new DcaDayEvaluation(DcaDayStatus.PAST_END, List.of(), null, false, false, "已超过定投结束日期 " + cfg.endDate());
        }
        if (evalDate.isBefore(cfg.startDate())) {
            return new DcaDayEvaluation(DcaDayStatus.NOT_DUE, List.of(), null, false, false, "尚未到达定投开始日期 " + cfg.startDate());
        }
        if (cal == null || cal.statusOf(evalDate) == StrategyTradingCalendar.DayStatus.UNKNOWN) {
            String err = (cal != null && cal.unavailableReason() != null) ? cal.unavailableReason() : "交易日历未覆盖评估日 " + evalDate;
            return new DcaDayEvaluation(DcaDayStatus.PENDING_CALENDAR, List.of(), null, false, false,
                    "交易日历待确认（" + err + "），不跳过未知日期、不占预算");
        }
        if (!cal.coversContiguously(cfg.startDate(), evalDate)) {
            String err = cal.unavailableReason() != null ? cal.unavailableReason() : "交易日历在计划区间内存在缺口";
            return new DcaDayEvaluation(DcaDayStatus.PENDING_CALENDAR, List.of(), null, false, false,
                    "交易日历待确认（" + err + "），不跳过未知日期、不占预算");
        }
        if (cal.statusOf(evalDate) == StrategyTradingCalendar.DayStatus.CLOSED) {
            return new DcaDayEvaluation(DcaDayStatus.NOT_DUE, List.of(), null, false, false, "评估日 " + evalDate + " 为已确认休市日");
        }
        var rawPlanned = new ArrayList<LocalDate>();
        if ("EVERY_N_DAYS".equals(cfg.frequency())) {
            int step = Math.max(1, cfg.intervalValue());
            var openInRange = cal.openDates().stream()
                    .filter(d -> !d.isBefore(cfg.startDate()) && !d.isAfter(evalDate))
                    .toList();
            for (int i = 0; i < openInRange.size(); i += step) {
                rawPlanned.add(openInRange.get(i));
            }
        } else if ("WEEKLY".equals(cfg.frequency())) {
            int targetDow = Math.max(1, Math.min(7, cfg.intervalValue()));
            for (LocalDate c = cfg.startDate(); !c.isAfter(evalDate); c = c.plusDays(1)) {
                if (c.getDayOfWeek().getValue() == targetDow) rawPlanned.add(c);
            }
        } else {
            int dom = Math.max(1, Math.min(31, cfg.intervalValue()));
            LocalDate month = cfg.startDate().withDayOfMonth(1);
            while (!month.isAfter(evalDate)) {
                int day = Math.min(dom, month.lengthOfMonth());
                LocalDate p = month.withDayOfMonth(day);
                if (!p.isBefore(cfg.startDate()) && !p.isAfter(evalDate)) rawPlanned.add(p);
                month = month.plusMonths(1);
            }
        }
        var duePlanned = new ArrayList<LocalDate>();
        for (LocalDate p : rawPlanned) {
            var exec = cal.nextConfirmedOpenDate(p);
            if (exec.isEmpty()) {
                return new DcaDayEvaluation(DcaDayStatus.PENDING_CALENDAR, List.of(p), null, false, false,
                        "计划日 " + p + " 之后交易日历待确认，不跳过未知日期、不占预算");
            }
            if (evalDate.equals(exec.get())) {
                duePlanned.add(p);
            }
        }
        if (duePlanned.isEmpty()) {
            return new DcaDayEvaluation(DcaDayStatus.NOT_DUE, List.of(), null, false, false, "今日非定投计划执行日");
        }
        boolean rolled = duePlanned.stream().anyMatch(p -> !p.equals(evalDate));
        boolean merged = duePlanned.size() > 1;
        String msg = merged
                ? "多期重合（" + duePlanned + "）仅执行本期单笔定投（不追补多期）"
                : (rolled ? "原计划日 " + duePlanned.get(0) + " 休市，已顺延至已确认开市日 " + evalDate : "到达定投计划执行日 " + evalDate);
        return new DcaDayEvaluation(DcaDayStatus.EXECUTE, List.copyOf(duePlanned), evalDate, rolled, merged, msg);
    }

    /** 09 左右侧条件校验 helpers：均线上穿要求前值 <= 且当值 >；突破窗口排除当日。 */
    public static Boolean isMaCrossUp(MarketBarSnapshot bar) {
        if (bar.ma5() == null || bar.prevMa5() == null || bar.ma20() == null || bar.prevMa20() == null) return null;
        return bar.prevMa5().compareTo(bar.prevMa20()) <= 0 && bar.ma5().compareTo(bar.ma20()) > 0;
    }

    public static Boolean isMacdGoldenCross(MarketBarSnapshot bar) {
        if (bar.dif() == null || bar.prevDif() == null || bar.dea() == null || bar.prevDea() == null) return null;
        return bar.prevDif().compareTo(bar.prevDea()) <= 0 && bar.dif().compareTo(bar.dea()) > 0;
    }

    public static Boolean isBreakoutHigh20(MarketBarSnapshot bar) {
        if (bar.highClose20ExclTodayFen() == null || bar.closeFen() <= 0) return null;
        return bar.closeFen() > bar.highClose20ExclTodayFen();
    }

    private static final Set<String> VALID_BUCKETS = Set.of("CORE", "FLEXIBLE", "THEME");

    /** 10 三层配置校验：CORE/FLEXIBLE/THEME 比例非负不重复且合计须为 100%，未归属持仓单独列为 UNASSIGNED。 */
    public static Map<String, BucketSummary> reconcileBuckets(
            long totalBudgetFen,
            List<BucketAllocation> allocations,
            Set<String> allHeldIds
    ) {
        if (totalBudgetFen < 0) {
            throw new IllegalArgumentException("三层配置总预算不能为负数");
        }
        int pctSum = 0;
        var assigned = new LinkedHashSet<String>();
        var out = new LinkedHashMap<String, BucketSummary>();
        for (BucketAllocation a : allocations) {
            if (a == null || !VALID_BUCKETS.contains(a.bucket())) {
                throw new IllegalArgumentException("资金层级仅支持 CORE、FLEXIBLE、THEME");
            }
            if (out.containsKey(a.bucket())) {
                throw new IllegalArgumentException("资金层级重复：" + a.bucket());
            }
            if (a.targetPct() < 0 || a.targetPct() > 100) {
                throw new IllegalArgumentException("资金层级占比需在 0 至 100 之间：" + a.bucket());
            }
            pctSum += a.targetPct();
            for (String id : a.instrumentIds()) {
                if (!assigned.add(id)) {
                    throw new IllegalArgumentException("同一只股票不能重复归属多个资金层级: " + id);
                }
            }
            long alloc = BigDecimal.valueOf(totalBudgetFen)
                    .multiply(BigDecimal.valueOf(a.targetPct()))
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN)
                    .longValueExact();
            out.put(a.bucket(), new BucketSummary(a.bucket(), a.targetPct(), alloc, List.copyOf(a.instrumentIds())));
        }
        if (pctSum != 100) {
            throw new IllegalArgumentException("三层配置占比合计须等于 100%，当前为 " + pctSum + "%");
        }
        var unassigned = new ArrayList<String>();
        if (allHeldIds != null) {
            for (String id : allHeldIds) if (!assigned.contains(id)) unassigned.add(id);
        }
        if (!unassigned.isEmpty()) {
            out.put("UNASSIGNED", new BucketSummary("UNASSIGNED", 0, 0, List.copyOf(unassigned)));
        }
        return out;
    }

    /** C01/C02/C03 计算含买入手续费上限后可承担的最大整手/科创板合法申报数量。 */
    public static long maxAffordableLotQty(String instrumentId, long budgetFen, long priceFen) {
        if (budgetFen <= 0 || priceFen <= 0) return 0;
        long raw = budgetFen / priceFen;
        int min = BoardLotRules.minBuyQty(instrumentId);
        if (raw < min) return 0;
        boolean star = BoardLotRules.isStarBoard(instrumentId);
        long step = star ? 1L : 100L;
        long qty = star ? raw : (raw / 100L) * 100L;
        while (qty >= min) {
            if (qty <= Integer.MAX_VALUE && priceFen <= Integer.MAX_VALUE) {
                long principal = qty * priceFen;
                long feeFen = SimulationOrderFee.fee(1, (int) qty, (int) priceFen).totalFen();
                if (principal + feeFen <= budgetFen) return qty;
            }
            qty -= step;
        }
        return 0;
    }
}
