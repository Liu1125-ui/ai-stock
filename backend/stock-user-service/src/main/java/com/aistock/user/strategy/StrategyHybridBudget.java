package com.aistock.user.strategy;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * C06 混合建仓左右侧独立预算核算工具（纯函数，整数分精度）：
 * - 按总预算乘以比例向下取至分，未分配部分不自动挪给任一侧；
 * - 任一侧可用额度 = 该侧上限 - 已成交含费占用 - 有效挂单预占，最低为零（超限时显式标记 overLimit）；
 * - 不明来源的旧挂单/旧成交标记 unattributedHold，绝不强行左右平分。
 */
public final class StrategyHybridBudget {
    private StrategyHybridBudget() {}

    public record SideBudget(
            String side, // "LEFT" | "RIGHT"
            int pct,
            long capFen,
            long filledCostFen,
            long reservedFen,
            long remainingFen,
            boolean overLimit
    ) {}

    public record HybridBudgetSnapshot(
            boolean hybrid,
            long totalBudgetFen,
            long unallocatedFen,
            long unattributedFilledFen,
            long unattributedReservedFen,
            boolean hasUnattributed,
            SideBudget left,
            SideBudget right
    ) {
        public SideBudget forSide(String side) {
            return "LEFT".equals(side) ? left : ("RIGHT".equals(side) ? right : null);
        }
    }

    public static long capForPct(long totalBudgetFen, int pct) {
        if (totalBudgetFen <= 0L || pct <= 0) return 0L;
        return BigDecimal.valueOf(totalBudgetFen)
                .multiply(BigDecimal.valueOf(pct))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN)
                .longValueExact();
    }

    public static HybridBudgetSnapshot compute(
            long totalBudgetFen,
            int leftPct,
            int rightPct,
            long leftFilledFen,
            long leftReservedFen,
            long rightFilledFen,
            long rightReservedFen,
            long unattributedFilledFen,
            long unattributedReservedFen
    ) {
        long leftCap = capForPct(totalBudgetFen, leftPct);
        long rightCap = capForPct(totalBudgetFen, rightPct);
        long unallocated = Math.max(0L, totalBudgetFen - leftCap - rightCap);
        long leftUsed = Math.max(0L, leftFilledFen) + Math.max(0L, leftReservedFen);
        long rightUsed = Math.max(0L, rightFilledFen) + Math.max(0L, rightReservedFen);
        SideBudget left = new SideBudget("LEFT", leftPct, leftCap, Math.max(0L, leftFilledFen),
                Math.max(0L, leftReservedFen), Math.max(0L, leftCap - leftUsed), leftUsed > leftCap);
        SideBudget right = new SideBudget("RIGHT", rightPct, rightCap, Math.max(0L, rightFilledFen),
                Math.max(0L, rightReservedFen), Math.max(0L, rightCap - rightUsed), rightUsed > rightCap);
        boolean unattributed = unattributedFilledFen > 0L || unattributedReservedFen > 0L;
        return new HybridBudgetSnapshot(true, totalBudgetFen, unallocated,
                Math.max(0L, unattributedFilledFen), Math.max(0L, unattributedReservedFen),
                unattributed, left, right);
    }

    /** Check whether a new order requiring {@code requestReserveFen} is allowed on {@code side} without borrowing the other side. */
    public static String checkSideLimit(HybridBudgetSnapshot snap, String side, long requestReserveFen) {
        if (snap == null || !snap.hybrid()) return null;
        if (side == null || (!"LEFT".equals(side) && !"RIGHT".equals(side))) {
            return "混合建仓策略必须明确本次买入属于左侧（LEFT）还是右侧（RIGHT）预算，不可混用或自动平分";
        }
        if (snap.hasUnattributed()) {
            return "该混合策略存在未归属来源的历史成交或挂单预占，需先核对后再新增混合委托";
        }
        SideBudget sb = snap.forSide(side);
        if (requestReserveFen > sb.remainingFen()) {
            String label = "LEFT".equals(side) ? "左侧" : "右侧";
            return label + "预算不足：上限 " + yuan(sb.capFen()) + " 元，已用 "
                    + yuan(sb.filledCostFen()) + " 元，预占 " + yuan(sb.reservedFen())
                    + " 元，剩余 " + yuan(sb.remainingFen()) + " 元，本次需 " + yuan(requestReserveFen)
                    + " 元（严禁借用另一侧预算）";
        }
        return null;
    }

    private static String yuan(long fen) {
        return BigDecimal.valueOf(fen, 2).toPlainString();
    }
}
