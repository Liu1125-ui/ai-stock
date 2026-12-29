package com.aistock.market.quotation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Query-only prices with independent versions and an atomic current pointer per instrument. */
@Repository
public class ExpandedDailyStore {
    static final String PROVIDER = "akshare-sina";
    static final List<String> PILOT = List.of("HK00700", "HK09988", "SHE510300", "SZE159919", "SHI000300");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper mapper = JsonMapper.builder().addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    record Head(String version, LocalDate last, BigDecimal close, String error, String provider) {}
    record Snapshot(String version, Instant fetchedAt, LocalDate last, String error, List<RawBar> bars, String provider) {}

    public ExpandedDailyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    LocalDate hkListed(String id){
        return jdbc.query("SELECT coalesce(ipo_date,'1970-01-01') FROM instrument WHERE instrument_id=? AND market='HK' AND security_type='HK_STOCK' AND demo_only=0 AND listing_status='ACTIVE'",
            (rs,n)->rs.getDate(1).toLocalDate(),id).stream().findFirst().orElse(null);
    }

    Head head(String id) {
        return jdbc.query("""
                SELECT h.version_id, v.last_trade_date, v.close_price, h.last_error_code,v.provider
                FROM expanded_daily_head h LEFT JOIN expanded_daily_version v ON v.version_id=h.version_id
                WHERE h.instrument_id=?
                """, (rs, n) -> new Head(rs.getString(1), rs.getObject(2, LocalDate.class),
                rs.getBigDecimal(3), rs.getString(4),rs.getString(5)), id).stream().findFirst().orElse(null);
    }

    List<TradingDay> mainlandCalendar(LocalDate end) {
        return jdbc.query("""
            SELECT d.dt,d.op FROM independent_calendar_head h
            JOIN independent_calendar_version v USING(version_id,provider)
            JOIN JSON_TABLE(v.candidate_json,'$.days[*]' COLUMNS(
              dt DATE PATH '$.date',op INT PATH '$.open')) d
            WHERE h.provider='baostock' AND d.dt BETWEEN ? AND ? AND d.op IN (0,1)
            ORDER BY d.dt
            """,(rs,n)->new TradingDay(rs.getObject(1,LocalDate.class),rs.getBoolean(2)),end.minusDays(29),end);
    }
    Snapshot snapshot(String id, String version) {
        String select = """
                SELECT v.version_id,v.fetched_at,v.last_trade_date,h.last_error_code,v.bars,v.provider
                FROM expanded_daily_version v LEFT JOIN expanded_daily_head h
                  ON h.instrument_id=v.instrument_id AND h.version_id=v.version_id
                WHERE v.instrument_id=? AND
                """;
        return jdbc.query(select + (version == null ? "h.version_id IS NOT NULL" : "v.version_id=?"),
                (rs,n) -> new Snapshot(rs.getString(1), rs.getTimestamp(2).toInstant(),
                        rs.getObject(3, LocalDate.class), rs.getString(4), decode(rs.getString(5)),rs.getString(6)),
                version == null ? new Object[]{id} : new Object[]{id,version}).stream().findFirst().orElse(null);
    }

    boolean publish(String id, List<RawBar> bars, Instant fetched, Instant checked) {
        return publish(id,bars,fetched,checked,PROVIDER);
    }

    boolean publish(String id,List<RawBar> bars,Instant fetched,Instant checked,String provider) {
        var first = bars.get(0);
        var last = bars.get(bars.size()-1);
        var json = encode(bars);
        var hash = digest(PROVIDER.equals(provider) ? json : provider + ":" + json);
        return Boolean.TRUE.equals(transaction.execute(status -> {
            ensureHead(id);
            var head = jdbc.queryForMap("SELECT version_id,checked_at FROM expanded_daily_head WHERE instrument_id=? FOR UPDATE",id);
            var previousCheck = head.get("checked_at");
            if (previousCheck instanceof java.time.LocalDateTime previous
                    && previous.toInstant(java.time.ZoneOffset.UTC).isAfter(checked)) return false;
            if (head.get("version_id") != null) {
                var previous = jdbc.queryForObject("SELECT last_trade_date FROM expanded_daily_version WHERE version_id=?",
                        (rs,n) -> rs.getObject(1, LocalDate.class), head.get("version_id"));
                if (last.date().isBefore(previous)) return false;
            }
            var existing = jdbc.queryForList("SELECT version_id FROM expanded_daily_version WHERE instrument_id=? AND content_hash=?",
                    String.class, id, hash);
            String version;
            if (existing.isEmpty()) {
                version = UUID.randomUUID().toString();
                jdbc.update("INSERT INTO expanded_daily_version (version_id,instrument_id,content_hash,fetched_at,first_trade_date,last_trade_date,close_price,bars,provider) VALUES (?,?,?,?,?,?,?,?,?)",
                        version, id, hash, Timestamp.from(fetched), first.date(), last.date(), last.close(), json, provider);
            } else version = existing.get(0);
            jdbc.update("UPDATE expanded_daily_head SET version_id=?,checked_at=?,last_error_code=NULL WHERE instrument_id=?",
                    version, Timestamp.from(checked), id);
            return true;
        }));
    }

    void fail(String id, String code, Instant checked) {
        transaction.executeWithoutResult(status -> {
            ensureHead(id);
            jdbc.update("""
                    UPDATE expanded_daily_head SET checked_at=?,last_error_code=?
                    WHERE instrument_id=? AND (checked_at IS NULL OR checked_at<?)
                    """, Timestamp.from(checked), code, id, Timestamp.from(checked));
        });
    }

    private void ensureHead(String id) {
        jdbc.update("""
                INSERT INTO expanded_daily_head (instrument_id) VALUES (?)
                ON DUPLICATE KEY UPDATE instrument_id=instrument_id
                """, id);
    }

    private String encode(List<RawBar> bars) {
        try {
            return mapper.writeValueAsString(bars);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid daily snapshot", e);
        }
    }

    private List<RawBar> decode(String payload) {
        try {
            return mapper.readValue(payload, new TypeReference<List<RawBar>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid stored daily snapshot", e);
        }
    }

    private String digest(String json) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
