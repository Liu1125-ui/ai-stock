package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 第五阶段（23）两层 AND/OR 条件组合与第六阶段（32）Transformer 预测联动求值器（三值逻辑：TRUE/FALSE/INDETERMINATE）。 */
public final class StrategyConditionEvaluator {
    public enum TriState { TRUE, FALSE, INDETERMINATE }

    public static final Set<String> ALLOWED_FIELDS = Set.of(
            "ma5CrossMa20", "macdGoldenCross", "breakoutHigh20",
            "closeAboveMa20", "closeBelowMa20Pct", "drawdown20Pct",
            "rsi14", "consecutiveDownDays", "volRatio5v20",
            "pred5dChangePct", "predUpDays", "predMinDropPct"
    );
    public static final Set<String> BOOL_FIELDS = Set.of(
            "ma5CrossMa20", "macdGoldenCross", "breakoutHigh20", "closeAboveMa20"
    );
    public static final Set<String> ALLOWED_OPS = Set.of("EQ", "GT", "GTE", "LT", "LTE");

    public record LeafResult(String field, TriState state, String actual, String rule, String reason) {}

    public record EvalResult(TriState state, List<LeafResult> details, String summary) {}

    private StrategyConditionEvaluator() {}

    public static void validateTree(ConditionTree tree) {
        if (tree == null || tree.groups() == null || tree.groups().isEmpty()) {
            throw new IllegalArgumentException("至少需要配置一个条件组");
        }
        if (!Set.of("ALL", "ANY").contains(tree.rootLogic())) {
            throw new IllegalArgumentException("根逻辑仅支持 ALL（全部满足）或 ANY（任一满足）");
        }
        if (tree.groups().size() > 6) {
            throw new IllegalArgumentException("最多支持 6 个条件组");
        }
        for (ConditionGroup group : tree.groups()) {
            if (group == null || !Set.of("ALL", "ANY").contains(group.logic())) {
                throw new IllegalArgumentException("子组逻辑仅支持 ALL 或 ANY");
            }
            if (group.budgetSide() != null && !Set.of("LEFT", "RIGHT").contains(group.budgetSide())) {
                throw new IllegalArgumentException("条件组预算归属仅支持 LEFT（左侧）或 RIGHT（右侧）");
            }
            if (group.conditions() == null || group.conditions().isEmpty() || group.conditions().size() > 10) {
                throw new IllegalArgumentException("每个条件组需包含 1 至 10 项条件");
            }
            for (ConditionLeaf leaf : group.conditions()) {
                if (leaf == null || !ALLOWED_FIELDS.contains(leaf.field()) || !ALLOWED_OPS.contains(leaf.op()) || leaf.threshold() == null) {
                    throw new IllegalArgumentException("条件字段、比较符或阈值不受支持");
                }
                if (leaf.budgetSide() != null && !Set.of("LEFT", "RIGHT").contains(leaf.budgetSide())) {
                    throw new IllegalArgumentException("条件项预算归属仅支持 LEFT（左侧）或 RIGHT（右侧）");
                }
                if (BOOL_FIELDS.contains(leaf.field()) && !"EQ".equals(leaf.op())) {
                    throw new IllegalArgumentException("布尔条件字段仅支持等于（EQ）比较：" + leaf.field());
                }
            }
        }
    }

    public static EvalResult evaluate(ConditionTree tree, MarketBarSnapshot bar, PredictionSnapshot prediction) {
        var details = new ArrayList<LeafResult>();
        var groupStates = new ArrayList<TriState>();
        for (ConditionGroup group : tree.groups()) {
            var leafStates = new ArrayList<TriState>();
            for (ConditionLeaf leaf : group.conditions()) {
                LeafResult r = evaluateLeaf(leaf, bar, prediction);
                details.add(r);
                leafStates.add(r.state());
            }
            groupStates.add(combine(group.logic(), leafStates));
        }
        TriState root = combine(tree.rootLogic(), groupStates);
        String summary = switch (root) {
            case TRUE -> "条件组合已满足";
            case FALSE -> "条件组合未满足";
            case INDETERMINATE -> "部分关键数据缺失，当前为待数据状态";
        };
        return new EvalResult(root, List.copyOf(details), summary);
    }

    /** C06: Collect distinct budgetSide tags ("LEFT" / "RIGHT") among groups/leaves that evaluated TRUE. */
    public static java.util.Set<String> matchedBudgetSides(
            ConditionTree tree, MarketBarSnapshot bar, PredictionSnapshot prediction) {
        var sides = new java.util.LinkedHashSet<String>();
        if (tree == null || tree.groups() == null) return sides;
        for (ConditionGroup group : tree.groups()) {
            if (group == null || group.conditions() == null) continue;
            var leafStates = new ArrayList<TriState>();
            var groupLeafSides = new java.util.LinkedHashSet<String>();
            for (ConditionLeaf leaf : group.conditions()) {
                LeafResult r = evaluateLeaf(leaf, bar, prediction);
                leafStates.add(r.state());
                if (r.state() == TriState.TRUE) {
                    String side = leaf.budgetSide() != null ? leaf.budgetSide() : group.budgetSide();
                    if ("LEFT".equals(side) || "RIGHT".equals(side)) {
                        groupLeafSides.add(side);
                    }
                }
            }
            if (combine(group.logic(), leafStates) == TriState.TRUE) {
                if (!groupLeafSides.isEmpty()) {
                    sides.addAll(groupLeafSides);
                } else if ("LEFT".equals(group.budgetSide()) || "RIGHT".equals(group.budgetSide())) {
                    sides.add(group.budgetSide());
                }
            }
        }
        return sides;
    }

    private static TriState combine(String logic, List<TriState> states) {
        if ("ALL".equals(logic)) {
            boolean anyInd = false;
            for (TriState s : states) {
                if (s == TriState.FALSE) return TriState.FALSE;
                if (s == TriState.INDETERMINATE) anyInd = true;
            }
            return anyInd ? TriState.INDETERMINATE : TriState.TRUE;
        }
        boolean anyInd = false;
        for (TriState s : states) {
            if (s == TriState.TRUE) return TriState.TRUE;
            if (s == TriState.INDETERMINATE) anyInd = true;
        }
        return anyInd ? TriState.INDETERMINATE : TriState.FALSE;
    }

    private static LeafResult evaluateLeaf(ConditionLeaf leaf, MarketBarSnapshot bar, PredictionSnapshot pred) {
        String ruleText = leaf.field() + " " + leaf.op() + " " + leaf.threshold().stripTrailingZeros().toPlainString();
        if (leaf.field().startsWith("pred")) {
            if (pred == null) return new LeafResult(leaf.field(), TriState.INDETERMINATE, "—", ruleText, "暂无已生成的五日预测记录");
            if (pred.expired()) return new LeafResult(leaf.field(), TriState.INDETERMINATE, "已过期", ruleText, "五日预测已过期");
            if (!pred.compatible()) return new LeafResult(leaf.field(), TriState.INDETERMINATE, "不兼容", ruleText,
                    pred.unavailableReason() == null ? "预测版本不兼容" : pred.unavailableReason());
            BigDecimal actual = switch (leaf.field()) {
                case "pred5dChangePct" -> pred.day5ChangePct();
                case "predUpDays" -> pred.upDaysCount() == null ? null : BigDecimal.valueOf(pred.upDaysCount());
                case "predMinDropPct" -> pred.minDropPct();
                default -> null;
            };
            if (actual == null) return new LeafResult(leaf.field(), TriState.INDETERMINATE, "—", ruleText, "预测结果缺少对应指标");
            boolean match = compare(actual, leaf.op(), leaf.threshold());
            return new LeafResult(leaf.field(), match ? TriState.TRUE : TriState.FALSE,
                    actual.stripTrailingZeros().toPlainString(), ruleText,
                    match ? "符合预测辅助条件（模型 " + pred.modelId() + "）" : "未满足预测辅助条件");
        }
        if (bar == null || bar.suspended() || bar.staleDate() || bar.closeFen() <= 0) {
            return new LeafResult(leaf.field(), TriState.INDETERMINATE, "—", ruleText, "缺少有效日线行情");
        }
        BigDecimal actual = switch (leaf.field()) {
            case "ma5CrossMa20" -> boolNum(StrategyEntryEngine.isMaCrossUp(bar));
            case "macdGoldenCross" -> boolNum(StrategyEntryEngine.isMacdGoldenCross(bar));
            case "breakoutHigh20" -> boolNum(StrategyEntryEngine.isBreakoutHigh20(bar));
            case "closeAboveMa20" -> bar.ma20() == null ? null : boolNum(BigDecimal.valueOf(bar.closeFen()).movePointLeft(2).compareTo(bar.ma20()) > 0);
            case "closeBelowMa20Pct" -> {
                if (bar.ma20() == null || bar.ma20().signum() <= 0) yield null;
                BigDecimal close = BigDecimal.valueOf(bar.closeFen()).movePointLeft(2);
                yield bar.ma20().subtract(close).multiply(BigDecimal.valueOf(100))
                        .divide(bar.ma20(), 2, RoundingMode.HALF_UP);
            }
            case "drawdown20Pct" -> bar.drawdown20Pct();
            case "rsi14" -> bar.rsi14();
            case "consecutiveDownDays" -> bar.consecutiveDownDays() == null ? null : BigDecimal.valueOf(bar.consecutiveDownDays());
            case "volRatio5v20" -> bar.volRatio5v20();
            default -> null;
        };
        if (actual == null) {
            return new LeafResult(leaf.field(), TriState.INDETERMINATE, "—", ruleText, "指标预热不足或缺少前一交易日");
        }
        boolean match = compare(actual, leaf.op(), leaf.threshold());
        return new LeafResult(leaf.field(), match ? TriState.TRUE : TriState.FALSE,
                actual.stripTrailingZeros().toPlainString(), ruleText, match ? "满足" : "未满足");
    }

    private static BigDecimal boolNum(Boolean v) {
        return v == null ? null : (v ? BigDecimal.ONE : BigDecimal.ZERO);
    }

    private static boolean compare(BigDecimal actual, String op, BigDecimal threshold) {
        int cmp = actual.compareTo(threshold);
        return switch (op) {
            case "EQ" -> cmp == 0;
            case "GT" -> cmp > 0;
            case "GTE" -> cmp >= 0;
            case "LT" -> cmp < 0;
            case "LTE" -> cmp <= 0;
            default -> false;
        };
    }
}
