package com.aistock.market.quotation;

import com.aistock.market.indicator.ExtendedIndicators;
import com.aistock.market.indicator.TechnicalIndicators;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 面向策略引擎的内部只读历史指标快照服务（仅读取已发布 RAW 日线，不接触用户隐私）。
 * 与 MomentumSnapshotService 全市场扫描不同，本服务按请求标的精准读取（最多 100 只），
 * 补齐前一日技术指标、不含当日的 20 日高低收盘价、连跌天数以及供自定义回测使用的完整带成交量日线。
 */
@Service
public class StrategySnapshotService {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAIN_JUMP_LIMIT = new BigDecimal("10.8");
    private static final BigDecimal GROWTH_JUMP_LIMIT = new BigDecimal("20.8");

    public record Snapshot(
            String instrumentId,
            String tradeDate,
            String dataVersionId,
            boolean suspended,
            boolean staleDate,
            boolean abnormalJump,
            String close,
            String prevClose,
            String ma5,
            String prevMa5,
            String ma20,
            String prevMa20,
            String ma60,
            String dif,
            String prevDif,
            String dea,
            String prevDea,
            String macd,
            String rsi14,
            String prevRsi14,
            String volRatio5v20,
            String ret1dPct,
            String drawdown20Pct,
            String highClose20ExclToday,
            String lowClose20ExclToday,
            Integer consecutiveDownDays
    ) {}

    public record SeriesBar(
            String date,
            String open,
            String high,
            String low,
            String close,
            String volumeShares,
            String amountYuan,
            int tradeStatus
    ) {}

    public record SeriesResult(
            String instrumentId,
            String state,
            String versionId,
            List<SeriesBar> bars
    ) {}

    public record EffectiveQuote(
            String instrumentId,
            String state, // AVAILABLE | SUSPENDED | NO_DATA
            String tradeDate,
            String close,
            String open,
            String high,
            String low,
            String prevClose,
            String provider,
            String versionId,
            boolean suspended,
            boolean staleDate,
            String lastTradableDate,
            String lastTradableClose
    ) {}

    private final JdbcTemplate jdbc;
    private final TechnicalIndicators indicators;
    private final ExtendedIndicators extended = new ExtendedIndicators();
    private final Clock clock;

    public StrategySnapshotService(JdbcTemplate jdbc, TechnicalIndicators indicators, Clock clock) {
        this.jdbc = jdbc;
        this.indicators = indicators;
        this.clock = clock;
    }

    public Map<String, Snapshot> batchSnapshots(List<String> ids, LocalDate asOfDate) {
        if (ids == null || ids.isEmpty()) return Map.of();
        LocalDate cutoff = asOfDate == null ? LocalDate.now(clock.withZone(SHANGHAI)) : asOfDate;
        LocalDate from = cutoff.minusDays(420);
        var out = new LinkedHashMap<String, Snapshot>();
        for (String id : ids) {
            out.put(id, computeOne(id, cutoff, from, asOfDate != null));
        }
        return out;
    }

    public EffectiveQuote effectiveQuote(String instrumentId, LocalDate asOfDate) {
        LocalDate cutoff = asOfDate == null ? LocalDate.now(clock.withZone(SHANGHAI)) : asOfDate;
        var heads = jdbc.query("""
                SELECT h.version_id, h.provider, v.price_basis, v.status, v.published_at
                FROM instrument_data_head h
                JOIN market_data_version v ON v.version_id = h.version_id
                  AND v.instrument_id = h.instrument_id AND v.provider = h.provider
                  AND v.price_basis = h.price_basis
                JOIN instrument i ON i.instrument_id = h.instrument_id
                WHERE h.instrument_id = ? AND i.demo_only = FALSE
                  AND h.provider IN ('baostock','tushare') AND h.price_basis = 'RAW'
                  AND v.status = 'AVAILABLE'
                """, (rs, n) -> new Object[]{
                rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant()
        }, instrumentId);
        if (heads.isEmpty()) {
            return new EffectiveQuote(instrumentId, "NO_DATA", null, null, null, null, null, null,
                    null, null, false, false, null, null);
        }
        var candidates = new ArrayList<EffectiveRawQuoteSelector.Candidate>();
        var tradableByVersion = new LinkedHashMap<String, List<RawBar>>();
        for (Object[] h : heads) {
            String ver = (String) h[0];
            String provider = (String) h[1];
            String basis = (String) h[2];
            String status = (String) h[3];
            java.time.Instant pub = (java.time.Instant) h[4];
            var bars = jdbc.query("""
                    SELECT trade_date, open_price, high_price, low_price, close_price, trade_status
                    FROM market_daily_bar
                    WHERE version_id = ? AND trade_date <= ?
                    ORDER BY trade_date DESC
                    LIMIT 5
                    """, (rs, n) -> new RawBar(
                    rs.getObject(1, LocalDate.class), rs.getBigDecimal(2), rs.getBigDecimal(3),
                    rs.getBigDecimal(4), rs.getBigDecimal(5), null, null, rs.getInt(6), null
            ), ver, Date.valueOf(cutoff));
            tradableByVersion.put(ver, bars);
            for (RawBar b : bars) {
                candidates.add(new EffectiveRawQuoteSelector.Candidate(
                        instrumentId, ver, provider, basis, status,
                        b.date(), b.open(), b.high(), b.low(), b.close(), b.tradeStatus(), pub));
            }
        }
        var chosenOpt = EffectiveRawQuoteSelector.select(candidates, instrumentId, cutoff, "RAW");
        if (chosenOpt.isEmpty()) {
            return new EffectiveQuote(instrumentId, "NO_DATA", null, null, null, null, null, null,
                    null, null, false, false, null, null);
        }
        var chosen = chosenOpt.get();
        var tradableOpt = EffectiveRawQuoteSelector.selectLatestTradable(candidates, instrumentId, cutoff, "RAW");
        String prevClose = null;
        var verBars = tradableByVersion.getOrDefault(chosen.versionId(), List.of());
        for (RawBar b : verBars) {
            if (b.date() != null && b.date().isBefore(chosen.tradeDate())
                    && b.tradeStatus() == 1 && b.close() != null && b.close().signum() > 0) {
                prevClose = fmtPrice(b.close());
                break;
            }
        }
        boolean suspended = chosen.tradeStatus() != 1;
        boolean stale = asOfDate != null && chosen.tradeDate().isBefore(cutoff);
        return new EffectiveQuote(
                instrumentId,
                suspended ? "SUSPENDED" : "AVAILABLE",
                chosen.tradeDate().toString(),
                suspended ? null : fmtPrice(chosen.close()),
                suspended ? null : fmtPrice(chosen.open()),
                suspended ? null : fmtPrice(chosen.high()),
                suspended ? null : fmtPrice(chosen.low()),
                prevClose,
                chosen.provider(),
                chosen.versionId(),
                suspended,
                stale,
                tradableOpt.map(c -> c.tradeDate().toString()).orElse(null),
                tradableOpt.map(c -> fmtPrice(c.close())).orElse(null)
        );
    }

    public SeriesResult loadSeries(String instrumentId, LocalDate from, LocalDate to) {
        String versionId = pickHead(instrumentId);
        if (versionId == null) return new SeriesResult(instrumentId, "NO_DATA", null, List.of());
        var bars = jdbc.query("""
                SELECT trade_date, open_price, high_price, low_price, close_price,
                       volume_shares, amount_yuan, trade_status
                FROM market_daily_bar
                WHERE version_id = ? AND trade_date BETWEEN ? AND ?
                ORDER BY trade_date
                """, (rs, n) -> new SeriesBar(
                rs.getDate(1).toLocalDate().toString(),
                fmtNum(rs.getBigDecimal(2)),
                fmtNum(rs.getBigDecimal(3)),
                fmtNum(rs.getBigDecimal(4)),
                fmtNum(rs.getBigDecimal(5)),
                fmtNum(rs.getBigDecimal(6)),
                fmtNum(rs.getBigDecimal(7)),
                rs.getInt(8)
        ), versionId, Date.valueOf(from), Date.valueOf(to));
        return new SeriesResult(instrumentId, bars.isEmpty() ? "EMPTY" : "AVAILABLE", versionId, List.copyOf(bars));
    }

    private Snapshot computeOne(String id, LocalDate cutoff, LocalDate from, boolean strictDate) {
        String versionId = pickHead(id);
        if (versionId == null) {
            return emptySnapshot(id, null, null, false, true);
        }
        var rows = jdbc.query("""
                SELECT trade_date, open_price, high_price, low_price, close_price,
                       volume_shares, amount_yuan, trade_status
                FROM market_daily_bar
                WHERE version_id = ? AND trade_date BETWEEN ? AND ?
                ORDER BY trade_date
                """, (rs, n) -> new RawBar(
                rs.getObject(1, LocalDate.class), rs.getBigDecimal(2), rs.getBigDecimal(3),
                rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7),
                rs.getInt(8), null
        ), versionId, Date.valueOf(from), Date.valueOf(cutoff));
        if (rows.isEmpty()) {
            return emptySnapshot(id, null, versionId, false, true);
        }
        var lastRaw = rows.get(rows.size() - 1);
        boolean stale = strictDate && lastRaw.date() != null && lastRaw.date().isBefore(cutoff);
        boolean suspended = lastRaw.tradeStatus() != 1;
        if (lastRaw.close() == null || lastRaw.close().signum() <= 0) {
            return emptySnapshot(id, lastRaw.date().toString(), versionId, suspended, stale);
        }
        var normalRows = new ArrayList<RawBar>(rows.size());
        for (RawBar b : rows) {
            if (b.tradeStatus() == 1 && b.close() != null && b.close().signum() > 0) {
                normalRows.add(b);
            }
        }
        if (normalRows.isEmpty()) {
            return emptySnapshot(id, lastRaw.date().toString(), versionId, true, stale);
        }
        var tech = indicators.calculate(normalRows);
        var ext = extended.calculate(normalRows);
        int n = normalRows.size();
        var lastBar = normalRows.get(n - 1);
        var lastTech = tech.get(n - 1);
        var lastExt = ext.get(n - 1);
        var prevBar = n >= 2 ? normalRows.get(n - 2) : null;
        var prevTech = n >= 2 ? tech.get(n - 2) : null;

        // Strictly excluding today (index n-1): require 20 prior normal trading days for 20-day range.
        BigDecimal highExcl = null;
        BigDecimal lowExcl = null;
        if (n >= 21) {
            int start = n - 21;
            for (int i = start; i < n - 1; i++) {
                BigDecimal c = normalRows.get(i).close();
                if (highExcl == null || c.compareTo(highExcl) > 0) highExcl = c;
                if (lowExcl == null || c.compareTo(lowExcl) < 0) lowExcl = c;
            }
        }
        BigDecimal highIncl20 = null;
        if (n >= 20) {
            for (int i = n - 20; i < n; i++) {
                BigDecimal c = normalRows.get(i).close();
                if (highIncl20 == null || c.compareTo(highIncl20) > 0) highIncl20 = c;
            }
        }
        BigDecimal dd20 = null;
        if (highIncl20 != null && highIncl20.signum() > 0) {
            dd20 = highIncl20.subtract(lastBar.close()).multiply(HUNDRED)
                    .divide(highIncl20, 4, RoundingMode.HALF_UP);
            if (dd20.signum() < 0) dd20 = BigDecimal.ZERO;
        }

        Integer downDays = null;
        if (n >= 2) {
            int streak = 0;
            for (int i = n - 1; i >= 1; i--) {
                if (normalRows.get(i).close().compareTo(normalRows.get(i - 1).close()) < 0) {
                    streak++;
                } else {
                    break;
                }
            }
            downDays = streak;
        }

        BigDecimal ret1d = (prevBar != null && prevBar.close().signum() > 0)
                ? lastBar.close().subtract(prevBar.close()).multiply(HUNDRED)
                        .divide(prevBar.close(), 4, RoundingMode.HALF_UP)
                : null;
        BigDecimal avgAmt5 = n >= 5 ? avgAmount(normalRows, n - 5, n) : null;
        BigDecimal avgAmtPrev20 = n >= 25 ? avgAmount(normalRows, n - 25, n - 5) : null;
        BigDecimal volRatio = (avgAmt5 != null && avgAmtPrev20 != null && avgAmtPrev20.signum() > 0)
                ? avgAmt5.divide(avgAmtPrev20, 4, RoundingMode.HALF_UP) : null;

        String board = MarketScreen.classifyBoard(id);
        BigDecimal jumpLimit = ("CHINEXT".equals(board) || "STAR".equals(board)) ? GROWTH_JUMP_LIMIT : MAIN_JUMP_LIMIT;
        boolean abnormalJump = false;
        if (n >= 2) {
            // Check recent 5 normal sessions so an isolated old ex-dividend jump does not freeze trailing stops for months.
            for (int i = n - 1; i >= Math.max(1, n - 5); i--) {
                BigDecimal c = normalRows.get(i).close();
                BigDecimal pc = normalRows.get(i - 1).close();
                if (pc.signum() > 0) {
                    BigDecimal pct = c.subtract(pc).multiply(HUNDRED).divide(pc, 4, RoundingMode.HALF_UP).abs();
                    if (pct.compareTo(jumpLimit) > 0) {
                        abnormalJump = true;
                        break;
                    }
                }
            }
        }

        return new Snapshot(
                id,
                lastRaw.date().toString(),
                versionId,
                suspended,
                stale,
                abnormalJump,
                fmtPrice(lastBar.close()),
                prevBar == null ? null : fmtPrice(prevBar.close()),
                fmtPrice(lastTech.ma5()),
                prevTech == null ? null : fmtPrice(prevTech.ma5()),
                fmtPrice(lastTech.ma20()),
                prevTech == null ? null : fmtPrice(prevTech.ma20()),
                fmtPrice(lastExt.ma60()),
                fmtInd(lastTech.dif()),
                prevTech == null ? null : fmtInd(prevTech.dif()),
                fmtInd(lastTech.dea()),
                prevTech == null ? null : fmtInd(prevTech.dea()),
                fmtInd(lastTech.macd()),
                fmtInd(lastTech.rsi14()),
                prevTech == null ? null : fmtInd(prevTech.rsi14()),
                fmtInd(volRatio),
                fmtInd(ret1d),
                fmtInd(dd20),
                fmtPrice(highExcl),
                fmtPrice(lowExcl),
                downDays
        );
    }

    private String pickHead(String instrumentId) {
        var rows = jdbc.query("""
                SELECT h.version_id
                FROM instrument_data_head h
                JOIN market_data_version v ON v.version_id = h.version_id
                  AND v.instrument_id = h.instrument_id AND v.provider = h.provider
                  AND v.price_basis = h.price_basis AND v.status = 'AVAILABLE'
                JOIN instrument i ON i.instrument_id = h.instrument_id
                WHERE h.instrument_id = ? AND i.demo_only = FALSE
                  AND h.provider IN ('baostock','tushare') AND h.price_basis = 'RAW'
                ORDER BY v.coverage_end DESC,
                  CASE WHEN h.provider = 'tushare' THEN 0 ELSE 1 END,
                  v.published_at DESC, h.version_id DESC
                LIMIT 1
                """, (rs, n) -> rs.getString(1), instrumentId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static BigDecimal avgAmount(List<RawBar> bars, int from, int to) {
        if (to <= from) return null;
        BigDecimal sum = BigDecimal.ZERO;
        int window = to - from;
        for (int i = from; i < to; i++) {
            BigDecimal amt = bars.get(i).amountYuan();
            if (amt == null || amt.signum() <= 0) return null;
            sum = sum.add(amt);
        }
        return sum.divide(BigDecimal.valueOf(window), 4, RoundingMode.HALF_UP);
    }

    private static Snapshot emptySnapshot(String id, String date, String versionId, boolean suspended, boolean stale) {
        return new Snapshot(id, date, versionId, suspended, stale, false,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    private static String fmtPrice(BigDecimal v) {
        return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String fmtInd(BigDecimal v) {
        return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String fmtNum(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }
}
