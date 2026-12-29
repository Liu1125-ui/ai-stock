package com.aistock.market.quotation;

import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 公开规则的特征评分：只做规则化加权，不表示上涨概率。 */
public final class FeatureScore {
    public static final String VERSION = "feature-score-v1";
    public record Factor(String key, String label, int weight, int window, String rule) {}
    public record Spec(String version, int totalWeight, List<Factor> factors, String note) {}
    public record Result(int score, String version, Map<String, Boolean> factors) {}
    public static final List<Factor> FACTORS = List.of(
            new Factor("trend", "收盘价高于 MA20", 25, 20, "收盘价 > MA20（20 个交易日简单均线）"),
            new Factor("momentum", "近 5 个交易日涨幅为正", 25, 5, "收盘价 > 5 个交易日前收盘价"),
            new Factor("volume", "当日成交量不低于前 5 日均量", 15, 5, "5 × 当日成交量 >= 前 5 个交易日（不含当日）成交量之和"),
            new Factor("rsi", "RSI14 位于 50 到 75", 20, 14, "50 <= RSI14 <= 75"),
            new Factor("breakout", "收盘价高于前 20 日最高收盘价", 15, 20, "收盘价 > 前 20 个交易日（不含当日）最高收盘价"));
    private static final Map<String, Integer> WEIGHTS = Map.of(
            "trend", 25, "momentum", 25, "volume", 15, "rsi", 20, "breakout", 15);

    private FeatureScore() {}

    public static Spec spec() {
        return new Spec(VERSION, 100, FACTORS, "评分仅按公开规则对最近 21 个正常交易日行情加权（0–100），不是上涨概率，也不构成投资建议。");
    }

    /** 数据不足或缺失时返回 null，不评分、不按 0 分计。 */
    public static Result score(List<DailyPoint> input) {
        List<DailyPoint> all;
        if (input == null) return null;
        all = new ArrayList<>();
        for (DailyPoint point : input) if (point != null && point.tradeStatus() == 1) all.add(point);
        if (all.size() < 21) return null;
        var window = all.subList(all.size() - 21, all.size());
        var last = window.get(20);
        var close = positive(last.close());
        var ma20 = decimal(last.ma20());
        var rsiValue = decimal(last.rsi14());
        var lastVolume = positive(last.volumeShares());
        if (close == null || ma20 == null || rsiValue == null || lastVolume == null) return null;
        var close15 = positive(window.get(15).close());
        if (close15 == null) return null;
        var sumVolume = BigDecimal.ZERO;
        var maxClose = BigDecimal.ZERO;
        for (int i = 0; i < 20; i++) {
            var prior = window.get(i);
            var priorClose = positive(prior.close());
            if (priorClose == null) return null;
            if (priorClose.compareTo(maxClose) > 0) maxClose = priorClose;
            if (i >= 15) {
                var priorVolume = positive(prior.volumeShares());
                if (priorVolume == null) return null;
                sumVolume = sumVolume.add(priorVolume);
            }
        }
        var factors = new LinkedHashMap<String, Boolean>();
        factors.put("trend", close.compareTo(ma20) > 0);
        factors.put("momentum", close.compareTo(close15) > 0);
        factors.put("volume", lastVolume.multiply(BigDecimal.valueOf(5)).compareTo(sumVolume) >= 0);
        factors.put("rsi", rsiValue.compareTo(BigDecimal.valueOf(50)) >= 0 && rsiValue.compareTo(BigDecimal.valueOf(75)) <= 0);
        factors.put("breakout", close.compareTo(maxClose) > 0);
        int score = 0;
        for (var entry : factors.entrySet()) if (entry.getValue()) score += WEIGHTS.get(entry.getKey());
        return new Result(score, VERSION, java.util.Collections.unmodifiableMap(factors));
    }

    private static BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static BigDecimal positive(String value) {
        var parsed = decimal(value);
        return parsed == null || parsed.signum() <= 0 ? null : parsed;
    }
}
