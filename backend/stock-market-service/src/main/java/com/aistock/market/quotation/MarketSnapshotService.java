package com.aistock.market.quotation;

import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import com.aistock.market.indicator.ExtendedIndicators;
import com.aistock.market.indicator.TechnicalIndicators;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 批量读取沪深股票当前已发布 RAW 日线快照，供选股、评分、排行与情绪共用同一口径。
 * 每只股票只选一个当前头：优先覆盖日更新，其次发布时间；BaoStock 历史头与
 * Tushare 收盘回退头不混入同一条序列。
 */
@Service
public class MarketSnapshotService {
    public record Entry(String instrumentId, String name, boolean verified) {}
    public record Series(String instrumentId, String name, boolean verified, List<DailyPoint> points) {
        public DailyPoint last() { return points.isEmpty() ? null : points.get(points.size() - 1); }
    }
    public record Snapshot(String tradeDate, List<Entry> directory, Map<String, Series> series, long loadedAtMillis) {
        public int size() { return directory.size(); }
    }

    private static final String STOCK = "^(SH|SZ)[0-9]{6}$";
    private static final long SNAPSHOT_CACHE_TTL_MS = 120_000L;
    private final JdbcTemplate jdbc;
    private final TechnicalIndicators indicators;
    private final ExtendedIndicators extendedIndicators = new ExtendedIndicators();
    private final Object loadLock = new Object();
    private volatile Snapshot cachedSnapshot;

    public MarketSnapshotService(JdbcTemplate jdbc, TechnicalIndicators indicators) {
        this.jdbc = jdbc;
        this.indicators = indicators;
    }

    public Snapshot load() {
        long now = System.currentTimeMillis();
        Snapshot current = cachedSnapshot;
        if (current != null && now - current.loadedAtMillis() < SNAPSHOT_CACHE_TTL_MS) {
            return current;
        }
        synchronized (loadLock) {
            now = System.currentTimeMillis();
            current = cachedSnapshot;
            if (current != null && now - current.loadedAtMillis() < SNAPSHOT_CACHE_TTL_MS) {
                return current;
            }
            Snapshot fresh = loadUncached();
            cachedSnapshot = fresh;
            return fresh;
        }
    }

    private Snapshot loadUncached() {
        var directory = jdbc.query("""
                SELECT instrument_id, display_name, name_verified FROM instrument
                WHERE demo_only = FALSE AND listing_status = 'ACTIVE' AND instrument_id REGEXP ?
                ORDER BY instrument_id
                """, (rs, n) -> {
            boolean verified = rs.getBoolean(3);
            String name = verified && rs.getString(2) != null && !rs.getString(2).isBlank() ? rs.getString(2) : rs.getString(1);
            return new Entry(rs.getString(1), name, verified);
        }, STOCK);
        LocalDate latest = jdbc.queryForObject("""
                SELECT MAX(b.trade_date) FROM market_daily_bar b
                JOIN market_data_version v ON v.version_id = b.version_id AND v.status = 'AVAILABLE'
                JOIN instrument_data_head h ON h.version_id = b.version_id
                  AND h.provider = v.provider AND h.price_basis = v.price_basis
                JOIN instrument i ON i.instrument_id = h.instrument_id
                WHERE i.demo_only = FALSE AND i.listing_status = 'ACTIVE' AND i.instrument_id REGEXP ?
                  AND h.provider IN ('baostock','tushare') AND h.price_basis = 'RAW'
                """, (rs, n) -> rs.getObject(1, LocalDate.class), STOCK);
        if (latest == null) return new Snapshot(null, List.copyOf(directory), Map.of(), System.currentTimeMillis());
        // Load ~400 calendar days (~260+ trading days) so MA120/MA250 and MA60 with suspensions are genuinely populated.
        var cutoff = latest.minusDays(400);
        Map<String, List<RawBar>> bars = new LinkedHashMap<>();
        jdbc.query("""
                SELECT i.instrument_id, b.trade_date, b.open_price, b.high_price, b.low_price, b.close_price,
                       b.volume_shares, b.amount_yuan, b.trade_status
                FROM instrument i
                JOIN (
                  SELECT h.instrument_id, h.version_id,
                         ROW_NUMBER() OVER (PARTITION BY h.instrument_id
                           ORDER BY v.coverage_end DESC, v.published_at DESC,
                             CASE WHEN h.provider = 'tushare' THEN 0 ELSE 1 END,
                             h.revision DESC, h.version_id DESC) AS rn
                  FROM instrument_data_head h
                  JOIN market_data_version v ON v.version_id = h.version_id
                    AND v.instrument_id = h.instrument_id AND v.provider = h.provider
                    AND v.price_basis = h.price_basis AND v.status = 'AVAILABLE'
                  WHERE h.provider IN ('baostock','tushare') AND h.price_basis = 'RAW'
                ) pick ON pick.instrument_id = i.instrument_id AND pick.rn = 1
                JOIN market_daily_bar b ON b.version_id = pick.version_id
                WHERE i.demo_only = FALSE AND i.listing_status = 'ACTIVE' AND i.instrument_id REGEXP ? AND b.trade_date >= ?
                ORDER BY i.instrument_id, b.trade_date
                """, rs -> {
            bars.computeIfAbsent(rs.getString(1), key -> new ArrayList<>()).add(new RawBar(
                    rs.getObject(2, LocalDate.class), rs.getBigDecimal(3), rs.getBigDecimal(4),
                    rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                    rs.getInt(9), null));
        }, STOCK, Date.valueOf(cutoff));
        Map<String, Series> series = new LinkedHashMap<>();
        for (var entry : directory) {
            var rows = bars.get(entry.instrumentId());
            if (rows == null || rows.isEmpty()) continue;
            var points = indicators.calculate(rows);
            var ext = extendedIndicators.calculate(rows);
            var visible = new ArrayList<DailyPoint>(rows.size());
            for (int i = 0; i < rows.size(); i++) visible.add(MarketResponseMapper.point(rows.get(i), points.get(i), ext.get(i)));
            series.put(entry.instrumentId(), new Series(entry.instrumentId(), entry.name(), entry.verified(), List.copyOf(visible)));
        }
        return new Snapshot(latest.toString(), List.copyOf(directory), Collections.unmodifiableMap(series), System.currentTimeMillis());
    }
}
