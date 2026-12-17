package com.aistock.market.refresh;

import com.aistock.market.quotation.RawBar;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
class TushareCloseLedger {
    private static final int MAX_ATTEMPTS = 3;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> CLOSE_COLUMNS = List.of("open", "high", "low", "close", "volumeShares", "amountYuan");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    TushareCloseLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        transaction.setTimeout(5);
    }

    Optional<Attempt> claim(LocalDate day, Instant now) {
        return transaction.execute(status -> {
            var time = Timestamp.from(now);
            jdbc.update("""
                    INSERT INTO tushare_close_stage(trade_date,state,next_at,updated_at)
                    VALUES (?,'RETRY_WAIT',?,?) ON DUPLICATE KEY UPDATE trade_date=trade_date
                    """, day, time, time);
            var row = jdbc.queryForObject("""
                    SELECT state,attempts,lease_until,next_at FROM tushare_close_stage
                    WHERE trade_date=? FOR UPDATE
                    """, (result, i) -> new Row(result.getString("state"), result.getInt("attempts"),
                            result.getTimestamp("lease_until"), result.getTimestamp("next_at")), day);
            if (row == null || "STAGED".equals(row.state()) || "FAILED".equals(row.state())) return Optional.empty();
            if ("RUNNING".equals(row.state())) {
                if (row.lease().after(time)) return Optional.empty();
                boolean retry = row.attempts() < MAX_ATTEMPTS;
                jdbc.update("""
                        UPDATE tushare_close_stage SET state=?, attempt_id=NULL, lease_until=NULL,
                            next_at=?,updated_at=?,error_code='LEASE_EXPIRED' WHERE trade_date=?
                        """, retry ? "RETRY_WAIT" : "FAILED", Timestamp.from(now.plusSeconds(900)), time, day);
                return Optional.empty();
            }
            if (row.next().after(time) || row.attempts() >= MAX_ATTEMPTS) return Optional.empty();
            int ordinal = row.attempts() + 1;
            var id = UUID.randomUUID().toString();
            jdbc.update("""
                    UPDATE tushare_close_stage SET state='RUNNING',attempts=?,attempt_id=?,lease_until=?,
                         updated_at=?,error_code=NULL WHERE trade_date=?
                    """, ordinal, id, Timestamp.from(now.plusSeconds(90)), time, day);
            return Optional.of(new Attempt(day, id, ordinal));
        });
    }

    Set<String> directory() {
        return Set.copyOf(jdbc.queryForList("""
                SELECT instrument_id FROM instrument
                WHERE demo_only=FALSE AND listing_status='ACTIVE' AND name_verified=TRUE
                 AND instrument_id REGEXP '^(SH|SZ)[0-9]{6}$'
                """, String.class));
    }

    boolean stage(Attempt attempt, Instant now, TushareDailyBatchClient.Batch batch) {
        var time = Timestamp.from(now);
        return jdbc.update("""
                UPDATE tushare_close_stage SET state='STAGED',content_hash=?,row_count=?,candidate_json=?,
                    updated_at=?,attempt_id=NULL,lease_until=NULL,error_code=NULL
                WHERE trade_date=? AND attempt_id=? AND state='RUNNING' AND lease_until>?
                """, batch.hash(), batch.rows(), batch.json(), time, attempt.day(), attempt.id(), time) == 1;
    }

    void fail(Attempt attempt, Instant now, String code, boolean retryable) {
        boolean retry = retryable && attempt.ordinal() < MAX_ATTEMPTS;
        var time = Timestamp.from(now);
        jdbc.update("""
                UPDATE tushare_close_stage SET state=?,error_code=?,next_at=?,updated_at=?,
                   attempt_id=NULL,lease_until=NULL
                WHERE trade_date=? AND attempt_id=? AND state='RUNNING' AND lease_until>?
                """, retry ? "RETRY_WAIT" : "FAILED", code, Timestamp.from(now.plusSeconds(900)),
                time, attempt.day(), attempt.id(), time);
    }

    Optional<CloseHead> closeHead(String stock) {
        return jdbc.query("""
                SELECT h.version_id,h.revision,i.display_name,v.coverage_end,v.source_payload_hash,h.provider
                FROM instrument_data_head h
                JOIN market_data_version v ON v.version_id=h.version_id
                JOIN instrument i ON i.instrument_id=h.instrument_id
                WHERE h.instrument_id=? AND h.provider IN ('baostock','tushare') AND h.price_basis='RAW'
                  AND v.status='AVAILABLE' AND i.demo_only=FALSE AND i.listing_status='ACTIVE'
                  AND i.name_verified=TRUE
                ORDER BY CASE WHEN h.provider='tushare' THEN 0 ELSE 1 END
                """, (rs, row) -> new CloseHead(rs.getString(1), rs.getLong(2), rs.getString(3),
                        rs.getObject(4, LocalDate.class), rs.getString(5), rs.getString(6)), stock).stream().findFirst();
    }

    Optional<StagedClose> nextCloseBar(String stock, LocalDate after, LocalDate cutoff) {
        return jdbc.query("""
                SELECT trade_date,updated_at,content_hash,
                       JSON_UNQUOTE(JSON_EXTRACT(candidate_json,'$.source')) AS source,
                       JSON_UNQUOTE(JSON_EXTRACT(candidate_json,'$.tradeDate')) AS source_day,
                       JSON_EXTRACT(candidate_json,'$.columns') AS columns_json,
                       JSON_EXTRACT(candidate_json,?) AS bar_json
                FROM tushare_close_stage
                WHERE trade_date>? AND trade_date<=? AND state='STAGED'
                ORDER BY trade_date LIMIT 1
                """, (rs, row) -> {
            var day = rs.getObject("trade_date", LocalDate.class);
            var hash = rs.getString("content_hash");
            if (!"tushare".equals(rs.getString("source")) || !day.toString().equals(rs.getString("source_day"))
                    || hash == null || !hash.matches("[a-f0-9]{64}")) {
                throw new IllegalStateException("Invalid Tushare staging provenance");
            }
            return new StagedClose(day, rs.getTimestamp("updated_at").toInstant(), hash,
                    decodeCloseBar(day, rs.getString("columns_json"), rs.getString("bar_json")));
        }, "$.rows." + stock, after, cutoff).stream().findFirst();
    }

    private RawBar decodeCloseBar(LocalDate day, String columns, String values) {
        try {
            if (!JSON.valueToTree(CLOSE_COLUMNS).equals(JSON.readTree(columns))) {
                throw new IllegalStateException("Invalid Tushare staged column order");
            }
            if (values == null) return null;
            var row = JSON.readTree(values);
            if (!row.isArray() || row.size() != CLOSE_COLUMNS.size()) {
                throw new IllegalStateException("Invalid Tushare staged bar");
            }
            var numbers = new BigDecimal[CLOSE_COLUMNS.size()];
            for (int index = 0; index < numbers.length; index++) {
                if (!row.get(index).isTextual()) throw new IllegalStateException("Invalid Tushare staged value");
                numbers[index] = new BigDecimal(row.get(index).textValue());
            }
            return new RawBar(day, numbers[0], numbers[1], numbers[2], numbers[3], numbers[4], numbers[5], 1, null);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Invalid Tushare staged JSON", failure);
        }
    }

    record CloseHead(String versionId, long revision, String name, LocalDate end, String sourceHash, String provider) {}
    record StagedClose(LocalDate day, Instant fetchedAt, String hash, RawBar bar) {}

    private record Row(String state, int attempts, Timestamp lease, Timestamp next) {}
    record Attempt(LocalDate day, String id, int ordinal) {}
}
