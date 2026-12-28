package com.aistock.user.strategy;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F09 每日不可变策略复盘快照 & G05 快照绑定 AI 解释持久化服务：
 * - 同一 (user, ledger, strategy, version, review_date, input_hash, calc_version) 重复生成返回原快照不变；
 * - 行情晚到、费用更正或计算口径升级只追加新修订号 revision_no，保留 previous_snapshot_id，绝不覆盖旧快照；
 * - AI 解释严格绑定 snapshot_id 与 revision_no，不静默回退到实时统计。
 */
@Service
public class StrategyReviewSnapshotService {
    public static final String CALC_VERSION = "daily-review-v2";
    public static final String PROMPT_VERSION = "review-explain-v1";

    public record SnapshotSummaryData(
            int triggerCount,
            int executedSignalCount,
            String executionRatePct,
            int closedTrades,
            int winningTrades,
            String winRatePct,
            long totalFeesFen,
            long realizedPnlFen,
            Long floatingPnlFen,
            long endingCashFen,
            boolean valuationComplete,
            List<String> missingReasons,
            List<String> signalIds,
            List<String> orderIds,
            List<String> executionIds
    ) {}

    public record ReviewSnapshotView(
            String snapshotId,
            String strategyId,
            int strategyVersion,
            LocalDate reviewDate,
            int revisionNo,
            String previousSnapshotId,
            String revisionReason,
            String state, // WAITING_SETTLEMENT | WAITING_MARKET | PARTIAL_VALUATION | COMPLETE
            String calcVersion,
            String inputHash,
            String marketVersionId,
            SnapshotSummaryData summary,
            boolean hasNewerRevision,
            int latestRevisionNo,
            Instant createdAt
    ) {}

    public record BoundExplanationView(
            String explanationId,
            String snapshotId,
            int revisionNo,
            String modelVersion,
            String promptVersion,
            String status,
            String factSummary,
            List<StrategyPredictionClient.ExplainParagraph> paragraphs,
            String message,
            boolean hasNewerSnapshot,
            int latestRevisionNo,
            Instant createdAt
    ) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;
    private final StrategyPredictionClient predictionClient;
    private final String internalToken;

    public StrategyReviewSnapshotService(
            JdbcTemplate db,
            PlatformTransactionManager txManager,
            ObjectMapper json,
            Clock clock,
            StrategyPredictionClient predictionClient,
            @org.springframework.beans.factory.annotation.Value("${aistock.internal.token:}") String internalToken) {
        this.db = db;
        this.tx = new TransactionTemplate(txManager);
        this.json = json;
        this.clock = clock;
        this.predictionClient = predictionClient;
        this.internalToken = internalToken == null ? "" : internalToken;
    }

    /** Generate (or idempotently reuse) an immutable daily review snapshot for the authenticated owner. */
    static LocalDate resolveReviewDate(Clock clock, LocalDate requested) {
        LocalDate today = LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai")));
        if (requested != null && requested.isAfter(today)) {
            throw new BusinessException("VALIDATION_FAILED", "复盘截止日期不能晚于今天", HttpStatus.BAD_REQUEST);
        }
        return requested == null ? today : requested;
    }

    static java.time.LocalDateTime exclusiveCutoffUtc(LocalDate reviewDate) {
        return reviewDate.plusDays(1).atStartOfDay().minusHours(8);
    }

    public ReviewSnapshotView generateSnapshot(
            UUID owner,
            String strategyId,
            LocalDate reviewDate,
            String marketVersionId,
            Map<String, Long> closePriceFenByStock,
            boolean settlementPending,
            String revisionReason
    ) {
        String uid = owner.toString();
        LocalDate cutDate = resolveReviewDate(clock, reviewDate);
        var cutoffUtc = exclusiveCutoffUtc(cutDate);
        return tx.execute(status -> {
            var stratRows = db.query(
                    """
                    SELECT version_no FROM investment_strategy_version
                    WHERE user_id=? AND strategy_id=? AND effective_at<?
                    ORDER BY effective_at DESC, version_no DESC LIMIT 1 FOR UPDATE
                    """, (rs, n) -> rs.getInt(1), uid, strategyId, cutoffUtc);
            if (stratRows.isEmpty()) {
                throw new BusinessException("RESOURCE_NOT_FOUND", "该日期尚无可用的策略版本", HttpStatus.NOT_FOUND);
            }
            int strategyVersion = stratRows.get(0);
            var initCashRows = db.query("SELECT initial_cash_fen FROM simulation_account WHERE user_id=?",
                    (rs, n) -> rs.getObject(1) == null ? null : rs.getLong(1), uid);
            long initialCash = (initCashRows.isEmpty() || initCashRows.get(0) == null) ? 0L : initCashRows.get(0);

            var triggerIds = new LinkedHashSet<>(db.queryForList(
                    "SELECT signal_id FROM strategy_signal WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND trade_date<=? AND created_at<? AND status='TRIGGERED'",
                    String.class, uid, strategyId, Date.valueOf(cutDate), cutoffUtc));

            record ExecRow(String execId, String inst, String signalId, String orderId, int side, long qty, long priceFen, long feeFen) {}
            List<ExecRow> execs = db.query("""
                    SELECT e.execution_id, COALESCE(e.instrument_id, sg.instrument_id, 'UNKNOWN'), e.signal_id, e.order_id,
                           e.side, e.qty, e.price_fen, e.fee_fen
                    FROM strategy_execution e
                    LEFT JOIN strategy_signal sg ON sg.user_id=e.user_id AND sg.signal_id=e.signal_id
                    WHERE e.user_id=? AND e.strategy_id=? AND e.trade_date<=? AND e.created_at<?
                      AND NOT EXISTS (
                          SELECT 1 FROM strategy_execution c
                          WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id AND c.trade_date<=? AND c.created_at<?
                      )
                    ORDER BY e.trade_date, e.created_at, e.execution_id
                    """, (rs, n) -> new ExecRow(
                    rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getInt(5), rs.getLong(6), rs.getLong(7), rs.getLong(8)),
                    uid, strategyId, Date.valueOf(cutDate), cutoffUtc, Date.valueOf(cutDate), cutoffUtc);

            var executedSignals = new LinkedHashSet<String>();
            var orderIds = new LinkedHashSet<String>();
            var execIds = new ArrayList<String>();
            long fees = 0L;
            long realized = 0L;
            long cash = initialCash;
            int closed = 0, wins = 0;
            var heldByStock = new java.util.TreeMap<String, Long>();
            var costByStock = new java.util.TreeMap<String, Long>();

            for (ExecRow e : execs) {
                execIds.add(e.execId());
                if (e.signalId() != null && triggerIds.contains(e.signalId())) executedSignals.add(e.signalId());
                if (e.orderId() != null && !e.orderId().isBlank()) orderIds.add(e.orderId());
                fees += e.feeFen();
                long held = heldByStock.getOrDefault(e.inst(), 0L);
                long cost = costByStock.getOrDefault(e.inst(), 0L);
                if (e.side() > 0) {
                    long spend = e.qty() * e.priceFen() + e.feeFen();
                    cash -= spend;
                    heldByStock.put(e.inst(), held + e.qty());
                    costByStock.put(e.inst(), cost + spend);
                } else if (held > 0) {
                    long sold = Math.min(held, e.qty());
                    long allocated = BigDecimal.valueOf(cost).multiply(BigDecimal.valueOf(sold))
                            .divide(BigDecimal.valueOf(held), 0, RoundingMode.HALF_UP).longValueExact();
                    long proceeds = sold * e.priceFen() - e.feeFen();
                    cash += proceeds;
                    long pnl = proceeds - allocated;
                    realized += pnl;
                    closed++;
                    if (pnl > 0) wins++;
                    long rem = held - sold;
                    if (rem == 0L) {
                        heldByStock.remove(e.inst());
                        costByStock.remove(e.inst());
                    } else {
                        heldByStock.put(e.inst(), rem);
                        costByStock.put(e.inst(), Math.max(0L, cost - allocated));
                    }
                }
            }

            long floatingSum = 0L;
            boolean valuationComplete = true;
            var missingReasons = new ArrayList<String>();
            if (settlementPending) {
                missingReasons.add("当日仍有待结算委托");
            }
            for (var entry : heldByStock.entrySet()) {
                Long close = closePriceFenByStock == null ? null : closePriceFenByStock.get(entry.getKey());
                if (close == null || close <= 0L) {
                    valuationComplete = false;
                    missingReasons.add("缺少 " + entry.getKey() + " 当日有效收盘价（未按零市值计价）");
                } else {
                    floatingSum += entry.getValue() * close - costByStock.getOrDefault(entry.getKey(), 0L);
                }
            }
            Long floating = heldByStock.isEmpty() ? Long.valueOf(0L) : (valuationComplete ? Long.valueOf(floatingSum) : null);
            String state = settlementPending ? "WAITING_SETTLEMENT"
                    : (!heldByStock.isEmpty() && !valuationComplete ? (closePriceFenByStock == null || closePriceFenByStock.isEmpty() ? "WAITING_MARKET" : "PARTIAL_VALUATION")
                    : "COMPLETE");

            String execRate = triggerIds.isEmpty() ? "样本不足"
                    : BigDecimal.valueOf(executedSignals.size() * 100L)
                            .divide(BigDecimal.valueOf(triggerIds.size()), 2, RoundingMode.HALF_UP).toPlainString() + "%";
            String winRate = closed == 0 ? "样本不足"
                    : BigDecimal.valueOf(wins * 100L)
                            .divide(BigDecimal.valueOf(closed), 2, RoundingMode.HALF_UP).toPlainString() + "%";

            var summaryData = new SnapshotSummaryData(
                    triggerIds.size(), executedSignals.size(), execRate, closed, wins, winRate,
                    fees, realized, floating, cash, valuationComplete, List.copyOf(missingReasons),
                    List.copyOf(triggerIds), List.copyOf(orderIds), List.copyOf(execIds));
            String summaryJson = encode(summaryData);
            String inputHash = sha256(String.join("|",
                    uid, strategyId, String.valueOf(strategyVersion), cutDate.toString(),
                    CALC_VERSION, state, marketVersionId == null ? "" : marketVersionId, summaryJson));

            var latestRows = listSnapshots(owner, strategyId, cutDate);
            if (!latestRows.isEmpty()) {
                ReviewSnapshotView latest = latestRows.get(0);
                if (latest.inputHash().equals(inputHash) && latest.calcVersion().equals(CALC_VERSION)) {
                    return latest;
                }
            }
            int nextRev = latestRows.isEmpty() ? 1 : latestRows.get(0).revisionNo() + 1;
            String prevId = latestRows.isEmpty() ? null : latestRows.get(0).snapshotId();
            String snapId = UUID.randomUUID().toString();
            Instant now = clock.instant();
            String reason = revisionReason != null && !revisionReason.isBlank()
                    ? trim(revisionReason, 160)
                    : (nextRev == 1 ? "首次生成每日复盘快照" : "输入数据或费用变化，生成新修订版");
            try {
                db.update("""
                        INSERT INTO strategy_daily_review_snapshot(
                            snapshot_id, user_id, ledger_scope, strategy_id, strategy_version, review_date,
                            revision_no, previous_snapshot_id, revision_reason, state, calc_version,
                            input_hash, market_version_id, summary_json, created_at
                        ) VALUES (?,?,'SIM',?,?,?,?,?,?,?,?,?,?,?,?)
                        """, snapId, uid, strategyId, strategyVersion, Date.valueOf(cutDate),
                        nextRev, prevId, reason, state, CALC_VERSION, inputHash, marketVersionId, summaryJson, Timestamp.from(now));
            } catch (DuplicateKeyException race) {
                return listSnapshots(owner, strategyId, cutDate).get(0);
            }
            return getSnapshot(owner, snapId);
        });
    }

    public List<ReviewSnapshotView> listSnapshots(UUID owner, String strategyId, LocalDate reviewDate) {
        var sql = new StringBuilder("""
                SELECT snapshot_id, strategy_id, strategy_version, review_date, revision_no,
                       previous_snapshot_id, revision_reason, state, calc_version, input_hash,
                       market_version_id, summary_json, created_at
                FROM strategy_daily_review_snapshot
                WHERE user_id=? AND ledger_scope='SIM'
                """);
        var args = new ArrayList<Object>();
        args.add(owner.toString());
        if (strategyId != null && !strategyId.isBlank()) {
            sql.append(" AND strategy_id=?");
            args.add(strategyId.trim());
        }
        if (reviewDate != null) {
            sql.append(" AND review_date=?");
            args.add(Date.valueOf(reviewDate));
        }
        sql.append(" ORDER BY review_date DESC, revision_no DESC LIMIT 50");
        var rows = db.query(sql.toString(), (rs, n) -> mapRawSnapshot(rs), args.toArray());
        var latestByKey = new HashMap<String, Integer>();
        for (var r : rows) {
            String key = r.strategyId() + "|" + r.reviewDate();
            latestByKey.merge(key, r.revisionNo(), Math::max);
        }
        return rows.stream().map(r -> {
            int latestRev = latestByKey.getOrDefault(r.strategyId() + "|" + r.reviewDate(), r.revisionNo());
            return new ReviewSnapshotView(r.snapshotId(), r.strategyId(), r.strategyVersion(), r.reviewDate(),
                    r.revisionNo(), r.previousSnapshotId(), r.revisionReason(), r.state(), r.calcVersion(),
                    r.inputHash(), r.marketVersionId(), r.summary(), r.revisionNo() < latestRev, latestRev, r.createdAt());
        }).toList();
    }

    public ReviewSnapshotView getSnapshot(UUID owner, String snapshotId) {
        var rows = db.query("""
                SELECT snapshot_id, strategy_id, strategy_version, review_date, revision_no,
                       previous_snapshot_id, revision_reason, state, calc_version, input_hash,
                       market_version_id, summary_json, created_at
                FROM strategy_daily_review_snapshot
                WHERE user_id=? AND snapshot_id=?
                """, (rs, n) -> mapRawSnapshot(rs), owner.toString(), snapshotId);
        if (rows.isEmpty()) {
            throw new BusinessException("RESOURCE_NOT_FOUND", "复盘快照不存在或无权访问", HttpStatus.NOT_FOUND);
        }
        var r = rows.get(0);
        Integer latest = db.queryForObject("""
                SELECT MAX(revision_no) FROM strategy_daily_review_snapshot
                WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND review_date=?
                """, Integer.class, owner.toString(), r.strategyId(), Date.valueOf(r.reviewDate()));
        int latestRev = latest == null ? r.revisionNo() : latest;
        return new ReviewSnapshotView(r.snapshotId(), r.strategyId(), r.strategyVersion(), r.reviewDate(),
                r.revisionNo(), r.previousSnapshotId(), r.revisionReason(), r.state(), r.calcVersion(),
                r.inputHash(), r.marketVersionId(), r.summary(), r.revisionNo() < latestRev, latestRev, r.createdAt());
    }

    /** G05: Build/generate AI explanation strictly bound to a single immutable snapshot_id + revision_no. */
    public BoundExplanationView explainSnapshot(
            UUID owner, String snapshotId, Integer expectedRevisionNo, boolean consent, String idempotencyKey) {
        ReviewSnapshotView snap = getSnapshot(owner, snapshotId);
        if (expectedRevisionNo != null && snap.revisionNo() != expectedRevisionNo) {
            throw new BusinessException("REVISION_CONFLICT",
                    "所选复盘快照修订号不匹配（请求 v" + expectedRevisionNo + "，实际为 v" + snap.revisionNo() + "），已阻止串版解释",
                    HttpStatus.CONFLICT);
        }
        SnapshotSummaryData s = snap.summary();
        String pnl = BigDecimal.valueOf(s.realizedPnlFen(), 2).toPlainString();
        String fees = BigDecimal.valueOf(s.totalFeesFen(), 2).toPlainString();
        String floating = s.floatingPnlFen() == null ? "缺价未估" : BigDecimal.valueOf(s.floatingPnlFen(), 2).toPlainString() + " 元";
        String stateText = snapshotStateLabel(snap.state());
        String summary = String.format("复盘截止 %s（第 %d 版 · %s）：触发 %d 次，成交 %d 条，已平仓 %d 笔（胜率 %s），已实现净盈亏 %s 元，浮动盈亏 %s，费用 %s 元",
                snap.reviewDate(), snap.revisionNo(), stateText, s.triggerCount(), s.executedSignalCount(),
                s.closedTrades(), s.winRatePct(), pnl, floating, fees);
        if (s.closedTrades() == 0) {
            summary += "；当前尚无已平仓样本，禁止给出盈利结论";
        }
        if (!s.missingReasons().isEmpty()) {
            summary += "；缺口：" + String.join("、", s.missingReasons());
        }

        if (!consent) {
            return new BoundExplanationView(null, snap.snapshotId(), snap.revisionNo(), null, PROMPT_VERSION,
                    "AWAITING_CONSENT", summary, List.of(),
                    "请先核对上方固定快照事实摘要，再点击确认按钮发起 AI 解读；未确认前不向外发送数据。",
                    snap.hasNewerRevision(), snap.latestRevisionNo(), clock.instant());
        }
        String idemKey = (idempotencyKey == null || idempotencyKey.isBlank())
                ? "snap:" + snap.snapshotId() + ":v" + snap.revisionNo()
                : trim(idempotencyKey, 128);
        var existing = db.query("""
                SELECT explanation_id, snapshot_id, revision_no, model_version, prompt_version, status,
                       fact_summary, paragraphs_json, message, created_at
                FROM strategy_ai_explanation WHERE user_id=? AND idempotency_key=?
                """, (rs, n) -> new BoundExplanationView(
                rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7),
                decode(rs.getString(8), new TypeReference<List<StrategyPredictionClient.ExplainParagraph>>() {}),
                rs.getString(9), snap.hasNewerRevision(), snap.latestRevisionNo(),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant()),
                owner.toString(), idemKey);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        var facts = new LinkedHashMap<String, String>();
        facts.put("TARGET", "复盘快照（" + snap.reviewDate() + " 第 " + snap.revisionNo() + " 版）");
        facts.put("TRADE_DATE", snap.reviewDate().toString());
        facts.put("STATUS", stateText + "（第 " + snap.revisionNo() + " 版）");
        facts.put("SUMMARY", trim(summary.replaceAll("。+$", ""), 280));
        facts.put("LIMIT", s.closedTrades() == 0
                ? "当前快照无已平仓交易，禁止得出盈利结论；仅解释固定快照事实"
                : "严格绑定所选历史复盘快照，不引用最新实时账户数据");

        String expStatus = "NOT_CONFIGURED";
        String modelVer = null;
        List<StrategyPredictionClient.ExplainParagraph> paras = List.of();
        String msg = "当前环境未配置外部 AI 模型（MaaS），请直接参考上方固定快照事实摘要。";
        if (predictionClient != null && !internalToken.isBlank()) {
            try {
                var resp = predictionClient.generateExplanation(
                        new StrategyPredictionClient.ExplainRequest(true, "REVIEW_SNAPSHOT", snap.snapshotId(), facts),
                        internalToken);
                if (resp != null && "OK".equals(resp.code()) && resp.data() != null) {
                    expStatus = resp.data().status();
                    modelVer = resp.data().model();
                    paras = resp.data().paragraphs() == null ? List.of() : resp.data().paragraphs();
                    msg = resp.data().message();
                } else {
                    expStatus = "UNAVAILABLE";
                    msg = "AI 解释暂不可用，已保留固定快照事实摘要。";
                }
            } catch (RuntimeException err) {
                expStatus = "UNAVAILABLE";
                msg = "AI 服务暂不可用，已保留固定快照事实摘要。";
            }
        }
        String expId = UUID.randomUUID().toString();
        Instant now = clock.instant();
        try {
            db.update("""
                    INSERT INTO strategy_ai_explanation(
                        explanation_id, user_id, snapshot_id, revision_no, idempotency_key,
                        model_version, prompt_version, status, fact_summary, paragraphs_json, message, created_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """, expId, owner.toString(), snap.snapshotId(), snap.revisionNo(), idemKey,
                    modelVer, PROMPT_VERSION, expStatus, trim(summary, 1000), encode(paras), trim(msg, 300), Timestamp.from(now));
        } catch (DuplicateKeyException ignored) {}
        return new BoundExplanationView(expId, snap.snapshotId(), snap.revisionNo(), modelVer, PROMPT_VERSION,
                expStatus, summary, paras, msg, snap.hasNewerRevision(), snap.latestRevisionNo(), now);
    }

    public List<BoundExplanationView> listExplanations(UUID owner, String snapshotId) {
        ReviewSnapshotView snap = getSnapshot(owner, snapshotId);
        return db.query("""
                SELECT explanation_id, snapshot_id, revision_no, model_version, prompt_version, status,
                       fact_summary, paragraphs_json, message, created_at
                FROM strategy_ai_explanation
                WHERE user_id=? AND snapshot_id=?
                ORDER BY created_at DESC LIMIT 20
                """, (rs, n) -> new BoundExplanationView(
                rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7),
                decode(rs.getString(8), new TypeReference<List<StrategyPredictionClient.ExplainParagraph>>() {}),
                rs.getString(9), snap.hasNewerRevision(), snap.latestRevisionNo(),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant()),
                owner.toString(), snap.snapshotId());
    }

    private ReviewSnapshotView mapRawSnapshot(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ReviewSnapshotView(
                rs.getString(1), rs.getString(2), rs.getInt(3), rs.getObject(4, LocalDate.class),
                rs.getInt(5), rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getString(9), rs.getString(10), rs.getString(11),
                decode(rs.getString(12), new TypeReference<SnapshotSummaryData>() {}),
                false, rs.getInt(5),
                rs.getTimestamp(13) == null ? null : rs.getTimestamp(13).toInstant());
    }

    private String encode(Object v) {
        try { return json.writeValueAsString(v); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private <T> T decode(String raw, TypeReference<T> t) {
        try { return json.readValue(raw, t); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String snapshotStateLabel(String state) {
        if (state == null) return "未知状态";
        return switch (state) {
            case "COMPLETE" -> "完整";
            case "WAITING_SETTLEMENT" -> "待结算";
            case "WAITING_MARKET" -> "待收盘行情";
            case "PARTIAL_VALUATION" -> "部分估值";
            default -> state;
        };
    }

    private static String trim(String v, int max) {
        if (v == null) return "";
        String t = v.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
