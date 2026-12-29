package com.aistock.market.quotation;

import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 同一交易日、同一样本口径的市场情绪与排行计算（纯函数，便于复算）。 */
public final class MarketBreadthCalculator {
    public record Ranked(int rank, String instrumentId, String name, String date, String close,
                         String changePercent, String amountYuan, String return5, String return20) {}
    public record Excluded(int noData, int staleDate, int suspended, int invalid, int noPrevious) {}
    public record Bucket(String key, String label, int count, String tone) {}
    public record SummaryMetrics(String totalAmountYuan, int amountMissing, int limitUpApprox, int limitDownApprox,
                                 int strongUp, int strongDown, String limitRuleNote, List<Bucket> distribution) {}
    public record Report(String tradeDate, int directoryTotal, int participated, int up, int down, int flat,
                         int excluded, Excluded excludedReasons, Map<String, List<Ranked>> rankings,
                         SummaryMetrics metrics) {}
    private static final String LIMIT_RULE_NOTE =
            "按收盘涨跌幅与当前证券简称近似估算（主板 10%、双创 20%、当前含 ST 简称 5%），不含历史逐日 ST 状态、除权与盘中炸板口径。";
    private static final BigDecimal FIVE = BigDecimal.valueOf(5);
    private static final BigDecimal SEVEN = BigDecimal.valueOf(7);
    private static final BigDecimal THREE = BigDecimal.valueOf(3);
    private static final BigDecimal LIMIT_MAIN = new BigDecimal("9.8");
    private static final BigDecimal LIMIT_DUAL = new BigDecimal("19.5");
    private static final BigDecimal LIMIT_ST = new BigDecimal("4.8");
    private record Row(String instrumentId, String name, String date, String close, String changePercent,
                       String amountYuan, String return5, String return20, BigDecimal change, BigDecimal amount,
                       BigDecimal r5, BigDecimal r20) {}

    public static final List<String> TYPES = List.of("GAIN", "LOSS", "TURNOVER", "RETURN5", "RETURN20");

    private MarketBreadthCalculator() {}

    public static Report compute(MarketSnapshotService.Snapshot snapshot) {
        int directoryTotal = snapshot.directory().size();
        if (snapshot.tradeDate() == null) {
            return new Report(null, directoryTotal, 0, 0, 0, 0, directoryTotal,
                    new Excluded(directoryTotal, 0, 0, 0, 0), emptyRankings(),
                    new SummaryMetrics(null, 0, 0, 0, 0, 0, LIMIT_RULE_NOTE, emptyBuckets()));
        }
        int noData = 0, stale = 0, suspended = 0, invalid = 0, noPrevious = 0, up = 0, down = 0, flat = 0;
        int amountMissing = 0, amountPresent = 0, limitUp = 0, limitDown = 0, strongUp = 0, strongDown = 0;
        int[] bucketCounts = new int[9];
        BigDecimal totalAmount = BigDecimal.ZERO;
        var rows = new ArrayList<Row>();
        for (var entry : snapshot.directory()) {
            var series = snapshot.series().get(entry.instrumentId());
            if (series == null || series.points().isEmpty()) { noData++; continue; }
            var last = series.last();
            if (last.date() == null || !last.date().equals(snapshot.tradeDate())) { stale++; continue; }
            if (last.tradeStatus() != 1) { suspended++; continue; }
            var close = positive(last.close());
            if (close == null) { invalid++; continue; }
            var prev = previousValid(series.points());
            if (prev == null) { noPrevious++; continue; }
            var change = close.subtract(prev).multiply(BigDecimal.valueOf(100)).divide(prev, 4, RoundingMode.HALF_UP);
            int sign = change.signum();
            if (sign > 0) up++; else if (sign < 0) down++; else flat++;
            var valid = new ArrayList<BigDecimal>();
            for (var point : series.points()) {
                if (point.tradeStatus() != 1) continue;
                var value = positive(point.close());
                if (value == null) { valid.clear(); break; }
                valid.add(value);
            }
            BigDecimal r5 = stageReturn(valid, close, 5);
            BigDecimal r20 = stageReturn(valid, close, 20);
            var amount = positive(last.amountYuan());
            if (amount == null) amountMissing++;
            else { totalAmount = totalAmount.add(amount); amountPresent++; }
            if (change.compareTo(FIVE) >= 0) strongUp++;
            if (change.compareTo(FIVE.negate()) <= 0) strongDown++;
            var limitThreshold = limitThreshold(entry.instrumentId(), entry.name());
            if (change.compareTo(limitThreshold) >= 0) limitUp++;
            if (change.compareTo(limitThreshold.negate()) <= 0) limitDown++;
            bucketCounts[bucketIndex(change)]++;
            rows.add(new Row(entry.instrumentId(), entry.name(), last.date(), plain(close), change.toPlainString(),
                    amount == null ? null : amount.stripTrailingZeros().toPlainString(),
                    r5 == null ? null : r5.toPlainString(), r20 == null ? null : r20.toPlainString(), change, amount, r5, r20));
        }
        int participated = up + down + flat;
        int excluded = noData + stale + suspended + invalid + noPrevious;
        var rankings = new LinkedHashMap<String, List<Ranked>>();
        rankings.put("GAIN", rank(rows, Comparator.comparing((Row r) -> r.change()).reversed().thenComparing(Row::instrumentId), r -> r.change().signum() > 0));
        rankings.put("LOSS", rank(rows, Comparator.comparing(Row::change).thenComparing(Row::instrumentId), r -> r.change().signum() < 0));
        rankings.put("TURNOVER", rank(rows, Comparator.comparing((Row r) -> r.amount()).reversed().thenComparing(Row::instrumentId), r -> r.amount() != null));
        rankings.put("RETURN5", rank(rows, Comparator.comparing((Row r) -> r.r5()).reversed().thenComparing(Row::instrumentId), r -> r.r5() != null));
        rankings.put("RETURN20", rank(rows, Comparator.comparing((Row r) -> r.r20()).reversed().thenComparing(Row::instrumentId), r -> r.r20() != null));
        var metrics = new SummaryMetrics(
                amountPresent > 0 ? totalAmount.stripTrailingZeros().toPlainString() : null,
                amountMissing, limitUp, limitDown, strongUp, strongDown, LIMIT_RULE_NOTE,
                buildBuckets(bucketCounts));
        return new Report(snapshot.tradeDate(), directoryTotal, participated, up, down, flat, excluded,
                new Excluded(noData, stale, suspended, invalid, noPrevious), rankings, metrics);
    }

    private static BigDecimal limitThreshold(String instrumentId, String name) {
        if (instrumentId != null && (instrumentId.startsWith("SZ30") || instrumentId.startsWith("SH68"))) {
            return LIMIT_DUAL;
        }
        if (name != null && name.toUpperCase(java.util.Locale.ROOT).contains("ST")) {
            return LIMIT_ST;
        }
        return LIMIT_MAIN;
    }

    private static int bucketIndex(BigDecimal change) {
        if (change.compareTo(SEVEN.negate()) < 0) return 0;
        if (change.compareTo(FIVE.negate()) < 0) return 1;
        if (change.compareTo(THREE.negate()) < 0) return 2;
        if (change.signum() < 0) return 3;
        if (change.signum() == 0) return 4;
        if (change.compareTo(THREE) <= 0) return 5;
        if (change.compareTo(FIVE) <= 0) return 6;
        if (change.compareTo(SEVEN) <= 0) return 7;
        return 8;
    }

    private static List<Bucket> emptyBuckets() { return buildBuckets(new int[9]); }

    private static List<Bucket> buildBuckets(int[] c) {
        return List.of(
                new Bucket("LT_M7", "<-7%", c[0], "down"),
                new Bucket("M7_M5", "-7~-5%", c[1], "down"),
                new Bucket("M5_M3", "-5~-3%", c[2], "down"),
                new Bucket("M3_0", "-3~0%", c[3], "down"),
                new Bucket("FLAT", "0%", c[4], "flat"),
                new Bucket("0_3", "0~3%", c[5], "up"),
                new Bucket("3_5", "3~5%", c[6], "up"),
                new Bucket("5_7", "5~7%", c[7], "up"),
                new Bucket("GT_7", ">7%", c[8], "up"));
    }

    private static Map<String, List<Ranked>> emptyRankings() {
        var map = new LinkedHashMap<String, List<Ranked>>();
        for (var type : TYPES) map.put(type, List.of());
        return map;
    }

    private static List<Ranked> rank(List<Row> rows, Comparator<Row> order, java.util.function.Predicate<Row> filter) {
        var sorted = rows.stream().filter(filter).sorted(order).toList();
        var out = new ArrayList<Ranked>(sorted.size());
        int rank = 1;
        for (var row : sorted) {
            out.add(new Ranked(rank++, row.instrumentId(), row.name(), row.date(), row.close(), row.changePercent(),
                    row.amountYuan(), row.return5(), row.return20()));
        }
        return List.copyOf(out);
    }

    private static BigDecimal previousValid(List<DailyPoint> points) {
        for (int i = points.size() - 2; i >= 0; i--) {
            var point = points.get(i);
            if (point.tradeStatus() != 1) continue;
            var close = positive(point.close());
            if (close != null) return close;
        }
        return null;
    }

    private static BigDecimal stageReturn(List<BigDecimal> validCloses, BigDecimal close, int tradingDays) {
        if (validCloses.size() < tradingDays + 1) return null;
        if (validCloses.get(validCloses.size() - 1).compareTo(close) != 0) return null;
        var previous = validCloses.get(validCloses.size() - 1 - tradingDays);
        if (previous.signum() <= 0) return null;
        return close.subtract(previous).multiply(BigDecimal.valueOf(100)).divide(previous, 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal positive(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            var parsed = new BigDecimal(value.trim());
            return parsed.signum() > 0 ? parsed : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static String plain(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}
