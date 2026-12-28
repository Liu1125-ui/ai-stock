package com.aistock.user.strategy;

import java.time.Instant;
import java.util.List;

/** 第一阶段（01—05）投资偏好与模板接口记录。 */
public final class InvestmentPreferenceRecords {
    private InvestmentPreferenceRecords() {}

    public record BuyDefaults(
            List<Integer> tranchePcts,
            int minIntervalDays,
            boolean useTrendConfirm,
            boolean usePullback,
            boolean predictionOptional
    ) {}

    public record SellDefaults(
            int takeProfitPct,
            int trailingDrawdownPct,
            int stopLossPct,
            int maxHoldDays,
            boolean techSellEnabled
    ) {}

    public record PreferenceDefaults(
            String styleTemplate,
            String templateVersion,
            String horizon,
            int customHoldDays,
            int reviewCycleDays,
            String entryBias,
            int leftBudgetPct,
            int rightBudgetPct,
            int maxSingleStockPct,
            List<String> indicators,
            boolean notifyInApp,
            boolean notifyEmail,
            boolean dailyDigest,
            boolean quietHoursEnabled,
            int quietStartHour,
            int quietEndHour,
            String notifyFrequency,
            BuyDefaults defaultBuyRules,
            SellDefaults defaultSellRules
    ) {}

    public record StyleTemplate(
            String code,
            String templateVersion,
            String label,
            String description,
            String buySummary,
            String sellSummary,
            List<String> dataRequirements,
            List<String> editableNotes,
            PreferenceDefaults defaults
    ) {}

    public record IndicatorMeta(
            String code,
            String label,
            String dependency,
            String window,
            String status,
            String statusNote,
            String unavailableReason
    ) {}

    public record InvestmentPreferenceInput(
            String styleTemplate,
            String horizon,
            int customHoldDays,
            int reviewCycleDays,
            String entryBias,
            int leftBudgetPct,
            int rightBudgetPct,
            int maxSingleStockPct,
            List<String> indicators,
            boolean notifyInApp,
            boolean notifyEmail,
            boolean dailyDigest,
            boolean quietHoursEnabled,
            int quietStartHour,
            int quietEndHour,
            String notifyFrequency,
            BuyDefaults defaultBuyRules,
            SellDefaults defaultSellRules,
            long revision
    ) {}

    public record InvestmentPreferenceView(
            String styleTemplate,
            String templateVersion,
            String horizon,
            int customHoldDays,
            int reviewCycleDays,
            String entryBias,
            int leftBudgetPct,
            int rightBudgetPct,
            int maxSingleStockPct,
            List<String> indicators,
            boolean notifyInApp,
            boolean notifyEmail,
            boolean dailyDigest,
            boolean quietHoursEnabled,
            int quietStartHour,
            int quietEndHour,
            String notifyFrequency,
            BuyDefaults defaultBuyRules,
            SellDefaults defaultSellRules,
            String onboardingState,
            boolean emailVerified,
            boolean customized,
            long revision,
            Instant updatedAt,
            String disclaimer,
            List<StyleTemplate> templates,
            List<IndicatorMeta> indicatorCatalog
    ) {}
}
