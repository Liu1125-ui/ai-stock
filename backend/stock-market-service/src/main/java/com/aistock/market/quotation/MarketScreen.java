package com.aistock.market.quotation;
import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import jakarta.annotation.PreDestroy;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
public class MarketScreen {
    public record RuleSpec(String key, String label, int window, String rule, boolean excludesToday) {}
    public record Hit(String instrumentId, String name, String date, Set<String> rules, FeatureScore.Result score) {}
    public record Status(String state, int scanned, int skipped, int failed, List<Hit> items, String finished,
                         IndustryReview.Report industry, String tradeDate, int participated, int missing,
                         Map<String, Integer> missingReasons, List<RuleSpec> rulesSpec, FeatureScore.Spec scoreSpec,
                         boolean industryConfigured) {}
    public static final List<RuleSpec> RULES = List.of(
            new RuleSpec("ma", "MA5 上穿 MA20", 2, "前一日 MA5 <= MA20 且当日 MA5 > MA20", false),
            new RuleSpec("macd", "DIF 上穿 DEA", 2, "前一日 DIF <= DEA 且当日 DIF > DEA", false),
            new RuleSpec("high", "收盘突破前 20 日最高价", 20, "收盘价 > 前 20 个交易日最高价（不含当日）", true),
            new RuleSpec("volume", "成交量达到前 5 日均量的 2 倍", 5, "当日成交量 >= 前 5 个交易日平均成交量 × 2（不含当日）", true),
            new RuleSpec("rise", "近 5 日收盘涨幅为正", 5, "收盘价 > 5 个交易日前收盘价", false),
            new RuleSpec("rsi", "RSI14 大于 50", 14, "RSI14 > 50", false));
    private static final List<String> REASONS = List.of("noData", "staleDate", "suspended", "invalid");
    @Value("${aistock.industry.file:}")
    private String industryFile = "";
    private final MarketSnapshotService snapshots;
    private final IndustrySnapshotStore industrySnapshots;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Status status = empty("IDLE", null);

    public MarketScreen(MarketSnapshotService snapshots) {
        this(snapshots, null);
    }

    @Autowired
    public MarketScreen(MarketSnapshotService snapshots, IndustrySnapshotStore industrySnapshots) {
        this.snapshots = snapshots;
        this.industrySnapshots = industrySnapshots;
    }

    @PreDestroy void close() { worker.shutdownNow(); }
    Status snapshot() { return status; }

    @GetMapping("/api/v1/instruments/screen")
    public synchronized ApiResponse<?> read(@RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        var current = status;
        if (current.state().equals("IDLE") || current.finished() != null &&
                Instant.parse(current.finished()).plusSeconds(current.state().equals("FAILED") ? 30 : 600).isBefore(Instant.now())) {
            status = empty("RUNNING", null);
            worker.submit(this::scan);
        }
        return ApiResponse.success(status, TraceIds.normalize(trace));
    }

    void scan() {
        try {
            var review = industrySnapshots == null ? new IndustryReview(List.of()) : industrySnapshots.load();
            if (review.snapshotDate() == null) review = IndustryReview.load(industryFile);
            status = compute(snapshots.load(), review, review.snapshotDate() != null, Instant.now().toString());
        } catch (RuntimeException ex) {
            status = empty("FAILED", Instant.now().toString());
        }
    }

    static Status compute(MarketSnapshotService.Snapshot snapshot, IndustryReview review, boolean industryConfigured, String finished) {
        var reasons = new LinkedHashMap<String, Integer>();
        for (var key : REASONS) reasons.put(key, 0);
        if (review == null) review = IndustryReview.load("");
        int participated = 0;
        var hits = new ArrayList<Hit>();
        for (var entry : snapshot.directory()) {
            var series = snapshot.series().get(entry.instrumentId());
            if (series == null || series.points().isEmpty()) { reasons.merge("noData", 1, Integer::sum); continue; }
            var last = series.last();
            if (snapshot.tradeDate() == null || last.date() == null || !last.date().equals(snapshot.tradeDate())) {
                reasons.merge("staleDate", 1, Integer::sum); continue;
            }
            if (last.tradeStatus() != 1) { reasons.merge("suspended", 1, Integer::sum); continue; }
            if (!validLast(last)) { reasons.merge("invalid", 1, Integer::sum); continue; }
            participated++;
            review.accept(entry.instrumentId(), series.points());
            var matched = rules(series.points());
            if (!matched.isEmpty()) hits.add(new Hit(entry.instrumentId(), entry.name(), last.date(), matched, FeatureScore.score(series.points())));
        }
        int scanned = snapshot.directory().size();
        int missing = scanned - participated;
        IndustryReview.Report industry = null;
        try { industry = review.finish(); } catch (RuntimeException ignored) {}
        return new Status("DONE", scanned, missing, 0, List.copyOf(hits), finished, industry, snapshot.tradeDate(),
                participated, missing, Collections.unmodifiableMap(reasons), RULES, FeatureScore.spec(), industryConfigured);
    }

    private static Status empty(String state, String finished) {
        var reasons = new LinkedHashMap<String, Integer>();
        for (var key : REASONS) reasons.put(key, 0);
        return new Status(state, 0, 0, 0, List.of(), finished, null, null, 0, 0, reasons, RULES, FeatureScore.spec(), false);
    }

    private static boolean validLast(DailyPoint last) {
        try {
            var close = new BigDecimal(last.close());
            return close.signum() > 0 && last.open() != null && last.high() != null && last.low() != null;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private static BigDecimal number(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static boolean above(String a, String b) {
        var left = number(a);
        var right = number(b);
        return left != null && right != null && left.compareTo(right) > 0;
    }

    public static Set<String> rules(List<DailyPoint> bars) {
        var points = bars.stream().filter(p -> p != null && p.tradeStatus() == 1).toList();
        var out = new TreeSet<String>();
        int n = points.size();
        if (n == 0) return out;
        var last = points.get(n - 1);
        if (above(last.rsi14(), "50")) out.add("rsi");
        if (n >= 2) {
            var prev = points.get(n - 2);
            if (prev.ma5() != null && prev.ma20() != null && !above(prev.ma5(), prev.ma20()) && above(last.ma5(), last.ma20())) out.add("ma");
            if (prev.dif() != null && prev.dea() != null && !above(prev.dif(), prev.dea()) && above(last.dif(), last.dea())) out.add("macd");
        }
        if (n >= 6) {
            if (above(last.close(), points.get(n - 6).close())) out.add("rise");
            var volumes = new ArrayList<BigDecimal>();
            boolean valid = true;
            for (int i = n - 6; i < n - 1; i++) {
                var volume = number(points.get(i).volumeShares());
                if (volume == null || volume.signum() <= 0) { valid = false; break; }
                volumes.add(volume);
            }
            var lastVolume = number(last.volumeShares());
            if (valid && lastVolume != null && lastVolume.signum() > 0) {
                var sum = volumes.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
                if (lastVolume.multiply(BigDecimal.valueOf(5)).compareTo(sum.multiply(BigDecimal.valueOf(2))) >= 0) out.add("volume");
            }
        }
        if (n >= 21) {
            var lastClose = number(last.close());
            BigDecimal maxHigh = null;
            boolean valid = lastClose != null && lastClose.signum() > 0;
            for (int i = n - 21; i < n - 1 && valid; i++) {
                var high = number(points.get(i).high());
                if (high == null || high.signum() <= 0) { valid = false; break; }
                if (maxHigh == null || high.compareTo(maxHigh) > 0) maxHigh = high;
            }
            if (valid && maxHigh != null && lastClose.compareTo(maxHigh) > 0) out.add("high");
        }
        return out;
    }
}
