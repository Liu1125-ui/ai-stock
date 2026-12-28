package com.aistock.market.quotation;
import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import jakarta.annotation.PreDestroy;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
public class MarketScreen {
    public record RuleSpec(String key, String label, int window, String rule, boolean excludesToday) {}
    public record Hit(String instrumentId, String name, String date, Set<String> rules,
                      Map<String, Map<String, String>> facts, FeatureScore.Result score,
                      String board, boolean stCurrentName, String avgAmount5Yuan, String changePercent,
                      Set<String> extRules) {
        public Hit(String instrumentId, String name, String date, Set<String> rules,
                   Map<String, Map<String, String>> facts, FeatureScore.Result score) {
            this(instrumentId, name, date, rules, facts, score, classifyBoard(instrumentId), isStName(name), null, null, Set.of());
        }
    }
    public record Status(String state, int scanned, int skipped, int failed, List<Hit> items, String finished,
                         IndustryReview.Report industry, String tradeDate, int participated, int missing,
                         Map<String, Integer> missingReasons, List<RuleSpec> rulesSpec, FeatureScore.Spec scoreSpec,
                         boolean industryConfigured, List<RuleSpec> extendedRulesSpec, String stRuleNote) {
        public Status(String state, int scanned, int skipped, int failed, List<Hit> items, String finished,
                      IndustryReview.Report industry, String tradeDate, int participated, int missing,
                      Map<String, Integer> missingReasons, List<RuleSpec> rulesSpec, FeatureScore.Spec scoreSpec,
                      boolean industryConfigured) {
            this(state, scanned, skipped, failed, items, finished, industry, tradeDate, participated, missing,
                    missingReasons, rulesSpec, scoreSpec, industryConfigured, EXTENDED_RULES, ST_RULE_NOTE);
        }
    }
    public static final String ST_RULE_NOTE = "按当前证券简称含 ST/*ST 过滤，非历史逐日 ST 状态";
    public static final List<RuleSpec> RULES = List.of(
            new RuleSpec("ma", "MA5 上穿 MA20", 2, "前一日 MA5 <= MA20 且当日 MA5 > MA20", false),
            new RuleSpec("macd", "DIF 上穿 DEA", 2, "前一日 DIF <= DEA 且当日 DIF > DEA", false),
            new RuleSpec("high", "收盘突破前 20 日最高价", 20, "收盘价 > 前 20 个交易日最高价（不含当日）", true),
            new RuleSpec("volume", "成交量达到前 5 日均量的 2 倍", 5, "当日成交量 >= 前 5 个交易日平均成交量 × 2（不含当日）", true),
            new RuleSpec("rise", "近 5 日收盘涨幅为正", 5, "收盘价 > 5 个交易日前收盘价", false),
            new RuleSpec("rsi", "RSI14 大于 50", 14, "RSI14 > 50", false));
    public static final List<RuleSpec> EXTENDED_RULES = List.of(
            new RuleSpec("ma_bull", "均线多头排列", 60, "MA5 > MA10 > MA20 > MA60", false),
            new RuleSpec("pullback_ma20", "缩量回踩 MA20", 6, "前 5 日收盘均高于 MA20、当日最低触及 MA20×1.015 且收盘站稳 MA20、缩量", true),
            new RuleSpec("macd_zero_cross", "MACD 零轴上方金叉", 2, "DIF > 0 且前一日 DIF <= DEA、当日 DIF > DEA", false),
            new RuleSpec("macd_hist_turn", "MACD 柱走强", 2, "绿柱缩短或翻红（当日 MACD 柱 > 前一日且前一日 < 0）", false),
            new RuleSpec("not_chase", "涨幅小于 7%（防追高）", 2, "当日收盘涨跌幅 < 7%", false),
            new RuleSpec("min_amount_100m", "近 5 日均额 ≥ 1 亿", 5, "近 5 个正常交易日平均成交额 >= 1 亿元", false),
            new RuleSpec("min_amount_50m", "近 5 日均额 ≥ 5000 万", 5, "近 5 个正常交易日平均成交额 >= 5000 万元", false));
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
    public synchronized ApiResponse<?> read(
            @RequestParam(required = false) String boards,
            @RequestParam(required = false) Boolean excludeSt,
            @RequestParam(required = false) String matchMode,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        var current = status;
        if (current.state().equals("IDLE") || current.finished() != null &&
                Instant.parse(current.finished()).plusSeconds(current.state().equals("FAILED") ? 30 : 600).isBefore(Instant.now())) {
            status = empty("RUNNING", null);
            worker.submit(this::scan);
        }
        return ApiResponse.success(filterStatus(status, boards, excludeSt), TraceIds.normalize(trace));
    }

    private static Status filterStatus(Status current, String boardsParam, Boolean excludeSt) {
        if (!"DONE".equals(current.state())) return current;
        boolean hasBoard = boardsParam != null && !boardsParam.isBlank();
        boolean dropSt = Boolean.TRUE.equals(excludeSt);
        if (!hasBoard && !dropSt) return current;
        var allowed = new HashSet<String>();
        if (hasBoard) {
            for (String token : boardsParam.split(",")) {
                String clean = token.strip().toUpperCase(Locale.ROOT);
                if (!clean.isEmpty()) allowed.add(clean);
            }
        }
        var filtered = current.items().stream().filter(hit -> {
            if (dropSt && hit.stCurrentName()) return false;
            if (!allowed.isEmpty() && !allowed.contains(hit.board())) return false;
            return true;
        }).toList();
        return new Status(current.state(), current.scanned(), current.skipped(), current.failed(), filtered,
                current.finished(), current.industry(), current.tradeDate(), current.participated(), current.missing(),
                current.missingReasons(), current.rulesSpec(), current.scoreSpec(), current.industryConfigured(),
                current.extendedRulesSpec(), current.stRuleNote());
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
            var extMatched = extendedRules(series.points());
            if (!matched.isEmpty() || !extMatched.isEmpty()) {
                var mergedFacts = new LinkedHashMap<>(facts(series.points()));
                mergedFacts.putAll(extendedFacts(series.points(), extMatched));
                var avgAmt = avgAmount5(series.points());
                var chgPct = dailyChangePercent(series.points());
                hits.add(new Hit(entry.instrumentId(), entry.name(), last.date(), matched, mergedFacts,
                        FeatureScore.score(series.points()), classifyBoard(entry.instrumentId()),
                        isStName(entry.name()), avgAmt == null ? null : avgAmt.toPlainString(),
                        chgPct == null ? null : chgPct.toPlainString(), extMatched));
            }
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

    /** 09 选股解释：只对命中的条件返回实际值（阈值见 RULES），供前端逐条列出条件、阈值与实际值。 */
    public static Map<String, Map<String, String>> facts(List<DailyPoint> bars) {
        var points = bars.stream().filter(p -> p != null && p.tradeStatus() == 1).toList();
        int n = points.size();
        var out = new LinkedHashMap<String, Map<String, String>>();
        if (n == 0) return out;
        var matched = rules(bars);
        var last = points.get(n - 1);
        if (matched.contains("rsi")) out.put("rsi", linked("rsi14", last.rsi14()));
        if (n >= 2) {
            var prev = points.get(n - 2);
            if (matched.contains("ma")) out.put("ma", linked("prevMa5", prev.ma5(), "prevMa20", prev.ma20(),
                    "ma5", last.ma5(), "ma20", last.ma20()));
            if (matched.contains("macd")) out.put("macd", linked("prevDif", prev.dif(), "prevDea", prev.dea(),
                    "dif", last.dif(), "dea", last.dea()));
        }
        if (n >= 6) {
            if (matched.contains("rise")) out.put("rise", linked("close", last.close(), "close5Ago", points.get(n - 6).close()));
            if (matched.contains("volume")) {
                var sum = BigDecimal.ZERO;
                boolean valid = true;
                for (int i = n - 6; i < n - 1; i++) {
                    var volume = number(points.get(i).volumeShares());
                    if (volume == null || volume.signum() <= 0) { valid = false; break; }
                    sum = sum.add(volume);
                }
                if (valid) out.put("volume", linked("volume", last.volumeShares(),
                        "avgVolume5", sum.divide(BigDecimal.valueOf(5), 2, RoundingMode.HALF_UP).toPlainString()));
            }
        }
        if (n >= 21 && matched.contains("high")) {
            BigDecimal maxHigh = null;
            for (int i = n - 21; i < n - 1; i++) {
                var high = number(points.get(i).high());
                if (high != null && (maxHigh == null || high.compareTo(maxHigh) > 0)) maxHigh = high;
            }
            out.put("high", linked("close", last.close(), "priorHigh20", maxHigh == null ? null : maxHigh.toPlainString()));
        }
        return out;
    }

    public static String classifyBoard(String instrumentId) {
        if (instrumentId == null) return "OTHER";
        if (instrumentId.startsWith("SH688")) return "STAR";
        if (instrumentId.startsWith("SZ300") || instrumentId.startsWith("SZ301")) return "CHINEXT";
        if (instrumentId.startsWith("SH60") || instrumentId.startsWith("SZ00")) return "MAIN";
        return "OTHER";
    }

    public static boolean isStName(String name) {
        return name != null && name.toUpperCase(Locale.ROOT).contains("ST");
    }

    private static BigDecimal avgAmount5(List<DailyPoint> bars) {
        var points = bars.stream().filter(p -> p != null && p.tradeStatus() == 1).toList();
        int n = points.size();
        if (n < 5) return null;
        var sum = BigDecimal.ZERO;
        for (int i = n - 5; i < n; i++) {
            var amt = number(points.get(i).amountYuan());
            if (amt == null || amt.signum() < 0) return null;
            sum = sum.add(amt);
        }
        return sum.divide(BigDecimal.valueOf(5), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal dailyChangePercent(List<DailyPoint> bars) {
        var points = bars.stream().filter(p -> p != null && p.tradeStatus() == 1).toList();
        int n = points.size();
        if (n < 2) return null;
        var close = number(points.get(n - 1).close());
        var prev = number(points.get(n - 2).close());
        if (close == null || prev == null || prev.signum() <= 0) return null;
        return close.subtract(prev).movePointRight(2).divide(prev, 4, RoundingMode.HALF_UP);
    }

    public static Set<String> extendedRules(List<DailyPoint> bars) {
        var points = bars.stream().filter(p -> p != null && p.tradeStatus() == 1).toList();
        var out = new TreeSet<String>();
        int n = points.size();
        if (n == 0) return out;
        var last = points.get(n - 1);
        if (above(last.ma5(), last.ma10()) && above(last.ma10(), last.ma20()) && above(last.ma20(), last.ma60())) {
            out.add("ma_bull");
        }
        var chg = dailyChangePercent(points);
        if (chg != null && chg.compareTo(BigDecimal.valueOf(7)) < 0) out.add("not_chase");
        var avgAmt = avgAmount5(points);
        if (avgAmt != null) {
            if (avgAmt.compareTo(new BigDecimal("100000000")) >= 0) out.add("min_amount_100m");
            if (avgAmt.compareTo(new BigDecimal("50000000")) >= 0) out.add("min_amount_50m");
        }
        if (n >= 2) {
            var prev = points.get(n - 2);
            var dif = number(last.dif());
            var dea = number(last.dea());
            var prevDif = number(prev.dif());
            var prevDea = number(prev.dea());
            if (dif != null && dea != null && prevDif != null && prevDea != null
                    && dif.signum() > 0 && prevDif.compareTo(prevDea) <= 0 && dif.compareTo(dea) > 0) {
                out.add("macd_zero_cross");
            }
            var macd = number(last.macd());
            var prevMacd = number(prev.macd());
            if (macd != null && prevMacd != null && prevMacd.signum() < 0 && macd.compareTo(prevMacd) > 0) {
                out.add("macd_hist_turn");
            }
        }
        if (n >= 6) {
            var ma20 = number(last.ma20());
            var low = number(last.low());
            var close = number(last.close());
            var lastVol = number(last.volumeShares());
            if (ma20 != null && ma20.signum() > 0 && low != null && close != null && lastVol != null && lastVol.signum() > 0) {
                boolean abovePrior5 = true;
                var volSum = BigDecimal.ZERO;
                for (int i = n - 6; i < n - 1; i++) {
                    var p = points.get(i);
                    var pc = number(p.close());
                    var pma = number(p.ma20());
                    var pv = number(p.volumeShares());
                    if (pc == null || pma == null || pc.compareTo(pma) <= 0 || pv == null || pv.signum() <= 0) {
                        abovePrior5 = false;
                        break;
                    }
                    volSum = volSum.add(pv);
                }
                boolean touched = low.compareTo(ma20.multiply(new BigDecimal("1.015"))) <= 0 && close.compareTo(ma20) >= 0;
                boolean shrunk = lastVol.multiply(BigDecimal.valueOf(5)).compareTo(volSum) < 0;
                if (abovePrior5 && touched && shrunk) out.add("pullback_ma20");
            }
        }
        return out;
    }

    public static Map<String, Map<String, String>> extendedFacts(List<DailyPoint> bars, Set<String> matched) {
        var out = new LinkedHashMap<String, Map<String, String>>();
        var points = bars.stream().filter(p -> p != null && p.tradeStatus() == 1).toList();
        int n = points.size();
        if (n == 0 || matched.isEmpty()) return out;
        var last = points.get(n - 1);
        if (matched.contains("ma_bull")) {
            out.put("ma_bull", linked("ma5", last.ma5(), "ma10", last.ma10(), "ma20", last.ma20(), "ma60", last.ma60()));
        }
        if (matched.contains("pullback_ma20")) {
            var ma20 = number(last.ma20());
            var close = number(last.close());
            var dev = ma20 != null && ma20.signum() > 0 && close != null
                    ? close.subtract(ma20).movePointRight(2).divide(ma20, 2, RoundingMode.HALF_UP).toPlainString() : null;
            out.put("pullback_ma20", linked("low", last.low(), "close", last.close(), "ma20", last.ma20(), "ma20DeviationPct", dev));
        }
        if (matched.contains("macd_zero_cross") && n >= 2) {
            var prev = points.get(n - 2);
            out.put("macd_zero_cross", linked("dif", last.dif(), "dea", last.dea(), "prevDif", prev.dif(), "prevDea", prev.dea()));
        }
        if (matched.contains("macd_hist_turn") && n >= 2) {
            out.put("macd_hist_turn", linked("prevMacd", points.get(n - 2).macd(), "macd", last.macd()));
        }
        if (matched.contains("not_chase")) {
            var chg = dailyChangePercent(points);
            out.put("not_chase", linked("changePercent", chg == null ? null : chg.toPlainString()));
        }
        var avgAmt = avgAmount5(points);
        if (avgAmt != null) {
            if (matched.contains("min_amount_100m")) out.put("min_amount_100m", linked("avgAmount5Yuan", avgAmt.toPlainString()));
            if (matched.contains("min_amount_50m")) out.put("min_amount_50m", linked("avgAmount5Yuan", avgAmt.toPlainString()));
        }
        return out;
    }

    private static Map<String, String> linked(String... values) {
        var out = new LinkedHashMap<String, String>();
        for (int i = 0; i + 1 < values.length; i += 2) out.put(values[i], values[i + 1]);
        return out;
    }
}
