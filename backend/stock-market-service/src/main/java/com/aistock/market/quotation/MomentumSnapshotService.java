package com.aistock.market.quotation;

import com.aistock.market.quotation.MomentumSignals.Report;
import com.aistock.market.quotation.MomentumSignals.StockSignal;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 缓存全市场动量与转弱信号，并在每次完成扫描后幂等归档每日快照及回填 5/10 交易日复盘对照收益。
 * 若库内尚无历史快照，首次扫描时严格按点时日线切片（不含未来日期）回放最多 6 个历史观测日作为真实复盘样本。
 */
@Service
public class MomentumSnapshotService {
    private static final Logger log = LoggerFactory.getLogger(MomentumSnapshotService.class);
    private static final int STEADY_TOP_N = 20;
    private static final int OVERHEATED_TOP_N = 10;
    private static final int CACHE_TTL_SECONDS = 600;
    private static final int FAIL_RETRY_SECONDS = 30;
    private static final int BACKFILL_COUNT = 6;
    private static final int BACKFILL_STEP_DAYS = 10;

    public record SnapshotState(String state, Report report, String finishedAt) {}

    public record ReviewItem(
            String tier,
            int rankNo,
            String instrumentId,
            String displayName,
            String board,
            String baseClose,
            int momentumScore,
            String ret5d,
            String ret20d,
            String fwd5dReturn,
            String fwd5dStatus,
            String fwd10dReturn,
            String fwd10dStatus
    ) {}

    public record SnapshotReview(
            String tradeDate,
            String sourceKind,
            int scannedCount,
            int participatedCount,
            int excludedCount,
            int steadyCount,
            int overheatedCount,
            String eval5dDate,
            String eval5dMarketMedian,
            Integer eval5dMarketCount,
            String eval5dSteadyMean,
            String eval5dSteadyWinRate,
            Integer eval5dSteadyValid,
            String eval5dOverheatedMean,
            Integer eval5dOverheatedValid,
            String eval10dDate,
            String eval10dMarketMedian,
            Integer eval10dMarketCount,
            String eval10dSteadyMean,
            String eval10dSteadyWinRate,
            Integer eval10dSteadyValid,
            String eval10dOverheatedMean,
            Integer eval10dOverheatedValid,
            List<ReviewItem> steadyItems,
            List<ReviewItem> overheatedItems
    ) {}

    private final MarketSnapshotService snapshots;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile SnapshotState state = new SnapshotState("IDLE", null, null);

    @Autowired
    public MomentumSnapshotService(MarketSnapshotService snapshots, JdbcTemplate jdbc, Clock clock) {
        this.snapshots = snapshots;
        this.jdbc = jdbc;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        try {
            current();
        } catch (Throwable ignored) {
            // Non-blocking best-effort warm-up at startup.
        }
    }

    @PreDestroy
    void close() {
        worker.shutdownNow();
    }

    public synchronized SnapshotState current() {
        SnapshotState cur = state;
        boolean stale = cur.finishedAt() != null &&
                Instant.parse(cur.finishedAt()).plusSeconds("FAILED".equals(cur.state()) ? FAIL_RETRY_SECONDS : CACHE_TTL_SECONDS)
                        .isBefore(clock.instant());
        if ("IDLE".equals(cur.state()) || stale) {
            state = new SnapshotState("RUNNING", cur.report(), cur.finishedAt());
            worker.submit(this::refresh);
        }
        return state;
    }

    void refresh() {
        try {
            var snap = snapshots.load();
            Instant now = clock.instant();
            var report = MomentumSignals.compute(snap, now.toString());
            state = new SnapshotState("DONE", report, now.toString());
            try {
                persistAndEvaluate(snap, report, now);
            } catch (RuntimeException dbError) {
                log.warn("Momentum snapshot persistence skipped: {}", dbError.getClass().getSimpleName());
            }
        } catch (Throwable error) {
            log.warn("Momentum snapshot scan failed: {}", error.getClass().getSimpleName());
            state = new SnapshotState("FAILED", state.report(), clock.instant().toString());
            if (error instanceof VirtualMachineError vmError) throw vmError;
        }
    }

    public Map<String, StockSignal> batch(List<String> ids) {
        // Never block HTTP threads with a synchronous full-market scan; current() triggers the single background worker.
        var report = current().report();
        if (report == null) return Map.of();
        var out = new LinkedHashMap<String, StockSignal>();
        for (String id : ids) {
            if (id == null) continue;
            var signal = report.byId().get(id);
            if (signal != null) out.put(id, signal);
        }
        return out;
    }

    public List<SnapshotReview> listReviews(int limit) {
        int cap = Math.max(1, Math.min(limit, 30));
        var rows = jdbc.query("""
                SELECT trade_date, source_kind, scanned_count, participated_count, excluded_count,
                       steady_count, overheated_count,
                       eval_5d_date, eval_5d_market_median, eval_5d_market_count,
                       eval_5d_steady_mean, eval_5d_steady_win_rate, eval_5d_steady_valid,
                       eval_5d_overheated_mean, eval_5d_overheated_valid,
                       eval_10d_date, eval_10d_market_median, eval_10d_market_count,
                       eval_10d_steady_mean, eval_10d_steady_win_rate, eval_10d_steady_valid,
                       eval_10d_overheated_mean, eval_10d_overheated_valid
                FROM momentum_snapshot
                ORDER BY trade_date DESC
                LIMIT ?
                """, (rs, n) -> {
            String date = rs.getObject(1, LocalDate.class).toString();
            return new SnapshotReview(
                    date, rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                    rs.getInt(6), rs.getInt(7),
                    strDate(rs.getObject(8, LocalDate.class)), decStr(rs.getBigDecimal(9)), (Integer) rs.getObject(10),
                    decStr(rs.getBigDecimal(11)), decStr(rs.getBigDecimal(12)), (Integer) rs.getObject(13),
                    decStr(rs.getBigDecimal(14)), (Integer) rs.getObject(15),
                    strDate(rs.getObject(16, LocalDate.class)), decStr(rs.getBigDecimal(17)), (Integer) rs.getObject(18),
                    decStr(rs.getBigDecimal(19)), decStr(rs.getBigDecimal(20)), (Integer) rs.getObject(21),
                    decStr(rs.getBigDecimal(22)), (Integer) rs.getObject(23),
                    List.of(), List.of()
            );
        }, cap);
        var result = new ArrayList<SnapshotReview>(rows.size());
        for (var row : rows) {
            var items = jdbc.query("""
                    SELECT tier, rank_no, instrument_id, display_name, board, base_close, momentum_score,
                           ret_5d, ret_20d, fwd_5d_return, fwd_5d_status, fwd_10d_return, fwd_10d_status
                    FROM momentum_snapshot_item
                    WHERE trade_date = ?
                    ORDER BY tier, rank_no
                    """, (rs, n) -> new ReviewItem(
                    rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                    decStr(rs.getBigDecimal(6)), rs.getInt(7), decStr(rs.getBigDecimal(8)), decStr(rs.getBigDecimal(9)),
                    decStr(rs.getBigDecimal(10)), rs.getString(11), decStr(rs.getBigDecimal(12)), rs.getString(13)
            ), Date.valueOf(row.tradeDate()));
            var steady = new ArrayList<ReviewItem>();
            var overheated = new ArrayList<ReviewItem>();
            for (var item : items) {
                if (MomentumSignals.TIER_STEADY.equals(item.tier())) steady.add(item);
                else overheated.add(item);
            }
            result.add(new SnapshotReview(
                    row.tradeDate(), row.sourceKind(), row.scannedCount(), row.participatedCount(), row.excludedCount(),
                    row.steadyCount(), row.overheatedCount(),
                    row.eval5dDate(), row.eval5dMarketMedian(), row.eval5dMarketCount(),
                    row.eval5dSteadyMean(), row.eval5dSteadyWinRate(), row.eval5dSteadyValid(),
                    row.eval5dOverheatedMean(), row.eval5dOverheatedValid(),
                    row.eval10dDate(), row.eval10dMarketMedian(), row.eval10dMarketCount(),
                    row.eval10dSteadyMean(), row.eval10dSteadyWinRate(), row.eval10dSteadyValid(),
                    row.eval10dOverheatedMean(), row.eval10dOverheatedValid(),
                    List.copyOf(steady), List.copyOf(overheated)
            ));
        }
        return List.copyOf(result);
    }

    void persistAndEvaluate(MarketSnapshotService.Snapshot snap, Report report, Instant now) {
        if (snap.tradeDate() == null || report.participated() == 0) return;
        Integer existingCount = jdbc.queryForObject("SELECT COUNT(*) FROM momentum_snapshot", Integer.class);
        if (existingCount == null || existingCount == 0) {
            backfillHistoricalSnapshots(snap, now);
        }
        saveSnapshotIfAbsent(LocalDate.parse(snap.tradeDate()), "LIVE_CLOSE", report, now);
        evaluatePendingSnapshots(snap, now);
    }

    private void backfillHistoricalSnapshots(MarketSnapshotService.Snapshot snap, Instant now) {
        var allDates = new TreeSet<String>();
        for (var series : snap.series().values()) {
            for (var point : series.points()) {
                if (point.date() != null && point.tradeStatus() == 1) allDates.add(point.date());
            }
        }
        var dateList = new ArrayList<>(allDates);
        int totalDates = dateList.size();
        if (totalDates < 80) return;
        // 选择倒数第 10、20、...、60 个交易日做点时切片回放（保证每个切片前有充足历史、后有 5/10 日可核验）。
        for (int step = 1; step <= BACKFILL_COUNT; step++) {
            int idx = totalDates - 1 - step * BACKFILL_STEP_DAYS;
            if (idx < 65) break;
            String targetDate = dateList.get(idx);
            var pitReport = computePointInTime(snap, targetDate, now.toString());
            if (pitReport.participated() >= 10) {
                saveSnapshotIfAbsent(LocalDate.parse(targetDate), "BACKFILL_PIT", pitReport, now);
            }
        }
    }

    private Report computePointInTime(MarketSnapshotService.Snapshot snap, String targetDate, String finishedAt) {
        var slicedSeries = new LinkedHashMap<String, MarketSnapshotService.Series>();
        for (var entry : snap.directory()) {
            var series = snap.series().get(entry.instrumentId());
            if (series == null || series.points().isEmpty()) continue;
            var cut = new ArrayList<MarketResponseMapper.DailyPoint>();
            for (var p : series.points()) {
                if (p.date() != null && p.date().compareTo(targetDate) <= 0) cut.add(p);
                else break;
            }
            if (!cut.isEmpty()) {
                slicedSeries.put(entry.instrumentId(),
                        new MarketSnapshotService.Series(entry.instrumentId(), entry.name(), entry.verified(), cut));
            }
        }
        var pitSnapshot = new MarketSnapshotService.Snapshot(targetDate, snap.directory(), slicedSeries, snap.loadedAtMillis());
        return MomentumSignals.compute(pitSnapshot, finishedAt);
    }

    void saveSnapshotIfAbsent(LocalDate tradeDate, String sourceKind, Report report, Instant now) {
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM momentum_snapshot WHERE trade_date = ?", Integer.class, Date.valueOf(tradeDate));
        if (exists != null && exists > 0) return;
        var steady = MomentumSignals.filterAndSort(report, MomentumSignals.TIER_STEADY, null, true,
                MomentumSignals.DEFAULT_MIN_AMOUNT_5D_YUAN, "score", STEADY_TOP_N);
        var overheated = MomentumSignals.filterAndSort(report, MomentumSignals.TIER_OVERHEATED, null, true,
                MomentumSignals.DEFAULT_MIN_AMOUNT_5D_YUAN, "score", OVERHEATED_TOP_N);
        Timestamp ts = Timestamp.from(now);
        jdbc.update("""
                INSERT INTO momentum_snapshot(
                    trade_date, source_kind, scanned_count, participated_count, excluded_count,
                    steady_count, overheated_count, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, Date.valueOf(tradeDate), sourceKind, report.scanned(), report.participated(),
                report.excluded(), steady.size(), overheated.size(), ts, ts);
        insertItems(tradeDate, MomentumSignals.TIER_STEADY, steady);
        insertItems(tradeDate, MomentumSignals.TIER_OVERHEATED, overheated);
    }

    private void insertItems(LocalDate tradeDate, String tier, List<StockSignal> items) {
        for (int i = 0; i < items.size(); i++) {
            var s = items.get(i);
            jdbc.update("""
                    INSERT INTO momentum_snapshot_item(
                        trade_date, tier, rank_no, instrument_id, display_name, board,
                        base_close, momentum_score, ret_1d, ret_5d, ret_20d
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Date.valueOf(tradeDate), tier, i + 1, s.instrumentId(), s.name(), s.board(),
                    MomentumSignals.decimal(s.close()), s.momentumScore() == null ? 0 : s.momentumScore(),
                    MomentumSignals.decimal(s.ret1d()), MomentumSignals.decimal(s.ret5d()), MomentumSignals.decimal(s.ret20d()));
        }
    }

    void evaluatePendingSnapshots(MarketSnapshotService.Snapshot snap, Instant now) {
        var allDates = new TreeSet<String>();
        var closeByStockDate = new LinkedHashMap<String, Map<String, BigDecimal>>();
        var jumpDatesByStock = new LinkedHashMap<String, java.util.Set<String>>();
        for (var series : snap.series().values()) {
            var map = new LinkedHashMap<String, BigDecimal>();
            var jumps = new java.util.HashSet<String>();
            String board = MarketScreen.classifyBoard(series.instrumentId());
            BigDecimal limit = ("CHINEXT".equals(board) || "STAR".equals(board)) ? new BigDecimal("20.8") : new BigDecimal("10.8");
            BigDecimal prevClose = null;
            for (var p : series.points()) {
                if (p.date() == null || p.tradeStatus() != 1) continue;
                BigDecimal c = MomentumSignals.positive(p.close());
                if (c == null) continue;
                allDates.add(p.date());
                map.put(p.date(), c);
                if (prevClose != null) {
                    BigDecimal pct = MomentumSignals.pctChange(c, prevClose);
                    if (pct != null && pct.abs().compareTo(limit) > 0) jumps.add(p.date());
                }
                prevClose = c;
            }
            closeByStockDate.put(series.instrumentId(), map);
            jumpDatesByStock.put(series.instrumentId(), jumps);
        }
        var dates = new ArrayList<>(allDates);
        var pendingDates = jdbc.queryForList("""
                SELECT trade_date FROM momentum_snapshot
                WHERE eval_5d_date IS NULL OR eval_10d_date IS NULL
                ORDER BY trade_date
                """, Date.class);
        Timestamp ts = Timestamp.from(now);
        for (var sqlDate : pendingDates) {
            String baseDate = sqlDate.toLocalDate().toString();
            int baseIdx = Collections.binarySearch(dates, baseDate);
            if (baseIdx < 0) continue;
            evaluateHorizon(dates, baseIdx, 5, baseDate, sqlDate, closeByStockDate, jumpDatesByStock, ts);
            evaluateHorizon(dates, baseIdx, 10, baseDate, sqlDate, closeByStockDate, jumpDatesByStock, ts);
        }
    }

    private void evaluateHorizon(
            List<String> dates,
            int baseIdx,
            int horizon,
            String baseDate,
            Date sqlDate,
            Map<String, Map<String, BigDecimal>> closeByStockDate,
            Map<String, java.util.Set<String>> jumpDatesByStock,
            Timestamp nowTs) {
        if (baseIdx + horizon >= dates.size()) return;
        String targetDate = dates.get(baseIdx + horizon);
        var checkCol = horizon == 5 ? "eval_5d_date" : "eval_10d_date";
        Integer done = jdbc.queryForObject(
                "SELECT COUNT(*) FROM momentum_snapshot WHERE trade_date = ? AND " + checkCol + " IS NOT NULL",
                Integer.class, sqlDate);
        if (done != null && done > 0) return;

        // 全市场同口径可比股票中位数（两日均正常成交且期间无异常跳变）
        var marketReturns = new ArrayList<BigDecimal>();
        for (var entry : closeByStockDate.entrySet()) {
            var map = entry.getValue();
            BigDecimal b = map.get(baseDate);
            BigDecimal t = map.get(targetDate);
            if (b == null || t == null) continue;
            if (hasJumpInWindow(jumpDatesByStock.get(entry.getKey()), dates, baseIdx + 1, baseIdx + horizon)) continue;
            BigDecimal r = MomentumSignals.pctChange(t, b);
            if (r != null) marketReturns.add(r);
        }
        marketReturns.sort(BigDecimal::compareTo);
        BigDecimal median = median(marketReturns);

        var items = jdbc.query("""
                SELECT tier, rank_no, instrument_id, base_close FROM momentum_snapshot_item WHERE trade_date = ?
                """, (rs, n) -> new Object[]{rs.getString(1), rs.getInt(2), rs.getString(3), rs.getBigDecimal(4)}, sqlDate);
        var steadyReturns = new ArrayList<BigDecimal>();
        var overheatedReturns = new ArrayList<BigDecimal>();
        String retCol = horizon == 5 ? "fwd_5d_return" : "fwd_10d_return";
        String stCol = horizon == 5 ? "fwd_5d_status" : "fwd_10d_status";
        for (Object[] item : items) {
            String tier = (String) item[0];
            int rankNo = (int) item[1];
            String stockId = (String) item[2];
            BigDecimal baseClose = (BigDecimal) item[3];
            var map = closeByStockDate.getOrDefault(stockId, Map.of());
            BigDecimal targetClose = map.get(targetDate);
            String status;
            BigDecimal ret = null;
            if (hasJumpInWindow(jumpDatesByStock.getOrDefault(stockId, java.util.Set.of()), dates, baseIdx + 1, baseIdx + horizon)) {
                status = "ABNORMAL_JUMP";
            } else if (targetClose == null) {
                status = "MISSING";
            } else {
                ret = MomentumSignals.pctChange(targetClose, baseClose);
                status = ret == null ? "MISSING" : "OK";
            }
            jdbc.update("UPDATE momentum_snapshot_item SET " + retCol + " = ?, " + stCol + " = ? WHERE trade_date = ? AND tier = ? AND rank_no = ?",
                    ret, status, sqlDate, tier, rankNo);
            if (ret != null) {
                if (MomentumSignals.TIER_STEADY.equals(tier)) steadyReturns.add(ret);
                else overheatedReturns.add(ret);
            }
        }
        BigDecimal steadyMean = mean(steadyReturns);
        BigDecimal steadyWin = winRate(steadyReturns);
        BigDecimal overheatedMean = mean(overheatedReturns);
        if (horizon == 5) {
            jdbc.update("""
                    UPDATE momentum_snapshot SET
                        eval_5d_date = ?, eval_5d_market_median = ?, eval_5d_market_count = ?,
                        eval_5d_steady_mean = ?, eval_5d_steady_win_rate = ?, eval_5d_steady_valid = ?,
                        eval_5d_overheated_mean = ?, eval_5d_overheated_valid = ?, updated_at = ?
                    WHERE trade_date = ?
                    """, Date.valueOf(targetDate), median, marketReturns.size(),
                    steadyMean, steadyWin, steadyReturns.size(),
                    overheatedMean, overheatedReturns.size(), nowTs, sqlDate);
        } else {
            jdbc.update("""
                    UPDATE momentum_snapshot SET
                        eval_10d_date = ?, eval_10d_market_median = ?, eval_10d_market_count = ?,
                        eval_10d_steady_mean = ?, eval_10d_steady_win_rate = ?, eval_10d_steady_valid = ?,
                        eval_10d_overheated_mean = ?, eval_10d_overheated_valid = ?, updated_at = ?
                    WHERE trade_date = ?
                    """, Date.valueOf(targetDate), median, marketReturns.size(),
                    steadyMean, steadyWin, steadyReturns.size(),
                    overheatedMean, overheatedReturns.size(), nowTs, sqlDate);
        }
    }

    private static boolean hasJumpInWindow(java.util.Set<String> jumps, List<String> dates, int from, int to) {
        if (jumps == null || jumps.isEmpty()) return false;
        for (int i = from; i <= to; i++) {
            if (jumps.contains(dates.get(i))) return true;
        }
        return false;
    }

    private static BigDecimal mean(List<BigDecimal> values) {
        if (values.isEmpty()) return null;
        BigDecimal sum = BigDecimal.ZERO;
        for (var v : values) sum = sum.add(v);
        return sum.divide(BigDecimal.valueOf(values.size()), 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal winRate(List<BigDecimal> values) {
        if (values.isEmpty()) return null;
        int wins = 0;
        for (var v : values) if (v.signum() > 0) wins++;
        return BigDecimal.valueOf(wins * 100L).divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal median(List<BigDecimal> sorted) {
        int n = sorted.size();
        if (n == 0) return null;
        if (n % 2 == 1) return sorted.get(n / 2).setScale(4, RoundingMode.HALF_UP);
        return sorted.get(n / 2 - 1).add(sorted.get(n / 2)).divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);
    }

    private static String strDate(LocalDate d) { return d == null ? null : d.toString(); }
    private static String decStr(BigDecimal d) { return d == null ? null : d.stripTrailingZeros().toPlainString(); }
}
