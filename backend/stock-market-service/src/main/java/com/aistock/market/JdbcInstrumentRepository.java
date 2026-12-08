package com.aistock.market;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcInstrumentRepository implements InstrumentRepository {
    private final JdbcTemplate jdbc;

    public JdbcInstrumentRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<InstrumentView> findById(String instrumentId) {
        var rows = jdbc.query("SELECT instrument_id, ticker, display_name, demo_only FROM instrument WHERE instrument_id = ?",
                (rs, row) -> new InstrumentView(rs.getString("instrument_id"), rs.getString("ticker"),
                        rs.getString("display_name"), rs.getBoolean("demo_only")), instrumentId);
        return rows.stream().findFirst();
    }

    @Override
    public List<String> missingDaily(String after, int limit) {
        return jdbc.queryForList("""
                SELECT i.instrument_id FROM instrument i
                WHERE i.instrument_id > ? AND i.demo_only = FALSE
                  AND i.listing_status = 'ACTIVE' AND i.name_verified = TRUE
                  AND i.instrument_id REGEXP '^(SH|SZ)[0-9]{6}$'
                  AND NOT EXISTS (
                    SELECT 1 FROM instrument_data_head h
                    JOIN market_data_version v ON v.version_id = h.version_id AND v.status = 'AVAILABLE'
                    WHERE h.instrument_id = i.instrument_id AND h.provider = 'baostock'
                      AND h.price_basis = 'RAW'
                      AND EXISTS (SELECT 1 FROM market_daily_bar b WHERE b.version_id = v.version_id)
                  )
                ORDER BY i.instrument_id LIMIT ?
                """, String.class, after, limit);
    }
    
    @Override
    public List<String> dueDaily(String after, int limit, LocalDate through) {
        return jdbc.queryForList("""
                SELECT i.instrument_id FROM instrument i
                JOIN instrument_data_head h ON h.instrument_id = i.instrument_id
                  AND h.provider = 'baostock' AND h.price_basis = 'RAW'
                JOIN market_data_version v ON v.version_id = h.version_id AND v.status = 'AVAILABLE'
                WHERE i.instrument_id > ? AND i.demo_only = FALSE
                  AND i.listing_status = 'ACTIVE' AND i.name_verified = TRUE
                  AND i.instrument_id REGEXP '^(SH|SZ)[0-9]{6}$'
                  AND (v.calendar_end IS NULL OR v.calendar_end < ?)
                ORDER BY i.instrument_id LIMIT ?
                """, String.class, after, through, limit);
    }

}
