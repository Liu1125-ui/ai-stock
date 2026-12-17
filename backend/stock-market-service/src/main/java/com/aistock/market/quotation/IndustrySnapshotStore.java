package com.aistock.market.quotation;

import java.time.LocalDate;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * H5：从版本化行业快照表读取当前快照（V34/V35 登记），文件仅作回退。
 * 读库失败或没有 CURRENT 快照时返回空快照，由调用方按原逻辑回退到文件。
 */
@Service
class IndustrySnapshotStore {
    private static final Logger LOG = LoggerFactory.getLogger(IndustrySnapshotStore.class);
    private final JdbcTemplate jdbc;

    IndustrySnapshotStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    IndustryReview load() {
        try {
            var heads = jdbc.query("""
                    SELECT snapshot_id, snapshot_date, standard
                    FROM industry_snapshot
                    WHERE status = 'CURRENT'
                    ORDER BY imported_at DESC, snapshot_id DESC
                    LIMIT 1
                    """, (rs, n) -> new Head(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3)));
            if (heads.isEmpty()) return new IndustryReview(List.of());
            var head = heads.get(0);
            var members = jdbc.query("""
                    SELECT instrument_id, effective_date, industry_name, standard
                    FROM industry_snapshot_member
                    WHERE snapshot_id = ?
                    ORDER BY instrument_id
                    """, (rs, n) -> new IndustryReview.Member(rs.getString(1),
                    rs.getObject(2, LocalDate.class).toString(), rs.getString(3), rs.getString(4)), head.snapshotId());
            var review = new IndustryReview(members);
            LOG.info("Industry snapshot loaded {} date={} standard={} members={}",
                    head.snapshotId(), head.snapshotDate(), head.standard(), members.size());
            return review;
        } catch (RuntimeException unavailable) {
            LOG.warn("Industry snapshot registry unavailable; falling back to file ({})",
                    unavailable.getClass().getSimpleName());
            return new IndustryReview(List.of());
        }
    }

    record Head(String snapshotId, LocalDate snapshotDate, String standard) {}
}
