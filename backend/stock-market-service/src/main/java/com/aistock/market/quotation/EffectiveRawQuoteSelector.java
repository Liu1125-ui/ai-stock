package com.aistock.market.quotation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A01/A02 统一有效未复权（RAW）报价选择器（纯函数，无副作用）：
 * - 先排除未发布、证券不符、口径不符、未来日期和价格无效记录；
 * - 按交易日从新到旧排列，同日按既定来源优先级（tushare > baostock）、发布时间与版本编号稳定决胜；
 * - 交换输入顺序后结果完全不变。
 */
public final class EffectiveRawQuoteSelector {
    private EffectiveRawQuoteSelector() {}

    public record Candidate(
            String instrumentId,
            String versionId,
            String provider,
            String priceBasis,
            String status,
            LocalDate tradeDate,
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            BigDecimal close,
            int tradeStatus,
            Instant publishedAt
    ) {}

    public static Optional<Candidate> select(
            List<Candidate> candidates,
            String instrumentId,
            LocalDate asOfDate,
            String requiredBasis) {
        if (candidates == null || candidates.isEmpty() || instrumentId == null || instrumentId.isBlank()) {
            return Optional.empty();
        }
        String basis = (requiredBasis == null || requiredBasis.isBlank()) ? "RAW" : requiredBasis;
        return candidates.stream()
                .filter(c -> isEligible(c, instrumentId, asOfDate, basis))
                .max(COMPARATOR);
    }

    /** 仅选择正常交易（tradeStatus == 1）的最新有效报价，供需要可用成交参考价的调用方使用。 */
    public static Optional<Candidate> selectLatestTradable(
            List<Candidate> candidates,
            String instrumentId,
            LocalDate asOfDate,
            String requiredBasis) {
        if (candidates == null || candidates.isEmpty() || instrumentId == null || instrumentId.isBlank()) {
            return Optional.empty();
        }
        String basis = (requiredBasis == null || requiredBasis.isBlank()) ? "RAW" : requiredBasis;
        return candidates.stream()
                .filter(c -> isEligible(c, instrumentId, asOfDate, basis) && c.tradeStatus() == 1)
                .max(COMPARATOR);
    }

    private static boolean isEligible(Candidate c, String instrumentId, LocalDate asOfDate, String basis) {
        if (c == null) return false;
        if (!instrumentId.equals(c.instrumentId())) return false;
        if (!basis.equals(c.priceBasis())) return false;
        if (!"AVAILABLE".equals(c.status())) return false;
        if (c.versionId() == null || c.versionId().isBlank()) return false;
        if (c.tradeDate() == null) return false;
        if (asOfDate != null && c.tradeDate().isAfter(asOfDate)) return false;
        if (c.tradeStatus() == 1) {
            if (c.close() == null || c.close().signum() <= 0) return false;
            if (c.open() != null && c.open().signum() <= 0) return false;
            if (c.high() != null && c.high().signum() <= 0) return false;
            if (c.low() != null && c.low().signum() <= 0) return false;
            if (c.high() != null && c.low() != null && c.high().compareTo(c.low()) < 0) return false;
            return true;
        }
        // Suspended rows remain eligible in select() so callers surface SUSPENDED instead of silently falling back.
        return true;
    }

    private static int providerRank(String provider) {
        if ("tushare".equalsIgnoreCase(provider)) return 2;
        if ("baostock".equalsIgnoreCase(provider)) return 1;
        return 0;
    }

    // max() selects the greatest element under this comparator: newest tradeDate, highest providerRank, latest publishedAt, versionId.
    private static final Comparator<Candidate> COMPARATOR = Comparator
            .comparing(Candidate::tradeDate)
            .thenComparingInt(c -> providerRank(c.provider()))
            .thenComparing(c -> c.publishedAt() == null ? Instant.EPOCH : c.publishedAt())
            .thenComparing(Candidate::versionId);
}
