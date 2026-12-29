package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import com.aistock.user.watchlist.BoardLotRules;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 第三阶段（11—17）退出与持有复核纯计算引擎：基于有效未复权收盘价与含费剩余成本。 */
public final class StrategyExitEngine {
    private StrategyExitEngine() {}

    public record ExitTrigger(
            String ruleCode, // STOP_LOSS | TRAILING_STOP | TAKE_PROFIT | TIER_TAKE_PROFIT | TECH_SELL | TIME_EXIT | REVIEW
            String label,
            String tierKey,
            long suggestedSellQty,
            String detail,
            boolean pausedForReview
    ) {}

    public record ExitEvaluation(
            long updatedPeakCloseFen,
            LocalDate updatedPeakDate,
            BigDecimal profitPct,
            List<ExitTrigger> triggers,
            List<String> restrictions,
            boolean pendingData
    ) {}

    public static ExitEvaluation evaluate(
            ExitPlanConfig cfg,
            MarketBarSnapshot bar,
            long heldQty,
            long availableSellQty,
            long avgCostFenInclFee,
            long initialPlanQty,
            Long prevPeakCloseFen,
            LocalDate prevPeakDate,
            Set<String> executedTierKeys,
            int holdingTradingDays,
            PredictionSnapshot prediction,
            boolean predictionVerifiedAlreadyNotified
    ) {
        long peakClose = prevPeakCloseFen == null ? 0L : prevPeakCloseFen;
        LocalDate peakDate = prevPeakDate;
        var triggers = new ArrayList<ExitTrigger>();
        var restrictions = new ArrayList<String>();

        if (heldQty <= 0) {
            return new ExitEvaluation(0L, null, null, List.of(), List.of("当前无模拟持仓"), false);
        }
        if (bar == null || bar.suspended() || bar.staleDate() || bar.closeFen() <= 0) {
            restrictions.add(bar != null && bar.suspended() ? "当日停牌，仅保留风险提示、不可模拟卖出" : "缺少有效收盘价，待数据");
            return new ExitEvaluation(peakClose, peakDate, null, triggers, restrictions, true);
        }
        if (availableSellQty <= 0) {
            restrictions.add("当前可卖数量为 0（可能受冻结或 T+1 限制）");
        }

        // Peak close only moves upward on valid non-abnormal closes.
        if (!bar.abnormalJump() && bar.closeFen() > peakClose) {
            peakClose = bar.closeFen();
            peakDate = bar.tradeDate();
        }

        BigDecimal profitPct = avgCostFenInclFee > 0
                ? BigDecimal.valueOf(bar.closeFen() - avgCostFenInclFee)
                        .multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(avgCostFenInclFee), 2, RoundingMode.HALF_UP)
                : null;
        boolean pendingData = false;
        if (avgCostFenInclFee <= 0 && (cfg.fixedTakeProfitPct() != null || cfg.fixedStopLossPct() != null
                || cfg.maxLossAmountFen() != null
                || (cfg.tieredTakeProfit() != null && !cfg.tieredTakeProfit().isEmpty())
                || (cfg.trailingActivationPct() != null && cfg.trailingActivationPct() > 0))) {
            restrictions.add("缺少有效含费持仓成本，收益率类止盈止损暂无法判定");
            pendingData = true;
        }
        long totalLossFen = avgCostFenInclFee > 0 ? (avgCostFenInclFee - bar.closeFen()) * heldQty : 0L;

        // 14 Fixed Stop Loss (<= exact unrounded boundary triggers!)
        if (cfg.fixedStopLossPriceFen() != null && bar.closeFen() <= cfg.fixedStopLossPriceFen()) {
            triggers.add(new ExitTrigger("STOP_LOSS", "固定价格止损", "SL_PRICE", availableSellQty,
                    "收盘价 " + yuan(bar.closeFen()) + " ≤ 止损价 " + yuan(cfg.fixedStopLossPriceFen()), false));
        }
        if (cfg.fixedStopLossPct() != null && cfg.fixedStopLossPct() > 0 && avgCostFenInclFee > 0
                && reachesLossPct(bar.closeFen(), avgCostFenInclFee, cfg.fixedStopLossPct())) {
            triggers.add(new ExitTrigger("STOP_LOSS", "固定比例止损", "SL_PCT", availableSellQty,
                    "收益率 " + profitPct + "% ≤ -" + cfg.fixedStopLossPct() + "%", false));
        }
        if (cfg.maxLossAmountFen() != null && avgCostFenInclFee > 0 && totalLossFen >= cfg.maxLossAmountFen()) {
            triggers.add(new ExitTrigger("STOP_LOSS", "单股最大亏损止损", "SL_AMT", availableSellQty,
                    "浮动亏损 " + yuan(totalLossFen) + " ≥ 上限 " + yuan(cfg.maxLossAmountFen()), false));
        }

        // 13 Trailing Take Profit / Drawdown stop (pauses on abnormal jump / ex-dividend!)
        if (cfg.trailingDrawdownPct() != null && peakClose > 0) {
            if (bar.abnormalJump()) {
                triggers.add(new ExitTrigger("REVIEW", "疑似除权异常，移动止盈已暂停", "TRAILING_JUMP_REVIEW", 0,
                        "行情出现异常跳变，请人工核对复权/分红后再恢复移动止盈", true));
            } else {
                boolean activated = cfg.trailingActivationPct() == null || cfg.trailingActivationPct() <= 0
                        || (avgCostFenInclFee > 0 && reachesProfitPct(peakClose, avgCostFenInclFee, cfg.trailingActivationPct()));
                if (activated) {
                    long stopLine = BigDecimal.valueOf(peakClose)
                            .multiply(BigDecimal.valueOf(100 - cfg.trailingDrawdownPct()))
                            .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
                            .longValueExact();
                    if (bar.closeFen() <= stopLine) {
                        BigDecimal dd = BigDecimal.valueOf(peakClose - bar.closeFen())
                                .multiply(BigDecimal.valueOf(100))
                                .divide(BigDecimal.valueOf(peakClose), 2, RoundingMode.HALF_UP);
                        String peakTag = peakDate == null ? bar.tradeDate().toString() : peakDate.toString();
                        triggers.add(new ExitTrigger("TRAILING_STOP", "移动止盈回撤触发", "TRAILING_" + peakTag, availableSellQty,
                                "峰值 " + yuan(peakClose) + "，回撤 " + dd + "%，观察线 " + yuan(stopLine), false));
                    }
                }
            }
        }

        // 12 Tiered Take Profit (base = initialPlanQty, last tier clears remaining, truncated by availableSellQty & STAR odd-lot rules!)
        if (cfg.tieredTakeProfit() != null && !cfg.tieredTakeProfit().isEmpty() && avgCostFenInclFee > 0) {
            long baseQty = initialPlanQty > 0 ? initialPlanQty : heldQty;
            for (int i = 0; i < cfg.tieredTakeProfit().size(); i++) {
                TakeProfitTier tier = cfg.tieredTakeProfit().get(i);
                String key = "TP_TIER_" + (i + 1);
                if (executedTierKeys != null && executedTierKeys.contains(key)) continue;
                if (reachesProfitPct(bar.closeFen(), avgCostFenInclFee, tier.profitPct())) {
                    long rawTarget = tier.sellRemaining()
                            ? availableSellQty
                            : Math.min(availableSellQty, (baseQty * tier.sellPct()) / 100L);
                    long target = clampSellQty(bar.instrumentId(), rawTarget, availableSellQty);
                    triggers.add(new ExitTrigger("TIER_TAKE_PROFIT", "分批止盈第 " + (i + 1) + " 级", key, target,
                            "收益率 " + profitPct + "% ≥ +" + tier.profitPct() + "%，计划卖出 " + target + " 股（基数 " + baseQty + " 股）", false));
                }
            }
        }

        // 11 Fixed Take Profit (>= exact unrounded boundary triggers!)
        if (cfg.fixedTakeProfitPct() != null && avgCostFenInclFee > 0
                && (executedTierKeys == null || !executedTierKeys.contains("TP_FIXED"))
                && reachesProfitPct(bar.closeFen(), avgCostFenInclFee, cfg.fixedTakeProfitPct())) {
            int sellPct = cfg.fixedTakeProfitSellPct() == null ? 100 : cfg.fixedTakeProfitSellPct();
            long rawTarget = Math.min(availableSellQty, (heldQty * sellPct) / 100L);
            long target = clampSellQty(bar.instrumentId(), rawTarget, availableSellQty);
            triggers.add(new ExitTrigger("TAKE_PROFIT", "固定止盈触发", "TP_FIXED", target,
                    "收益率 " + profitPct + "% ≥ +" + cfg.fixedTakeProfitPct() + "%，成本基准 " + yuan(avgCostFenInclFee), false));
        }

        // 15 Technical Sell (MA dead cross, MACD dead cross, RSI drop, break low, volume drop)
        if (cfg.techSellMaDeadCross()) {
            if (bar.ma5() == null || bar.prevMa5() == null || bar.ma20() == null || bar.prevMa20() == null) {
                restrictions.add("缺少前一日或当日均线数据，MA5 下穿 MA20 待数据");
                pendingData = true;
            } else if (bar.prevMa5().compareTo(bar.prevMa20()) >= 0 && bar.ma5().compareTo(bar.ma20()) < 0) {
                triggers.add(new ExitTrigger("TECH_SELL", "MA5 下穿 MA20", "TECH_MA_DEAD", availableSellQty,
                        "均线死叉（前日 MA5≥MA20，今日 MA5<MA20）", false));
            }
        }
        if (cfg.techSellMacdDeadCross()) {
            if (bar.dif() == null || bar.prevDif() == null || bar.dea() == null || bar.prevDea() == null) {
                restrictions.add("缺少前一日或当日 MACD 数据，MACD 死叉待数据");
                pendingData = true;
            } else if (bar.prevDif().compareTo(bar.prevDea()) >= 0 && bar.dif().compareTo(bar.dea()) < 0) {
                triggers.add(new ExitTrigger("TECH_SELL", "MACD 死叉", "TECH_MACD_DEAD", availableSellQty,
                        "动能转弱（前日 DIF≥DEA，今日 DIF<DEA）", false));
            }
        }
        if (cfg.techSellRsiFromHigh() != null) {
            if (bar.prevRsi14() == null || bar.rsi14() == null) {
                restrictions.add("缺少 RSI14 连续数据，RSI 高位回落待数据");
                pendingData = true;
            } else if (bar.prevRsi14().compareTo(BigDecimal.valueOf(cfg.techSellRsiFromHigh())) >= 0
                    && bar.rsi14().compareTo(BigDecimal.valueOf(cfg.techSellRsiFromHigh())) < 0) {
                triggers.add(new ExitTrigger("TECH_SELL", "RSI 从高位回落", "TECH_RSI_DROP", availableSellQty,
                        "RSI14 从 " + bar.prevRsi14() + " 回落至 " + bar.rsi14(), false));
            }
        }
        if (cfg.techSellBreakRecentLow()) {
            if (bar.lowClose20ExclTodayFen() == null) {
                restrictions.add("历史交易日不足 20 日，跌破前低待数据");
                pendingData = true;
            } else if (bar.closeFen() < bar.lowClose20ExclTodayFen()) {
                triggers.add(new ExitTrigger("TECH_SELL", "跌破近 20 日收盘低点", "TECH_BREAK_LOW", availableSellQty,
                        "收盘价 " + yuan(bar.closeFen()) + " < 前期低点 " + yuan(bar.lowClose20ExclTodayFen()), false));
            }
        }
        if (cfg.techSellVolumeDrop()) {
            if (bar.volRatio5v20() == null || bar.ret1dPct() == null) {
                restrictions.add("缺少完整量比或涨跌幅数据，放量下跌待数据");
                pendingData = true;
            } else if (bar.volRatio5v20().compareTo(new BigDecimal("1.5")) >= 0
                    && bar.ret1dPct().compareTo(new BigDecimal("-3")) <= 0) {
                triggers.add(new ExitTrigger("TECH_SELL", "放量下跌", "TECH_VOL_DROP", availableSellQty,
                        "量比 " + bar.volRatio5v20() + " 且单日跌幅 " + bar.ret1dPct() + "%", false));
            }
        }

        // 16 Time Exit & Prediction Verified Reminder (first fill day = Day 0, emitted once)
        if (cfg.maxHoldTradingDays() != null && holdingTradingDays >= cfg.maxHoldTradingDays()) {
            String timeKey = "TIME_MAX_" + cfg.maxHoldTradingDays();
            if (executedTierKeys == null || !executedTierKeys.contains(timeKey)) {
                triggers.add(new ExitTrigger("TIME_EXIT", "达到最大持有交易日", timeKey, 0,
                        "已持有 " + holdingTradingDays + " 个交易日（上限 " + cfg.maxHoldTradingDays() + " 日），请复核持有逻辑", false));
            }
        }
        if (cfg.remindOnPredictionVerified() && prediction != null && !predictionVerifiedAlreadyNotified
                && prediction.totalDays() > 0 && prediction.verifiedDays() >= prediction.totalDays()) {
            triggers.add(new ExitTrigger("TIME_EXIT", "五日预测核验已完成", "PRED_VERIFIED_" + prediction.predictionId(), 0,
                    "关联预测已核验 " + prediction.verifiedDays() + "/" + prediction.totalDays() + " 日，建议对照检查仓位", false));
        }

        return new ExitEvaluation(peakClose, peakDate, profitPct, List.copyOf(triggers), List.copyOf(restrictions), pendingData);
    }

    private static boolean reachesProfitPct(long closeFen, long avgCostFen, int thresholdPct) {
        // Exact cross-multiplied integer check: (close - cost) * 100 >= thresholdPct * cost.
        BigDecimal lhs = BigDecimal.valueOf(closeFen - avgCostFen).multiply(BigDecimal.valueOf(100));
        BigDecimal rhs = BigDecimal.valueOf(avgCostFen).multiply(BigDecimal.valueOf(thresholdPct));
        return lhs.compareTo(rhs) >= 0;
    }

    private static boolean reachesLossPct(long closeFen, long avgCostFen, int lossPctPositive) {
        // Exact cross-multiplied integer check: (close - cost) * 100 <= -lossPctPositive * cost.
        BigDecimal lhs = BigDecimal.valueOf(closeFen - avgCostFen).multiply(BigDecimal.valueOf(100));
        BigDecimal rhs = BigDecimal.valueOf(avgCostFen).multiply(BigDecimal.valueOf(-lossPctPositive));
        return lhs.compareTo(rhs) <= 0;
    }

    private static long clampSellQty(String instrumentId, long target, long availableSellQty) {
        if (target <= 0 || availableSellQty <= 0) return 0L;
        if (instrumentId != null && BoardLotRules.isStarBoard(instrumentId) && availableSellQty < 200L) {
            return availableSellQty;
        }
        return Math.min(target, availableSellQty);
    }

    private static String yuan(long fen) {
        return BigDecimal.valueOf(fen).movePointLeft(2).toPlainString() + " 元";
    }
}
