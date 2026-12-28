package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 第四阶段（18—22）仓位与风险约束及冲突处理引擎：按同一账本版本统一校验，缺价绝不按零估值放行。 */
public final class StrategyRiskEngine {
    private StrategyRiskEngine() {}

    public record AccountSnapshot(
            long availableCashFen,
            long frozenBuyCashFen,
            long totalHoldingsMarketValueFen,
            boolean valuationComplete,
            Map<String, Long> stockExposureFen,
            Map<String, Long> industryExposureFen,
            String industryDate,
            long todayBoughtFen,
            int todayTradeCount,
            int consecutiveAddOns,
            Long peakEquityFen,
            boolean equitySnapshotComplete,
            int consecutiveClosedLosses
    ) {}

    public record RiskCheckResult(
            boolean buyAllowed,
            boolean coolingDown,
            boolean indeterminate,
            List<String> blockReasons,
            List<String> notes
    ) {}

    public record ConflictResolution(
            String outcome, // "BUY" | "SELL" | "CONFLICT" | "NONE"
            List<String> priorityOrderedReasons,
            long cappedSellQty
    ) {}

    public static RiskCheckResult checkBuy(
            RiskLimitsConfig limits,
            AccountSnapshot acct,
            String instrumentId,
            String industry,
            long proposedBuyFen,
            int tradingDaysSinceLastSignal
    ) {
        var blocks = new ArrayList<String>();
        var notes = new ArrayList<String>();
        boolean indeterminate = false;
        boolean coolingDown = false;

        if (!acct.valuationComplete()) {
            indeterminate = true;
            blocks.add("部分持仓缺少有效行情估值，总仓位与单股仓位无法完整计算（禁止按零市值放行）");
        }
        long totalEquity = acct.availableCashFen() + acct.frozenBuyCashFen() + acct.totalHoldingsMarketValueFen();
        if (totalEquity <= 0) {
            return new RiskCheckResult(false, false, true, List.of("账户总资产为零或无效"), notes);
        }

        // 18 Total position & min cash reserve (frozen buy cash counted once!)
        long postHoldingsValue = acct.totalHoldingsMarketValueFen() + acct.frozenBuyCashFen() + proposedBuyFen;
        long postCash = acct.availableCashFen() - proposedBuyFen;
        if (postCash < 0) {
            blocks.add("可用资金不足（差额 " + yuan(-postCash) + "）");
        }
        if (acct.valuationComplete()) {
            BigDecimal postPosPct = pct(postHoldingsValue, totalEquity);
            if (postPosPct.compareTo(BigDecimal.valueOf(limits.maxTotalPositionPct())) > 0) {
                blocks.add("成交后总仓位 " + postPosPct + "% 超过上限 " + limits.maxTotalPositionPct() + "%");
            }
            BigDecimal postCashPct = pct(Math.max(0, postCash), totalEquity);
            if (postCashPct.compareTo(BigDecimal.valueOf(limits.minCashReservePct())) < 0) {
                blocks.add("成交后现金保留 " + postCashPct + "% 低于下限 " + limits.minCashReservePct() + "%");
            }
            // 19 Single stock exposure (merged across all strategies!)
            long currentStock = acct.stockExposureFen().getOrDefault(instrumentId, 0L);
            BigDecimal postStockPct = pct(currentStock + proposedBuyFen, totalEquity);
            if (postStockPct.compareTo(BigDecimal.valueOf(limits.maxSingleStockPct())) > 0) {
                blocks.add("合并多策略后单股仓位 " + postStockPct + "% 超过上限 " + limits.maxSingleStockPct() + "%");
            }
            // 19 Industry concentration (dated/sourced; unknown -> note cannot judge!)
            if (limits.maxIndustryPct() != null) {
                if (industry == null || industry.isBlank() || "UNCLASSIFIED".equals(industry)) {
                    indeterminate = true;
                    notes.add("该股行业归属未知（未分类），行业集中度规则无法判定");
                } else {
                    long curInd = acct.industryExposureFen().getOrDefault(industry, 0L);
                    BigDecimal postIndPct = pct(curInd + proposedBuyFen, totalEquity);
                    if (postIndPct.compareTo(BigDecimal.valueOf(limits.maxIndustryPct())) > 0) {
                        blocks.add("行业「" + industry + "」仓位 " + postIndPct + "% 超过上限 " + limits.maxIndustryPct()
                                + "%（分类日期 " + (acct.industryDate() == null ? "未知" : acct.industryDate()) + "）");
                    }
                }
            }
        }

        // 20 Daily budget, trade count, consecutive add-ons & cooldown
        if (limits.dailyMaxBuyFen() != null && acct.todayBoughtFen() + proposedBuyFen > limits.dailyMaxBuyFen()) {
            blocks.add("当日累计买入将超过上限 " + yuan(limits.dailyMaxBuyFen()));
        }
        if (limits.dailyMaxTrades() != null && acct.todayTradeCount() >= limits.dailyMaxTrades()) {
            blocks.add("当日交易次数已达上限 " + limits.dailyMaxTrades() + " 次");
        }
        if (limits.maxConsecutiveAddOns() != null && acct.consecutiveAddOns() >= limits.maxConsecutiveAddOns()) {
            blocks.add("连续加仓次数已达上限 " + limits.maxConsecutiveAddOns() + " 次");
        }
        if (limits.cooldownTradingDays() > 0 && tradingDaysSinceLastSignal >= 0
                && tradingDaysSinceLastSignal < limits.cooldownTradingDays()) {
            coolingDown = true;
            blocks.add("策略冷却中（距上次触发 " + tradingDaysSinceLastSignal + " 日，需满 " + limits.cooldownTradingDays() + " 日）");
        }

        // 21 Drawdown & consecutive closed losses cooldown (keeps SELL & risk alerts active!)
        if (limits.maxDrawdownStopBuyPct() != null) {
            if (!acct.equitySnapshotComplete() || acct.peakEquityFen() == null || acct.peakEquityFen() <= 0) {
                indeterminate = true;
                notes.add("缺失完整历史资产快照，账户最大回撤暂停条件无法判断");
            } else {
                BigDecimal dd = pct(Math.max(0, acct.peakEquityFen() - totalEquity), acct.peakEquityFen());
                if (dd.compareTo(BigDecimal.valueOf(limits.maxDrawdownStopBuyPct())) >= 0) {
                    coolingDown = true;
                    blocks.add("账户峰值回撤 " + dd + "% 已达暂停买入阈值 " + limits.maxDrawdownStopBuyPct() + "%（卖出与风控提醒保留）");
                }
            }
        }
        if (limits.consecutiveLossCooldownCount() != null
                && acct.consecutiveClosedLosses() >= limits.consecutiveLossCooldownCount()) {
            coolingDown = true;
            blocks.add("已连续亏损 " + acct.consecutiveClosedLosses() + " 笔，进入冷静期（暂停新增买入）");
        }

        return new RiskCheckResult(blocks.isEmpty(), coolingDown, indeterminate, List.copyOf(blocks), List.copyOf(notes));
    }

    /** 22 冲突处理：优先级 交易资格 -> 风险限制 -> 止损 -> 止盈 -> 常规卖出 -> 买入；反向同时触发输出一次 CONFLICT。 */
    public static ConflictResolution resolveConflict(
            boolean buyTriggered,
            List<String> buyReasons,
            List<StrategyExitEngine.ExitTrigger> exitTriggers,
            List<String> riskBlockReasons,
            long availableSellQty
    ) {
        var ordered = new ArrayList<String>();
        boolean hasSell = exitTriggers != null && exitTriggers.stream()
                .anyMatch(t -> !t.pausedForReview() && (
                        t.suggestedSellQty() > 0
                                || "STOP_LOSS".equals(t.ruleCode())
                                || "TRAILING_STOP".equals(t.ruleCode())));
        boolean hasReviewReminder = exitTriggers != null && exitTriggers.stream()
                .anyMatch(t -> "TIME_EXIT".equals(t.ruleCode()) || t.pausedForReview());
        long requestedSell = 0L;
        if (riskBlockReasons != null) {
            for (String r : riskBlockReasons) ordered.add("[风险限制] " + r);
        }
        if (exitTriggers != null) {
            for (String code : List.of("STOP_LOSS", "TRAILING_STOP", "TIER_TAKE_PROFIT", "TAKE_PROFIT", "TECH_SELL", "TIME_EXIT", "REVIEW")) {
                for (var t : exitTriggers) {
                    if (code.equals(t.ruleCode())) {
                        ordered.add("[" + t.label() + "] " + t.detail());
                        if (!t.pausedForReview()) requestedSell += t.suggestedSellQty();
                    }
                }
            }
        }
        if (buyTriggered && buyReasons != null) {
            for (String b : buyReasons) ordered.add("[买入条件] " + b);
        }
        long cappedSell = Math.min(Math.max(0L, availableSellQty), requestedSell);
        if (buyTriggered && hasSell) {
            return new ConflictResolution("CONFLICT", List.copyOf(ordered), cappedSell);
        }
        if (hasSell) {
            return new ConflictResolution("SELL", List.copyOf(ordered), cappedSell);
        }
        if (buyTriggered) {
            return new ConflictResolution("BUY", List.copyOf(ordered), 0L);
        }
        if (hasReviewReminder) {
            return new ConflictResolution("REVIEW", List.copyOf(ordered), 0L);
        }
        return new ConflictResolution("NONE", List.copyOf(ordered), 0L);
    }

    private static BigDecimal pct(long part, long whole) {
        return BigDecimal.valueOf(part).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(whole), 2, RoundingMode.HALF_UP);
    }

    private static String yuan(long fen) {
        return BigDecimal.valueOf(fen).movePointLeft(2).toPlainString() + " 元";
    }
}
