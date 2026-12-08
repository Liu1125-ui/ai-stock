package com.aistock.scheduler.task;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
class CatalogueDailyBackfillRepository {
    private static final String SELECT_CURSOR =
            "SELECT after_id, revision, next_scan_at FROM catalogue_daily_backfill WHERE scan_id = ?";

    private final JdbcTemplate jdbc;
    private final TaskRepository tasks;
    private final TransactionTemplate transactions;

    CatalogueDailyBackfillRepository(JdbcTemplate jdbc, TaskRepository tasks) {
        this.jdbc = jdbc;
        this.tasks = tasks;
        transactions = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }

    Cursor cursor(int scan) {
        return cursor(scan, false);
    }

    private Cursor cursor(int scan, boolean lock) {
        return jdbc.queryForObject(SELECT_CURSOR + (lock ? " FOR UPDATE" : ""),
                (row, index) -> new Cursor(row.getString("after_id"), row.getLong("revision"),
                        row.getTimestamp("next_scan_at").toInstant()), scan);
    }

    int pending() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM scheduled_task
                WHERE task_type = 'MARKET_REFRESH' AND state IN ('QUEUED','RUNNING','RECONCILING','RETRY_WAIT')
                """, Integer.class);
    }

    void register(int scan, Cursor expected, List<String> ids, LocalDate target, Instant now, int pendingLimit) {
        transactions.executeWithoutResult(status -> {
            // Both scans use the same lock before checking shared queue capacity.
            var capacityLock = cursor(1, true);
            var current = scan == 1 ? capacityLock : cursor(scan, true);
            if (!current.equals(expected)) return;
            if (!ids.isEmpty() && ids.size() > pendingLimit - pending()) return;

            for (var id : ids) {
                tasks.create(id, target, "daily-" + id + "-" + target, now);
            }
            var nextAfter = ids.isEmpty() ? "" : ids.get(ids.size() - 1);
            var nextScan = ids.isEmpty() ? now.plusSeconds(1800) : now;
            jdbc.update("""
                    UPDATE catalogue_daily_backfill SET after_id = ?, revision = revision + 1, next_scan_at = ?
                    WHERE scan_id = ?
                    """, nextAfter, Timestamp.from(nextScan), scan);
        });
    }

    record Cursor(String after, long revision, Instant nextScan) {}
}
