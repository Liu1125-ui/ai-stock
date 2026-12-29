package com.aistock.market.quotation;

import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯客观的涨幅动量评分与技术转弱/过热标记计算（仅使用已发布未复权 RAW 日线）。
 * 不读任何用户持仓或个人偏好，不代表上涨概率，也不构成投资建议。
 */
public final class MomentumSignals {
    public static final String VERSION = "momentum-signals-v1";
    public static final String BASIS_NOTE = "基于已发布未复权（RAW）历史日线计算 · 非实时，仅供辅助观察，不构成买卖建议";
    public static final String ST_NOTE = "按当前证券简称含 ST/*ST 过滤，非历史逐日 ST 状态";
    public static final BigDecimal DEFAULT_MIN_AMOUNT_5D_YUAN = new BigDecimal("50000000");

    public static final String TIER_STEADY = "STEADY";
    public static final String TIER_OVERHEATED = "OVERHEATED";
    public static final String TIER_NORMAL = "NORMAL";

    public record ScoreBreakdown(int trend, int shortMomentum, int position, int volumePrice) {}

    public record StockSignal(
            String instrumentId,
            String name,
            String board,
            boolean stCurrentName,
            String tradeDate,
            boolean participated,
            String excludeReason,
            String close,
            String ret1d,
            String ret5d,
            String ret10d,
            String ret20d,
            String ret60d,
            String avgAmount5Yuan,
            String volRatio5v20,
            String ma5,
            String ma10,
            String ma20,
            String ma60,
            String dif,
            String dea,
            String macd,
            String rsi14,
            String highClose20,
            String highClose60,
            String drawdown20Pct,
            String drawdown60Pct,
            boolean abnormalJump,
            String recentJumpDate,
            Integer momentumScore,
            ScoreBreakdown breakdown,
            String tier,
            List<String> positiveTags,
            List<String> riskTags,
            List<String> weakTags
    ) {}

    public record Report(
            String version,
            String basisNote,
            String stRuleNote,
            String tradeDate,
            String finishedAt,
            int scanned,
            int participated,
            int excluded,
            Map<String, Integer> excludeReasons,
            List<StockSignal> allByIdList,
            Map<String, StockSignal> byId
    ) {}

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal SEVEN = new BigDecimal("7");
    private static final BigDecimal FIFTEEN = new BigDecimal("15");
    private static final BigDecimal FIFTY = new BigDecimal("50");
    private static final BigDecimal SEVENTY = new BigDecimal("70");
    private static final BigDecimal SEVENTY_FIVE = new BigDecimal("75");
    private static final BigDecimal DRAWDOWN_WARN = new BigDecimal("10");
    private static final BigDecimal MAIN_JUMP_LIMIT = new BigDecimal("10.8");
    private static final BigDecimal GROWTH_JUMP_LIMIT = new BigDecimal("20.8");
    private static final BigDecimal VOL_LOW = new BigDecimal("0.8");
    private static final BigDecimal VOL_SWEET_LOW = new BigDecimal("1.1");
    private static final BigDecimal VOL_SWEET_HIGH = new BigDecimal("2.5");
    private static final BigDecimal VOL_SURGE = new BigDecimal("3.5");
    private static final BigDecimal ONE_POINT_ZERO_ONE_FIVE = new BigDecimal("1.015");

    private MomentumSignals() {}

    public static Report compute(MarketSnapshotService.Snapshot snapshot, String finishedAt) {
        var reasons = new LinkedHashMap<String, Integer>();
        for (String key : List.of("noData", "staleDate", "suspended", "insufficient", "invalid", "abnormalJump", "st")) {
            reasons.put(key, 0);
        }
        var byId = new LinkedHashMap<String, StockSignal>();
        int participated = 0;
        String tradeDate = snapshot.tradeDate();
        for (var entry : snapshot.directory()) {
            var series = snapshot.series().get(entry.instrumentId());
            StockSignal signal = evaluateOne(entry.instrumentId(), entry.name(), tradeDate,
                    series == null ? List.of() : series.points());
            byId.put(entry.instrumentId(), signal);
            if (signal.participated()) {
                participated++;
            } else if (signal.excludeReason() != null) {
                reasons.merge(signal.excludeReason(), 1, Integer::sum);
            }
            if (signal.participated() && signal.abnormalJump()) {
                reasons.merge("abnormalJump", 1, Integer::sum);
            }
            if (signal.participated() && signal.stCurrentName()) {
                reasons.merge("st", 1, Integer::sum);
            }
        }
        int scanned = snapshot.directory().size();
        int excluded = Math.max(0, scanned - participated);
        return new Report(
                VERSION,
                BASIS_NOTE,
                ST_NOTE,
                tradeDate,
                finishedAt,
                scanned,
                participated,
                excluded,
                Collections.unmodifiableMap(reasons),
                List.copyOf(byId.values()),
                Collections.unmodifiableMap(byId)
        );
    }

    /** 基于截止到指定交易日 index（含）的切片计算单股指标，供历史点时复盘回放，杜绝未来信息泄漏。 */
    public static StockSignal evaluateOne(String instrumentId, String name, String expectedDate, List<DailyPoint> rawPoints) {
        String board = MarketScreen.classifyBoard(instrumentId);
        boolean st = MarketScreen.isStName(name);
        if (rawPoints == null || rawPoints.isEmpty()) {
            return excluded(instrumentId, name, board, st, null, "noData");
        }
        var lastRaw = rawPoints.get(rawPoints.size() - 1);
        if (expectedDate == null || lastRaw.date() == null || !lastRaw.date().equals(expectedDate)) {
            return excluded(instrumentId, name, board, st, lastRaw.date(), "staleDate");
        }
        if (lastRaw.tradeStatus() != 1) {
            return excluded(instrumentId, name, board, st, lastRaw.date(), "suspended");
        }
        BigDecimal close = positive(lastRaw.close());
        BigDecimal open = positive(lastRaw.open());
        BigDecimal high = positive(lastRaw.high());
        BigDecimal low = positive(lastRaw.low());
        if (close == null || open == null || high == null || low == null) {
            return excluded(instrumentId, name, board, st, lastRaw.date(), "invalid");
        }

        var normal = new ArrayList<DailyPoint>(rawPoints.size());
        for (DailyPoint p : rawPoints) {
            if (p != null && p.tradeStatus() == 1 && positive(p.close()) != null) {
                normal.add(p);
            }
        }
        int n = normal.size();
        var last = normal.get(n - 1);

        // 异常跳变（疑似除权除息/送转缺口）：仅在历史样本较充分时按板块常规涨跌幅上限检测。
        BigDecimal jumpLimit = ("CHINEXT".equals(board) || "STAR".equals(board)) ? GROWTH_JUMP_LIMIT : MAIN_JUMP_LIMIT;
        boolean abnormalJump = false;
        String recentJumpDate = null;
        if (n >= 20) {
            int checkFrom = Math.max(1, n - 60);
            for (int i = n - 1; i >= checkFrom; i--) {
                BigDecimal c = positive(normal.get(i).close());
                BigDecimal prevC = positive(normal.get(i - 1).close());
                if (c != null && prevC != null) {
                    BigDecimal pct = pctChange(c, prevC);
                    if (pct != null && pct.abs().compareTo(jumpLimit) > 0) {
                        abnormalJump = true;
                        recentJumpDate = normal.get(i).date();
                        break;
                    }
                }
            }
        }

        BigDecimal ret1 = retBack(normal, 1);
        BigDecimal ret5 = retBack(normal, 5);
        BigDecimal ret10 = retBack(normal, 10);
        BigDecimal ret20 = retBack(normal, 20);
        BigDecimal ret60 = retBack(normal, 60);
        BigDecimal avgAmt5 = avgAmount(normal, Math.max(0, n - 5), n);
        BigDecimal avgAmtPrev20 = n >= 25 ? avgAmount(normal, n - 25, n - 5) : null;
        BigDecimal volRatio5v20 = (avgAmt5 != null && avgAmtPrev20 != null && avgAmtPrev20.signum() > 0)
                ? avgAmt5.divide(avgAmtPrev20, 4, RoundingMode.HALF_UP) : null;

        BigDecimal highClose20 = maxClose(normal, Math.max(0, n - 20), n);
        BigDecimal highClose60 = maxClose(normal, Math.max(0, n - 60), n);
        BigDecimal dd20 = drawdownPct(close, highClose20);
        BigDecimal dd60 = drawdownPct(close, highClose60);

        BigDecimal ma5 = decimal(last.ma5());
        BigDecimal ma10 = decimal(last.ma10());
        BigDecimal ma20 = decimal(last.ma20());
        BigDecimal ma60 = decimal(last.ma60());
        BigDecimal dif = decimal(last.dif());
        BigDecimal dea = decimal(last.dea());
        BigDecimal macd = decimal(last.macd());
        BigDecimal rsi14 = decimal(last.rsi14());

        var weakTags = new ArrayList<String>();
        if (ma20 != null && close.compareTo(ma20) < 0) weakTags.add("BREAK_MA20");
        if (n >= 2) {
            var prev = normal.get(n - 2);
            BigDecimal prevMa5 = decimal(prev.ma5());
            BigDecimal prevMa20 = decimal(prev.ma20());
            BigDecimal prevDif = decimal(prev.dif());
            BigDecimal prevDea = decimal(prev.dea());
            BigDecimal prevMacd = decimal(prev.macd());
            if (prevMa5 != null && prevMa20 != null && ma5 != null && ma20 != null
                    && prevMa5.compareTo(prevMa20) >= 0 && ma5.compareTo(ma20) < 0) {
                weakTags.add("MA_DEAD_CROSS");
            }
            if (prevDif != null && prevDea != null && dif != null && dea != null
                    && prevDif.compareTo(prevDea) >= 0 && dif.compareTo(dea) < 0) {
                weakTags.add("MACD_DEAD_CROSS");
            }
            if (prevMacd != null && macd != null && prevMacd.signum() >= 0 && macd.signum() < 0) {
                weakTags.add("MACD_HIST_NEG");
            }
        }
        if (rsi14 != null && rsi14.compareTo(SEVENTY_FIVE) >= 0) weakTags.add("RSI_OVERBOUGHT");
        if (dd20 != null && dd20.compareTo(DRAWDOWN_WARN) >= 0) weakTags.add("DRAWDOWN_HIGH_20");
        if (close.compareTo(open) < 0 && ret20 != null && ret20.compareTo(FIFTEEN) >= 0) weakTags.add("STALL_HIGH");

        if (n < 60) {
            return new StockSignal(
                    instrumentId, name, board, st, last.date(), false, "insufficient",
                    fmtPrice(close), fmtPct(ret1), fmtPct(ret5), fmtPct(ret10), fmtPct(ret20), fmtPct(ret60),
                    fmtAmount(avgAmt5), fmtRatio(volRatio5v20),
                    fmtPrice(ma5), fmtPrice(ma10), fmtPrice(ma20), fmtPrice(ma60),
                    fmtInd(dif), fmtInd(dea), fmtInd(macd), fmtPct(rsi14),
                    fmtPrice(highClose20), fmtPrice(highClose60), fmtPct(dd20), fmtPct(dd60),
                    abnormalJump, recentJumpDate, null, null, TIER_NORMAL,
                    List.of(), List.of(), List.copyOf(weakTags)
            );
        }

        var positiveTags = new ArrayList<String>();
        var riskTags = new ArrayList<String>();

        // 中期趋势（30 分）
        int trend = 0;
        if (ret20 != null && ret20.signum() > 0) { trend += 15; positiveTags.add("近20日上涨"); }
        if (ret60 != null && ret60.signum() > 0) { trend += 10; positiveTags.add("近60日上涨"); }
        if (ma5 != null && ma10 != null && ma20 != null && ma60 != null
                && ma5.compareTo(ma10) > 0 && ma10.compareTo(ma20) > 0 && ma20.compareTo(ma60) > 0) {
            trend += 5;
            positiveTags.add("均线多头排列");
        }

        // 短期动量（25 分）
        int shortMom = 0;
        boolean overheated = false;
        if (ret5 != null && ret5.signum() > 0) {
            if (ret5.compareTo(FIFTEEN) <= 0) {
                shortMom += 15;
                positiveTags.add("近5日温和走强");
            } else {
                shortMom += 8;
                overheated = true;
                riskTags.add("短线偏热");
            }
        }
        if (ret1 != null && ret1.signum() > 0) {
            if (ret1.compareTo(SEVEN) < 0) {
                shortMom += 10;
            } else {
                shortMom += 4;
                overheated = true;
                riskTags.add("涨幅较高·谨慎追高");
            }
        }

        // 位置与动能（25 分）
        int position = 0;
        if (ma20 != null && close.compareTo(ma20) > 0) { position += 10; positiveTags.add("站稳MA20"); }
        if (dif != null && dea != null && macd != null && dif.compareTo(dea) > 0 && macd.signum() > 0) {
            position += 10;
            positiveTags.add("MACD红柱多头");
        }
        if (rsi14 != null) {
            if (rsi14.compareTo(FIFTY) >= 0 && rsi14.compareTo(SEVENTY) < 0) {
                position += 5;
            } else if (rsi14.compareTo(SEVENTY) >= 0) {
                overheated = true;
                riskTags.add("RSI偏高");
            }
        }

        // 量价配合（20 分）
        int volPrice = 0;
        if (volRatio5v20 != null) {
            if (volRatio5v20.compareTo(VOL_SWEET_LOW) >= 0 && volRatio5v20.compareTo(VOL_SWEET_HIGH) <= 0) {
                volPrice += 12;
                positiveTags.add("量能温和放大");
            } else if (volRatio5v20.compareTo(VOL_SURGE) > 0) {
                volPrice += 4;
                riskTags.add("放量异常");
            } else if (volRatio5v20.compareTo(VOL_LOW) >= 0) {
                volPrice += 6;
            }
        }
        boolean pullbackOk = ma20 != null && low.compareTo(ma20.multiply(ONE_POINT_ZERO_ONE_FIVE)) <= 0 && close.compareTo(ma20) >= 0;
        if (close.compareTo(open) >= 0 || pullbackOk) {
            volPrice += 8;
            if (pullbackOk) positiveTags.add("回踩MA20企稳");
        }

        if (abnormalJump) riskTags.add("疑似除权除息/异常跳变");
        if (st) riskTags.add("ST/*ST");

        int total = trend + shortMom + position + volPrice;
        String tier;
        if (abnormalJump || total < 50) {
            tier = TIER_NORMAL;
        } else if (overheated) {
            tier = TIER_OVERHEATED;
        } else if (total >= 70) {
            tier = TIER_STEADY;
        } else {
            tier = TIER_NORMAL;
        }

        return new StockSignal(
                instrumentId, name, board, st, last.date(), true, null,
                fmtPrice(close), fmtPct(ret1), fmtPct(ret5), fmtPct(ret10), fmtPct(ret20), fmtPct(ret60),
                fmtAmount(avgAmt5), fmtRatio(volRatio5v20),
                fmtPrice(ma5), fmtPrice(ma10), fmtPrice(ma20), fmtPrice(ma60),
                fmtInd(dif), fmtInd(dea), fmtInd(macd), fmtPct(rsi14),
                fmtPrice(highClose20), fmtPrice(highClose60), fmtPct(dd20), fmtPct(dd60),
                abnormalJump, recentJumpDate, total, new ScoreBreakdown(trend, shortMom, position, volPrice), tier,
                List.copyOf(positiveTags), List.copyOf(riskTags), List.copyOf(weakTags)
        );
    }

    public static List<StockSignal> filterAndSort(
            Report report, String tier, String board, boolean excludeSt, BigDecimal minAmountYuan, String sortBy, int limit) {
        String wantedBoard = board == null ? "" : board.strip().toUpperCase(Locale.ROOT);
        Set<String> allowedBoards = wantedBoard.isEmpty()
                ? Set.of()
                : Set.of(wantedBoard.split(","));
        BigDecimal minAmt = minAmountYuan == null ? DEFAULT_MIN_AMOUNT_5D_YUAN : minAmountYuan;
        var filtered = new ArrayList<StockSignal>();
        for (StockSignal s : report.allByIdList()) {
            if (!s.participated() || s.abnormalJump()) continue;
            if (tier != null && !tier.isBlank() && !tier.equals(s.tier())) continue;
            if (excludeSt && s.stCurrentName()) continue;
            if (!allowedBoards.isEmpty() && !allowedBoards.contains(s.board())) continue;
            if (minAmt.signum() > 0) {
                BigDecimal amt = decimal(s.avgAmount5Yuan());
                if (amt == null || amt.compareTo(minAmt) < 0) continue;
            }
            filtered.add(s);
        }
        Comparator<StockSignal> comparator = switch (sortBy == null ? "score" : sortBy.strip().toLowerCase(Locale.ROOT)) {
            case "ret1d" -> comparingDecimalDesc(StockSignal::ret1d).thenComparing(comparingScoreDesc());
            case "ret5d" -> comparingDecimalDesc(StockSignal::ret5d).thenComparing(comparingScoreDesc());
            case "ret20d" -> comparingDecimalDesc(StockSignal::ret20d).thenComparing(comparingScoreDesc());
            case "amount" -> comparingDecimalDesc(StockSignal::avgAmount5Yuan).thenComparing(comparingScoreDesc());
            default -> comparingScoreDesc().thenComparing(comparingDecimalDesc(StockSignal::ret20d));
        };
        filtered.sort(comparator.thenComparing(StockSignal::instrumentId));
        int cap = Math.max(1, Math.min(limit, 100));
        return filtered.size() > cap ? List.copyOf(filtered.subList(0, cap)) : List.copyOf(filtered);
    }

    private static Comparator<StockSignal> comparingScoreDesc() {
        return Comparator.comparingInt((StockSignal s) -> s.momentumScore() == null ? -1 : s.momentumScore()).reversed();
    }

    private static Comparator<StockSignal> comparingDecimalDesc(java.util.function.Function<StockSignal, String> getter) {
        return (a, b) -> {
            BigDecimal da = decimal(getter.apply(a));
            BigDecimal db = decimal(getter.apply(b));
            if (da == null && db == null) return 0;
            if (da == null) return 1;
            if (db == null) return -1;
            return db.compareTo(da);
        };
    }

    private static StockSignal excluded(String id, String name, String board, boolean st, String date, String reason) {
        return new StockSignal(id, name, board, st, date, false, reason,
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null,
                null, null, null, null, false, null, null, null, TIER_NORMAL,
                List.of(), List.of(), List.of());
    }

    static BigDecimal retBack(List<DailyPoint> normal, int days) {
        int n = normal.size();
        if (n <= days) return null;
        BigDecimal last = positive(normal.get(n - 1).close());
        BigDecimal prev = positive(normal.get(n - 1 - days).close());
        return pctChange(last, prev);
    }

    public static BigDecimal pctChange(BigDecimal current, BigDecimal base) {
        if (current == null || base == null || base.signum() <= 0) return null;
        return current.subtract(base).multiply(HUNDRED).divide(base, 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal drawdownPct(BigDecimal current, BigDecimal peak) {
        if (current == null || peak == null || peak.signum() <= 0) return null;
        BigDecimal dd = peak.subtract(current).multiply(HUNDRED).divide(peak, 4, RoundingMode.HALF_UP);
        return dd.signum() < 0 ? ZERO : dd;
    }

    private static BigDecimal maxClose(List<DailyPoint> normal, int from, int to) {
        BigDecimal max = null;
        for (int i = from; i < to; i++) {
            BigDecimal c = positive(normal.get(i).close());
            if (c != null && (max == null || c.compareTo(max) > 0)) max = c;
        }
        return max;
    }

    private static BigDecimal avgAmount(List<DailyPoint> normal, int from, int to) {
        if (to <= from) return null;
        BigDecimal sum = ZERO;
        int count = 0;
        for (int i = from; i < to; i++) {
            BigDecimal amt = positive(normal.get(i).amountYuan());
            if (amt != null) { sum = sum.add(amt); count++; }
        }
        return count == 0 ? null : sum.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) return null;
        try { return new BigDecimal(value.trim()); } catch (NumberFormatException ignored) { return null; }
    }

    public static BigDecimal positive(String value) {
        BigDecimal d = decimal(value);
        return d == null || d.signum() <= 0 ? null : d;
    }

    private static String fmtPrice(BigDecimal v) { return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }
    private static String fmtPct(BigDecimal v) { return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).toPlainString(); }
    private static String fmtInd(BigDecimal v) { return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).toPlainString(); }
    private static String fmtRatio(BigDecimal v) { return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).toPlainString(); }
    private static String fmtAmount(BigDecimal v) { return v == null ? null : v.setScale(2, RoundingMode.HALF_UP).toPlainString(); }
}
