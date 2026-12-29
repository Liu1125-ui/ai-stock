package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import com.aistock.user.watchlist.IndustryClient;
import com.aistock.user.watchlist.MarketCalendarClient;
import com.aistock.user.watchlist.MomentumSignalsClient;
import com.aistock.user.watchlist.PersonalStorage;
import com.aistock.user.watchlist.SimulationOrderFee;
import com.aistock.user.watchlist.WatchlistRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 策略收盘后全量检查引擎（04—22、25—27、32）：
 * - 接入精确前一日指标与不含当日高低价（StrategySnapshotClient）
 * - 接入交易日历计算持有交易日、建仓间隔与定投节假日顺延（MarketCalendarClient）
 * - 接入最新五日预测与核验汇总（StrategyPredictionClient）
 * - 执行分批建仓、网格多档汇总、定投顺延、分批止盈防重、移动止盈峰值持久化、时间退出与逻辑复核提醒
 * - 接入真实模拟资金/冻结/持仓/行业集中度风控与跨策略冲突升级
 * - 幂等写入 strategy_signal 后真实投递站内通知与邮件（尊重免打扰与通知频率）
 */
@Service
public class StrategyEvaluationService {
    private static final Logger log = LoggerFactory.getLogger(StrategyEvaluationService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate db;
    private final StrategyService strategies;
    private final PersonalStorage storage;
    private final WatchlistRepository watchlist;
    private final StrategySnapshotClient snapshotClient;
    private final MomentumSignalsClient marketSignals;
    private final MarketCalendarClient calendarClient;
    private final StrategyPredictionClient predictionClient;
    private final IndustryClient industryClient;
    private final StrategyNoticeClient noticeClient;
    private final ObjectMapper json;
    private final Clock clock;
    private final String internalToken;

    private record Prefs(boolean inApp, boolean email, boolean quietEnabled, int quietStart, int quietEnd, String frequency) {}
    private record PlanState(long filledCostFen, long reservedFen, long initialHoldQty, Set<String> executedLevels,
                             Long peakCloseFen, LocalDate firstFillDate) {}
    private record RuntimeState(Long peakCloseFen, LocalDate peakDate, LocalDate lastSignalDate, LocalDate lastBuyDate,
                                LocalDate lastSellDate, String predVerifiedNotifiedId, LocalDate nextReviewDate) {}
    private record UserEvalResult(int eligibleStrategies, int checkedPairs, int triggered, int pendingData, String skipReason) {}
    private static final class Candidate {
        final String userId;
        final StrategySummary strategy;
        final String instrumentId;
        final LocalDate barDate;
        String direction;
        String tierKey;
        String status;
        long suggestedQty;
        Long refPriceFen;
        final String dataVersionId;
        final Map<String, Object> evidence;
        final List<String> orderedReasons;
        final Long updatedPeakClose;
        final LocalDate updatedPeakDate;
        final String predVerifiedIdToRecord;
        final boolean hasBuySignal;
        final boolean hasSellSignal;
        final long heldQty;

        Candidate(String userId, StrategySummary strategy, String instrumentId, LocalDate barDate,
                  String direction, String tierKey, String status, long suggestedQty, Long refPriceFen,
                  String dataVersionId, Map<String, Object> evidence, List<String> orderedReasons,
                  Long updatedPeakClose, LocalDate updatedPeakDate, String predVerifiedIdToRecord,
                  boolean hasBuySignal, boolean hasSellSignal, long heldQty) {
            this.userId = userId;
            this.strategy = strategy;
            this.instrumentId = instrumentId;
            this.barDate = barDate;
            this.direction = direction;
            this.tierKey = tierKey;
            this.status = status;
            this.suggestedQty = suggestedQty;
            this.refPriceFen = refPriceFen;
            this.dataVersionId = dataVersionId;
            this.evidence = evidence;
            this.orderedReasons = new ArrayList<>(orderedReasons);
            this.updatedPeakClose = updatedPeakClose;
            this.updatedPeakDate = updatedPeakDate;
            this.predVerifiedIdToRecord = predVerifiedIdToRecord;
            this.hasBuySignal = hasBuySignal;
            this.hasSellSignal = hasSellSignal;
            this.heldQty = heldQty;
        }
    }

    @Autowired
    public StrategyEvaluationService(
            JdbcTemplate db,
            StrategyService strategies,
            PersonalStorage storage,
            WatchlistRepository watchlist,
            StrategySnapshotClient snapshotClient,
            MomentumSignalsClient marketSignals,
            MarketCalendarClient calendarClient,
            StrategyPredictionClient predictionClient,
            IndustryClient industryClient,
            StrategyNoticeClient noticeClient,
            ObjectMapper json,
            Clock clock,
            @Value("${aistock.internal.token:}") String internalToken) {
        this.db = db;
        this.strategies = strategies;
        this.storage = storage;
        this.watchlist = watchlist;
        this.snapshotClient = snapshotClient;
        this.marketSignals = marketSignals;
        this.calendarClient = calendarClient;
        this.predictionClient = predictionClient;
        this.industryClient = industryClient;
        this.noticeClient = noticeClient;
        this.json = json;
        this.clock = clock;
        this.internalToken = internalToken == null ? "" : internalToken;
    }

    public EvalBatchView runBatch(String triggerSource, LocalDate requestedDate, UUID onlyUserId) {
        Instant started = clock.instant();
        String source = triggerSource == null ? "SCHEDULED" : triggerSource;
        LocalDate tradeDate = requestedDate == null ? LocalDate.ofInstant(started, SHANGHAI) : requestedDate;
        DayOfWeek dow = tradeDate.getDayOfWeek();
        // Scheduled post-close job skips weekends; manual evaluation falls back to latest published bar date.
        if (!"USER_MANUAL".equals(source) && (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY)) {
            return recordSkippedBatch(source, tradeDate, "周末休市，跳过重复生成策略信号", started, "DONE", onlyUserId);
        }
        // E03: Prevent concurrent duplicate batches when an unexpired RUNNING lock exists for the same trade date.
        Integer activeLocks = db.queryForObject("""
                SELECT COUNT(*) FROM strategy_eval_batch
                WHERE trade_date=? AND state='RUNNING' AND locked_until IS NOT NULL AND locked_until > ?
                """, Integer.class, Date.valueOf(tradeDate), LocalDateTime.ofInstant(started, ZoneOffset.UTC));
        if (activeLocks != null && activeLocks > 0) {
            return recordSkippedBatch(source, tradeDate, "已有同日策略检查批次正在运行，跳过重复发起", started, "DONE", onlyUserId);
        }
        String batchId = UUID.randomUUID().toString();
        LocalDateTime startTs = LocalDateTime.ofInstant(started, ZoneOffset.UTC);
        String ownerStr = onlyUserId == null ? null : onlyUserId.toString();
        db.update("""
                INSERT INTO strategy_eval_batch(
                    batch_id, trigger_source, owner_user_id, trade_date, state, locked_until,
                    eligible_count, eligible_recorded, eligible_strategy_count, failure_unit, metrics_version, started_at
                ) VALUES (?,?,?,?,?,?,0,1,0,'USER','batch-v2',?)
                """, batchId, source, ownerStr, Date.valueOf(tradeDate), "RUNNING", startTs.plusMinutes(10), startTs);

        int eligible = 0, checked = 0, triggered = 0, pendingData = 0, failed = 0;
        String errorSummary = null;
        String batchSkipReason = null;
        try {
            List<String> users = onlyUserId != null
                    ? List.of(onlyUserId.toString())
                    : db.queryForList("SELECT DISTINCT user_id FROM investment_strategy WHERE status='ACTIVE'", String.class);
            if (users.isEmpty()) {
                batchSkipReason = "无启用策略";
            }
            boolean strictDate = requestedDate != null && !"USER_MANUAL".equals(source);
            for (String uid : users) {
                Instant uStart = clock.instant();
                LocalDateTime uStartTs = LocalDateTime.ofInstant(uStart, ZoneOffset.UTC);
                int uEligible = 0, uChecked = 0, uTriggered = 0, uPending = 0, uFailed = 0;
                String uSkip = null, uErr = null, uFailureUnit = "STRATEGY_PAIR";
                try {
                    Integer userActiveCnt = db.queryForObject(
                            "SELECT COUNT(*) FROM investment_strategy WHERE user_id=? AND status='ACTIVE'",
                            Integer.class, uid);
                    uEligible = userActiveCnt == null ? 0 : userActiveCnt;
                    eligible += uEligible;
                    UserEvalResult res = evaluateForUser(UUID.fromString(uid), tradeDate, strictDate);
                    uChecked = res.checkedPairs();
                    uTriggered = res.triggered();
                    uPending = res.pendingData();
                    uSkip = res.skipReason();
                    if (uEligible > 0 && uChecked == 0 && (uSkip == null || "应检查但未执行".equals(uSkip))) {
                        uSkip = "应检查但未执行";
                        uErr = "符合条件策略数为 " + uEligible + "，但实际检查标的数为 0（异常）";
                        uFailed = 1;
                    }
                    checked += uChecked;
                    triggered += uTriggered;
                    pendingData += uPending;
                    if (uFailed > 0) {
                        failed++;
                        errorSummary = uErr;
                    }
                    if (onlyUserId != null && uSkip != null) {
                        batchSkipReason = uSkip;
                    }
                } catch (RuntimeException userErr) {
                    uFailed = 1;
                    uFailureUnit = "USER";
                    uErr = "用户策略评估异常（" + userErr.getClass().getSimpleName() + "）";
                    failed++;
                    errorSummary = uErr;
                    log.warn("Strategy batch evaluation skipped user due to {}", userErr.getClass().getSimpleName());
                }
                Instant uFinish = clock.instant();
                long uDuration = Math.max(0L, uFinish.toEpochMilli() - uStart.toEpochMilli());
                String uState = uFailed > 0 ? (uChecked > 0 ? "PARTIAL" : "FAILED")
                        : (uPending > 0 ? "PENDING_DATA" : "DONE");
                db.update("""
                        INSERT INTO strategy_eval_user_summary(
                            batch_id, user_id, trigger_source, trade_date, state, eligible_recorded,
                            eligible_strategy_count, checked_pair_count, triggered_count, pending_data_count,
                            failed_count, failure_unit, skip_reason, error_summary_safe, duration_ms,
                            metrics_version, started_at, finished_at
                        ) VALUES (?,?,?,?,?,1,?,?,?,?,?,?,?,?,?,'batch-v2',?,?)
                        """, batchId, uid, source, Date.valueOf(tradeDate), uState,
                        uEligible, uChecked, uTriggered, uPending, uFailed, uFailureUnit,
                        safeTrim(uSkip, 120), safeTrim(uErr, 160), uDuration,
                        uStartTs, LocalDateTime.ofInstant(uFinish, ZoneOffset.UTC));
            }
        } catch (RuntimeException fatal) {
            failed++;
            errorSummary = "批次执行异常（" + fatal.getClass().getSimpleName() + "）";
        }
        Instant finished = clock.instant();
        long durationMs = Math.max(0L, finished.toEpochMilli() - started.toEpochMilli());
        // E07: Flag anomaly if eligible strategies with inspectable targets existed yet zero pairs were checked.
        boolean zeroCheckAnomaly = eligible > 0 && checked == 0 && failed == 0
                && (batchSkipReason == null || "应检查但未执行".equals(batchSkipReason));
        if (zeroCheckAnomaly) {
            batchSkipReason = "应检查但未执行";
            errorSummary = "符合条件策略数为 " + eligible + "，但实际检查数为 0（异常）";
        }
        String finalState = (failed > 0 || zeroCheckAnomaly) ? (checked > 0 ? "PARTIAL" : "FAILED")
                : (pendingData > 0 ? "PENDING_DATA" : "DONE");
        db.update("""
                UPDATE strategy_eval_batch
                SET state=?, locked_until=NULL, eligible_count=?, eligible_recorded=1, eligible_strategy_count=?,
                    checked_count=?, triggered_count=?, pending_data_count=?, failed_count=?, duration_ms=?,
                    skip_reason=?, error_summary=?, finished_at=?
                WHERE batch_id=?
                """, finalState, eligible, eligible, checked, triggered, pendingData, failed, durationMs,
                safeTrim(batchSkipReason, 120), safeTrim(errorSummary, 160),
                LocalDateTime.ofInstant(finished, ZoneOffset.UTC), batchId);
        return new EvalBatchView(batchId, source, tradeDate, finalState, eligible, checked, triggered, pendingData, failed,
                durationMs, errorSummary, started, finished, true, eligible, batchSkipReason, "USER", "batch-v2");
    }

    /** H06 + E07: Per-user isolated batch summaries (never exposes global or unattributable legacy rows). */
    public List<EvalBatchView> listBatchesForUser(UUID userId, int limit) {
        if (userId == null) return List.of();
        int cap = Math.max(1, Math.min(limit, 50));
        return db.query("""
                SELECT batch_id, trigger_source, trade_date, state, eligible_recorded, eligible_strategy_count,
                       checked_pair_count, triggered_count, pending_data_count, failed_count, duration_ms,
                       skip_reason, error_summary_safe, failure_unit, metrics_version, started_at, finished_at
                FROM strategy_eval_user_summary
                WHERE user_id=?
                ORDER BY started_at DESC, batch_id DESC
                LIMIT ?
                """, (rs, n) -> {
            boolean rec = rs.getBoolean(5);
            Integer eligStrat = rs.getObject(6) == null ? null : rs.getInt(6);
            int eligCompat = eligStrat == null ? 0 : eligStrat;
            return new EvalBatchView(
                    rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                    eligCompat, rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10),
                    rs.getLong(11), rs.getString(13),
                    rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant(),
                    rs.getTimestamp(17) == null ? null : rs.getTimestamp(17).toInstant(),
                    rec, rec ? eligStrat : null, rs.getString(12), rs.getString(14), rs.getString(15));
        }, userId.toString(), cap);
    }

    /** Internal/admin-only global batch listing preserving legacy unknown eligible flags. */
    public List<EvalBatchView> listRecentBatches(int limit) {
        int cap = Math.max(1, Math.min(limit, 50));
        return db.query("""
                SELECT batch_id, trigger_source, trade_date, state, eligible_recorded, eligible_strategy_count,
                       eligible_count, checked_count, triggered_count, pending_data_count, failed_count,
                       duration_ms, skip_reason, error_summary, failure_unit, metrics_version, started_at, finished_at
                FROM strategy_eval_batch ORDER BY started_at DESC LIMIT ?
                """, (rs, n) -> {
            boolean rec = rs.getBoolean(5);
            Integer eligStrat = rs.getObject(6) == null ? null : rs.getInt(6);
            int eligLegacy = rs.getInt(7);
            return new EvalBatchView(
                    rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                    rec && eligStrat != null ? eligStrat : eligLegacy,
                    rs.getInt(8), rs.getInt(9), rs.getInt(10), rs.getInt(11), rs.getLong(12), rs.getString(14),
                    rs.getTimestamp(17) == null ? null : rs.getTimestamp(17).toInstant(),
                    rs.getTimestamp(18) == null ? null : rs.getTimestamp(18).toInstant(),
                    rec, rec ? eligStrat : null, rs.getString(13), rs.getString(15), rs.getString(16));
        }, cap);
    }

    private UserEvalResult evaluateForUser(UUID userId, LocalDate tradeDate, boolean strictDate) {
        List<StrategySummary> active = strategies.listStrategies(userId).stream()
                .filter(s -> "ACTIVE".equals(s.status())).toList();
        if (active.isEmpty()) return new UserEvalResult(0, 0, 0, 0, "无启用策略");

        // 1. Load simulated account cash, ledger trades, and open orders.
        String uid = userId.toString();
        Long initialCash = storage.initialCash(uid);
        var ledger = new ArrayList<>(storage.tradeRows(uid));
        // Chronological order so backdated manual trades replay accurately.
        ledger.sort((a, b) -> {
            int cmp = a.date().compareTo(b.date());
            return cmp != 0 ? cmp : Integer.compare(a.seq(), b.seq());
        });
        var reservedSellMap = storage.reservedForSale(userId);
        var qtyMap = new LinkedHashMap<String, Long>();
        var costFenMap = new LinkedHashMap<String, BigDecimal>();
        long cashBalanceFen = initialCash == null ? 0L : initialCash;
        long todayBoughtFen = 0L;
        int todayTradeCount = 0;
        for (var t : ledger) {
            if (t.voided() || t.date().isAfter(tradeDate)) continue;
            cashBalanceFen -= (long) t.qty() * t.price() + t.fee();
            if (t.date().equals(tradeDate)) {
                todayTradeCount++;
                if (t.qty() > 0) todayBoughtFen += (long) t.qty() * t.price() + t.fee();
            }
            long held = qtyMap.getOrDefault(t.id(), 0L);
            BigDecimal cost = costFenMap.getOrDefault(t.id(), BigDecimal.ZERO);
            if (t.qty() > 0) {
                held += t.qty();
                cost = cost.add(BigDecimal.valueOf((long) t.qty() * t.price() + t.fee()));
            } else if (t.qty() < 0 && held > 0) {
                long sold = Math.min(held, -((long) t.qty()));
                BigDecimal avg = cost.divide(BigDecimal.valueOf(held), 8, RoundingMode.HALF_UP);
                held -= sold;
                cost = held == 0 ? BigDecimal.ZERO : cost.subtract(avg.multiply(BigDecimal.valueOf(sold)));
            }
            if (held > 0) {
                qtyMap.put(t.id(), held);
                costFenMap.put(t.id(), cost);
            } else {
                qtyMap.remove(t.id());
                costFenMap.remove(t.id());
            }
        }
        Long frozenBuyRow = db.queryForObject("""
                SELECT COALESCE(SUM(reserve_cash_fen), 0)
                FROM simulation_order WHERE user_id=? AND side=1 AND status IN ('PENDING','NEEDS_REVIEW')
                """, Long.class, uid);
        long frozenBuyCashFen = frozenBuyRow == null ? 0L : Math.max(0L, frozenBuyRow);
        Integer openOrderToday = db.queryForObject("""
                SELECT COUNT(*) FROM simulation_order
                WHERE user_id=? AND submitted_date=? AND status IN ('PENDING','NEEDS_REVIEW')
                """, Integer.class, uid, Date.valueOf(tradeDate));
        todayTradeCount += openOrderToday == null ? 0 : openOrderToday;
        int consecutiveLosses = countTrailingClosedLosses(ledger, tradeDate);

        // 2. Gather ALL target stocks + ALL currently held stocks (for full valuation & concentration check).
        Set<String> allIds = new LinkedHashSet<>(qtyMap.keySet().stream()
                .filter(id -> id.matches("(SH|SZ)[0-9]{6}")).toList());
        Map<String, List<String>> resolvedTargets = new LinkedHashMap<>();
        for (StrategySummary s : active) {
            List<String> ids = switch (s.scopeType()) {
                case "WATCHLIST" -> watchlist.list(userId, 1, 100).items().stream()
                        .map(w -> w.instrumentId()).filter(id -> id.matches("(SH|SZ)[0-9]{6}")).toList();
                case "SIM_HOLDINGS" -> qtyMap.keySet().stream()
                        .filter(id -> id.matches("(SH|SZ)[0-9]{6}")).toList();
                default -> s.targetIds();
            };
            resolvedTargets.put(s.strategyId(), ids);
            allIds.addAll(ids);
        }
        if (allIds.isEmpty()) return new UserEvalResult(active.size(), 0, 0, 0, "策略范围内无股票");

        // 3. Load exact historical indicator snapshots, industry mapping, segmented verified calendar, and latest predictions.
        Map<String, MarketBarSnapshot> barMap = loadBarSnapshots(allIds, tradeDate, strictDate);
        String[] industryDateRef = {null};
        Map<String, String> industryMap = loadIndustries(allIds, industryDateRef);
        var enrichedBars = new LinkedHashMap<String, MarketBarSnapshot>();
        for (var e : barMap.entrySet()) {
            MarketBarSnapshot b = e.getValue();
            if (b != null) {
                enrichedBars.put(e.getKey(), new MarketBarSnapshot(
                        b.instrumentId(), b.tradeDate(), b.dataVersionId(), b.suspended(), b.staleDate(),
                        b.abnormalJump(), b.closeFen(), b.prevCloseFen(), b.ma5(), b.prevMa5(), b.ma20(), b.prevMa20(),
                        b.dif(), b.prevDif(), b.dea(), b.prevDea(), b.rsi14(), b.prevRsi14(),
                        b.volRatio5v20(), b.drawdown20Pct(), b.highClose20ExclTodayFen(), b.lowClose20ExclTodayFen(),
                        b.consecutiveDownDays(), b.ret1dPct(), industryMap.get(e.getKey()), industryDateRef[0]));
            }
        }
        // C03 + D06: Compute earliest required date across ALL active DCA start dates, first fills, last buys, and last signals (never truncated to 200 days!).
        LocalDate earliestNeeded = tradeDate.minusDays(30);
        var planCache = new HashMap<String, PlanState>();
        var rtCache = new HashMap<String, RuntimeState>();
        for (StrategySummary s : active) {
            if (s.entryPlan() != null && "DCA".equals(s.entryPlan().planKind()) && s.entryPlan().dca() != null
                    && s.entryPlan().dca().startDate() != null && s.entryPlan().dca().startDate().isBefore(earliestNeeded)) {
                earliestNeeded = s.entryPlan().dca().startDate();
            }
            for (String id : resolvedTargets.getOrDefault(s.strategyId(), List.of())) {
                String k = s.strategyId() + "|" + id;
                PlanState p = loadPlanState(uid, s.strategyId(), id);
                RuntimeState r = loadRuntimeState(uid, s.strategyId(), id);
                planCache.put(k, p);
                rtCache.put(k, r);
                if (p.firstFillDate() != null && p.firstFillDate().isBefore(earliestNeeded)) earliestNeeded = p.firstFillDate();
                if (r.lastBuyDate() != null && r.lastBuyDate().isBefore(earliestNeeded)) earliestNeeded = r.lastBuyDate();
                if (r.lastSignalDate() != null && r.lastSignalDate().isBefore(earliestNeeded)) earliestNeeded = r.lastSignalDate();
            }
        }
        if (earliestNeeded.isAfter(tradeDate)) earliestNeeded = tradeDate;
        StrategyTradingCalendar.Coverage calendar = StrategyTradingCalendar.fetch(calendarClient, internalToken, earliestNeeded, tradeDate);
        Map<String, PredictionSnapshot> predMap = loadLatestPredictions(uid, allIds, tradeDate);

        // 4. Build account exposure & valuation snapshot (never zero-value missing holdings!).
        boolean valuationComplete = initialCash != null;
        long totalHoldingsValueFen = 0L;
        var stockExposureFen = new LinkedHashMap<String, Long>();
        var industryExposureFen = new LinkedHashMap<String, Long>();
        for (var entry : qtyMap.entrySet()) {
            String code = entry.getKey();
            long q = entry.getValue();
            MarketBarSnapshot bar = enrichedBars.get(code);
            if (bar == null || bar.closeFen() <= 0) {
                valuationComplete = false;
                continue;
            }
            long mv = q * bar.closeFen();
            totalHoldingsValueFen += mv;
            stockExposureFen.merge(code, mv, Long::sum);
            String ind = industryMap.getOrDefault(code, "UNCLASSIFIED");
            if (!"UNCLASSIFIED".equals(ind)) industryExposureFen.merge(ind, mv, Long::sum);
        }
        // Include open buy orders in single-stock exposure to prevent concurrent double-counting.
        db.query("""
                SELECT instrument_id, SUM(reserve_cash_fen)
                FROM simulation_order WHERE user_id=? AND side=1 AND status IN ('PENDING','NEEDS_REVIEW')
                GROUP BY instrument_id
                """, rs -> {
            String code = rs.getString(1);
            long amt = rs.getLong(2);
            stockExposureFen.merge(code, amt, Long::sum);
            String ind = industryMap.getOrDefault(code, "UNCLASSIFIED");
            if (!"UNCLASSIFIED".equals(ind)) industryExposureFen.merge(ind, amt, Long::sum);
        }, uid);
        long availableCashFen = initialCash == null ? 0L : Math.max(0L, cashBalanceFen - frozenBuyCashFen);

        Prefs prefs = loadPrefs(uid);
        boolean quietNow = isQuietHours(prefs);
        int checked = 0, pendingData = 0;
        var candidates = new ArrayList<Candidate>();

        // 5. Evaluate every active (strategy, instrument) pair.
        for (StrategySummary s : active) {
            List<String> targets = resolvedTargets.getOrDefault(s.strategyId(), List.of());
            for (String id : targets) {
                checked++;
                MarketBarSnapshot bar = enrichedBars.get(id);
                LocalDate effectiveDate = (bar != null && bar.tradeDate() != null) ? bar.tradeDate() : tradeDate;
                PredictionSnapshot pred = predMap.get(id);
                String cacheKey = s.strategyId() + "|" + id;
                PlanState plan = planCache.getOrDefault(cacheKey, new PlanState(0L, 0L, 0L, Set.of(), null, null));
                RuntimeState rt = rtCache.getOrDefault(cacheKey, new RuntimeState(null, null, null, null, null, null, null));
                int consecutiveAddOns = countConsecutiveAddOns(ledger, id, effectiveDate);
                var condEval = StrategyConditionEvaluator.evaluate(s.conditionTree(), bar, pred);

                long heldQty = qtyMap.getOrDefault(id, 0L);
                long avgCostFen = heldQty > 0
                        ? costFenMap.getOrDefault(id, BigDecimal.ZERO)
                                .divide(BigDecimal.valueOf(heldQty), 0, RoundingMode.HALF_UP).longValueExact()
                        : 0L;
                long availableSell = StrategyAvailability.sellable(ledger, id, effectiveDate, reservedSellMap.getOrDefault(id, 0L));
                long initialHoldQty = plan.initialHoldQty() > 0 ? plan.initialHoldQty() : heldQty;
                // D06: Verified continuous calendar trading day counts (First fill day = Day 0; unknown stays empty, never 0!).
                OptionalInt holdingDaysOpt = (plan.firstFillDate() == null)
                        ? OptionalInt.empty() : calendar.countTradingDaysAfter(plan.firstFillDate(), effectiveDate);
                OptionalInt lastFillDaysOpt = (rt.lastBuyDate() == null)
                        ? OptionalInt.empty() : calendar.countTradingDaysAfter(rt.lastBuyDate(), effectiveDate);
                OptionalInt lastSigDaysOpt = (rt.lastSignalDate() == null)
                        ? OptionalInt.empty() : calendar.countTradingDaysAfter(rt.lastSignalDate(), effectiveDate);
                boolean holdingDaysUnknown = heldQty > 0 && holdingDaysOpt.isEmpty();
                int holdingTradingDays = holdingDaysOpt.orElse(-1);
                int daysSinceLastFill = lastFillDaysOpt.orElse(-1);
                int daysSinceLastSignal = lastSigDaysOpt.orElse(-1);
                boolean predAlreadyNotified = pred != null && pred.predictionId() != null
                        && pred.predictionId().equals(rt.predVerifiedNotifiedId());

                var exitEval = StrategyExitEngine.evaluate(
                        s.exitPlan(), bar, heldQty, availableSell, avgCostFen, initialHoldQty,
                        rt.peakCloseFen() != null ? rt.peakCloseFen() : plan.peakCloseFen(),
                        rt.peakDate(), plan.executedLevels(), holdingTradingDays, pred, predAlreadyNotified);
                boolean exitTimeUnknown = holdingDaysUnknown && s.exitPlan().maxHoldTradingDays() != null;

                // Check entry plan sizing, calendar coverage (C03), hybrid side budget (C06) & schedule.
                long proposedBuyQty = 0L;
                long proposedBuyFen = 0L;
                String buyTierKey = "DEFAULT";
                String buyBudgetSide = null;
                StrategyHybridBudget.HybridBudgetSnapshot hybridSnapshot = null;
                boolean calendarPending = false;
                boolean hybridPending = false;
                List<LocalDate> dcaPlannedDates = List.of();
                LocalDate dcaConfirmedDate = null;
                var entryNotes = new ArrayList<String>();
                if (exitTimeUnknown) {
                    entryNotes.add(plan.firstFillDate() == null
                            ? "持仓缺少首次成交日记录，时间退出待核对（未按 0 日处理）"
                            : "持有期交易日历存在缺口，时间退出待确认（未按 0 日处理）");
                }
                boolean entryPlanAllowsBuy = true;
                boolean buyCond = condEval.state() == StrategyConditionEvaluator.TriState.TRUE;
                if (buyCond && bar != null && bar.closeFen() > 0) {
                    var ep = s.entryPlan();
                    if ("TRANCHE".equals(ep.planKind()) && ep.tranche() != null) {
                        int completed = countCompletedTranches(uid, s.strategyId(), id);
                        if (completed > 0 && lastFillDaysOpt.isEmpty() && ep.tranche().minIntervalDays() > 0) {
                            entryPlanAllowsBuy = false;
                            calendarPending = true;
                            entryNotes.add("距上次成交的交易日历存在缺口，暂不放行分批买入");
                        } else {
                            var te = StrategyEntryEngine.evaluateTranche(ep.tranche(), plan.filledCostFen(), plan.reservedFen(),
                                    completed, daysSinceLastFill, effectiveDate, bar.closeFen(), id);
                            entryPlanAllowsBuy = te.eligible();
                            proposedBuyQty = te.suggestedQty();
                            proposedBuyFen = buyCostWithFee(proposedBuyQty, bar.closeFen());
                            buyTierKey = te.nextTrancheIndex() > 0 ? "TRANCHE_" + te.nextTrancheIndex() : "TRANCHE_DONE";
                            entryNotes.add(te.reason());
                        }
                    } else if ("GRID".equals(ep.planKind()) && ep.grid() != null) {
                        var doneGrid = parseGridLevels(plan.executedLevels());
                        var ge = StrategyEntryEngine.evaluateGrid(ep.grid(), bar.closeFen(), plan.filledCostFen(), plan.reservedFen(), doneGrid);
                        entryPlanAllowsBuy = ge.triggered();
                        proposedBuyQty = StrategyEntryEngine.maxAffordableLotQty(id, ge.combinedBudgetFen(), bar.closeFen());
                        proposedBuyFen = buyCostWithFee(proposedBuyQty, bar.closeFen());
                        buyTierKey = ge.tierKey();
                        entryNotes.add(ge.reason());
                    } else if ("DCA".equals(ep.planKind()) && ep.dca() != null) {
                        var dcaEval = StrategyEntryEngine.evaluateDcaWithCalendar(ep.dca(), calendar, effectiveDate);
                        dcaPlannedDates = dcaEval.plannedDates();
                        dcaConfirmedDate = dcaEval.executionDate();
                        if (dcaEval.status() == StrategyEntryEngine.DcaDayStatus.PENDING_CALENDAR) {
                            entryPlanAllowsBuy = false;
                            calendarPending = true;
                            entryNotes.add(dcaEval.reason());
                        } else if (dcaEval.status() != StrategyEntryEngine.DcaDayStatus.EXECUTE) {
                            entryPlanAllowsBuy = false;
                            entryNotes.add(dcaEval.reason());
                        } else {
                            String dcaKey = "DCA_" + effectiveDate;
                            if (plan.executedLevels().contains(dcaKey)) {
                                entryPlanAllowsBuy = false;
                                entryNotes.add("今日定投档位已执行");
                            } else {
                                // C03: Never multiply fixedValue to catch up multiple merged periods in one order.
                                long targetBudget = "QTY".equals(ep.dca().amountMode())
                                        ? buyCostWithFee(ep.dca().fixedValue(), bar.closeFen())
                                        : ep.dca().fixedValue();
                                proposedBuyQty = StrategyEntryEngine.maxAffordableLotQty(id, targetBudget, bar.closeFen());
                                proposedBuyFen = buyCostWithFee(proposedBuyQty, bar.closeFen());
                                entryPlanAllowsBuy = proposedBuyQty > 0;
                                buyTierKey = dcaKey;
                                entryNotes.add(dcaEval.reason());
                            }
                        }
                    } else if (ep.budgetFen() > 0) {
                        long remaining = Math.max(0L, ep.budgetFen() - plan.filledCostFen() - plan.reservedFen());
                        proposedBuyQty = StrategyEntryEngine.maxAffordableLotQty(id, remaining, bar.closeFen());
                        proposedBuyFen = buyCostWithFee(proposedBuyQty, bar.closeFen());
                        entryPlanAllowsBuy = proposedBuyQty > 0;
                        entryNotes.add(entryPlanAllowsBuy ? "单笔预算可用" : "单笔剩余预算不足最小申报单位");
                    }

                    // C06: Independent left/right budget enforcement for HYBRID strategies (never shifts unallocated or borrows).
                    if (entryPlanAllowsBuy && "HYBRID".equals(ep.entryBias()) && ep.leftBudgetPct() != null && ep.rightBudgetPct() != null) {
                        long effBudget = Math.max(0L, ep.budgetFen());
                        if ("TRANCHE".equals(ep.planKind()) && ep.tranche() != null && ep.tranche().budgetFen() > 0) {
                            effBudget = ep.tranche().budgetFen();
                        } else if ("GRID".equals(ep.planKind()) && ep.grid() != null && ep.grid().totalBudgetCapFen() > 0) {
                            effBudget = ep.grid().totalBudgetCapFen();
                        }
                        hybridSnapshot = loadHybridBudgetForEval(uid, s.strategyId(), effBudget, ep.leftBudgetPct(), ep.rightBudgetPct());
                        var sides = StrategyConditionEvaluator.matchedBudgetSides(s.conditionTree(), bar, pred);
                        if (sides.isEmpty()) {
                            entryPlanAllowsBuy = false;
                            hybridPending = true;
                            entryNotes.add("混合策略买入条件未标明左右侧归属，请先在策略管理中确认分配规则");
                        } else if (sides.size() == 1) {
                            buyBudgetSide = sides.iterator().next();
                            String sideErr = StrategyHybridBudget.checkSideLimit(hybridSnapshot, buyBudgetSide, proposedBuyFen);
                            if (sideErr != null) {
                                entryPlanAllowsBuy = false;
                                entryNotes.add(sideErr);
                            }
                        } else {
                            // Both LEFT and RIGHT matched simultaneously: verify each side independently without borrowing.
                            String leftErr = StrategyHybridBudget.checkSideLimit(hybridSnapshot, "LEFT", proposedBuyFen);
                            String rightErr = StrategyHybridBudget.checkSideLimit(hybridSnapshot, "RIGHT", proposedBuyFen);
                            if (leftErr == null) {
                                buyBudgetSide = "LEFT";
                                entryNotes.add("左右两侧条件同时命中，先按独立左侧额度核对（未借用右侧额度）");
                            } else if (rightErr == null) {
                                buyBudgetSide = "RIGHT";
                                entryNotes.add("左右两侧条件同时命中，左侧不足已独立按右侧额度核对（未借用左侧额度）");
                            } else {
                                entryPlanAllowsBuy = false;
                                entryNotes.add("左右两侧独立额度均不足：" + leftErr + "；" + rightErr);
                            }
                        }
                    }
                }

                // 6. Run real account risk engine (18—21). Fail closed when cooldown calendar is unknown (D06).
                var riskBlocks = new ArrayList<String>();
                var riskNotes = new ArrayList<String>();
                boolean riskBlocked = false;
                if (buyCond && entryPlanAllowsBuy && proposedBuyFen > 0) {
                    if (rt.lastSignalDate() != null && s.riskLimits().cooldownTradingDays() > 0 && lastSigDaysOpt.isEmpty()) {
                        riskBlocked = true;
                        entryPlanAllowsBuy = false;
                        calendarPending = true;
                        riskNotes.add("冷却期交易日历存在缺口，暂不放行新增仓位");
                        riskBlocks.add("冷却期日历待确认，暂不放行新增仓位");
                    } else {
                        var acct = new StrategyRiskEngine.AccountSnapshot(
                                availableCashFen, frozenBuyCashFen, totalHoldingsValueFen, valuationComplete,
                                stockExposureFen, industryExposureFen, industryDateRef[0],
                                todayBoughtFen, todayTradeCount, consecutiveAddOns,
                                null, false, consecutiveLosses);
                        var risk = StrategyRiskEngine.checkBuy(
                                s.riskLimits(), acct, id, industryMap.get(id), proposedBuyFen, daysSinceLastSignal);
                        riskBlocks.addAll(risk.blockReasons());
                        riskNotes.addAll(risk.notes());
                        if (!risk.buyAllowed()) {
                            riskBlocked = true;
                            entryPlanAllowsBuy = false;
                        }
                    }
                }

                boolean effectiveBuy = buyCond && entryPlanAllowsBuy;
                var buyReasons = new ArrayList<String>();
                buyReasons.add(condEval.summary());
                buyReasons.addAll(entryNotes);
                var conflict = StrategyRiskEngine.resolveConflict(
                        effectiveBuy, buyReasons, exitEval.triggers(), riskBlocks, availableSell);

                // Check thesis review due reminder (17): emit once per review cycle, never spam daily.
                boolean thesisDue = rt.nextReviewDate() != null && !effectiveDate.isBefore(rt.nextReviewDate())
                        && !hasActiveThesisReminder(uid, s.strategyId(), id, rt.nextReviewDate());
                String direction = switch (conflict.outcome()) {
                    case "CONFLICT" -> "CONFLICT";
                    case "SELL" -> "SELL";
                    case "BUY" -> "BUY";
                    case "REVIEW" -> "REVIEW";
                    default -> thesisDue ? "REVIEW" : "HOLD";
                };
                String tierKey = buyTierKey;
                if (("SELL".equals(direction) || "REVIEW".equals(direction)) && !exitEval.triggers().isEmpty()) {
                    tierKey = exitEval.triggers().get(0).tierKey();
                } else if ("REVIEW".equals(direction) && thesisDue) {
                    tierKey = "THESIS_DUE_" + rt.nextReviewDate();
                }
                String status;
                if ("CONFLICT".equals(conflict.outcome())) {
                    status = "CONFLICT";
                } else if ("SELL".equals(conflict.outcome()) || "BUY".equals(conflict.outcome())
                        || "REVIEW".equals(conflict.outcome()) || thesisDue) {
                    status = "TRIGGERED";
                } else if (riskBlocked && buyCond && !calendarPending) {
                    status = "RISK_LIMITED";
                } else if (calendarPending || hybridPending || exitTimeUnknown
                        || condEval.state() == StrategyConditionEvaluator.TriState.INDETERMINATE || exitEval.pendingData()) {
                    status = "PENDING_DATA";
                    pendingData++;
                } else {
                    status = "NOT_MET";
                }
                long suggestedQty = "SELL".equals(direction) ? conflict.cappedSellQty()
                        : ("BUY".equals(direction) ? proposedBuyQty : 0L);

                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("conditionSummary", condEval.summary());
                evidence.put("conditionDetails", condEval.details());
                evidence.put("entryNotes", entryNotes);
                evidence.put("riskNotes", riskNotes);
                evidence.put("restrictions", exitEval.restrictions());
                evidence.put("firstFillDate", plan.firstFillDate() == null ? null : plan.firstFillDate().toString());
                evidence.put("calendarCutoffDate", effectiveDate.toString());
                evidence.put("calendarVersionId", calendar.versionId());
                evidence.put("holdingTradingDays", holdingDaysOpt.isPresent() ? holdingDaysOpt.getAsInt() : null);
                if (!dcaPlannedDates.isEmpty()) {
                    evidence.put("dcaPlannedDates", dcaPlannedDates.stream().map(LocalDate::toString).toList());
                }
                if (dcaConfirmedDate != null) {
                    evidence.put("dcaExecutionDate", dcaConfirmedDate.toString());
                }
                if (calendarPending) {
                    evidence.put("dcaCalendarState", "PENDING_CALENDAR");
                }
                if (buyBudgetSide != null) {
                    evidence.put("budgetSide", buyBudgetSide);
                }
                if (hybridSnapshot != null) {
                    evidence.put("hybridBudget", hybridSnapshot);
                }
                evidence.put("peakCloseFen", exitEval.updatedPeakCloseFen());
                evidence.put("industry", industryMap.getOrDefault(id, "UNCLASSIFIED"));
                evidence.put("industryDate", industryDateRef[0]);
                evidence.put("valuationComplete", valuationComplete);
                if (thesisDue) evidence.put("thesisReviewDue", true);
                if (pred != null) {
                    var predEvidence = new LinkedHashMap<String, Object>();
                    predEvidence.put("predictionId", String.valueOf(pred.predictionId()));
                    predEvidence.put("originDate", String.valueOf(pred.originDate()));
                    predEvidence.put("day5ChangePct", pred.day5ChangePct() == null ? "—" : pred.day5ChangePct().toPlainString());
                    predEvidence.put("verifiedDays", pred.verifiedDays());
                    predEvidence.put("totalDays", pred.totalDays());
                    predEvidence.put("expired", pred.expired());
                    predEvidence.put("modelMae", pred.modelMae() == null ? null : pred.modelMae().toPlainString());
                    predEvidence.put("baselineMae", pred.baselineMae() == null ? null : pred.baselineMae().toPlainString());
                    predEvidence.put("modelBeatBaseline",
                            (pred.modelMae() != null && pred.baselineMae() != null)
                                    ? pred.modelMae().compareTo(pred.baselineMae()) < 0 : null);
                    predEvidence.put("priceBasis", "RAW");
                    evidence.put("prediction", predEvidence);
                }
                String predNotified = exitEval.triggers().stream()
                        .filter(t -> t.tierKey() != null && t.tierKey().startsWith("PRED_VERIFIED_"))
                        .map(t -> t.tierKey().substring("PRED_VERIFIED_".length()))
                        .findFirst().orElse(null);

                boolean hasActionSell = "SELL".equals(conflict.outcome()) || "CONFLICT".equals(conflict.outcome());
                candidates.add(new Candidate(
                        uid, s, id, effectiveDate, direction, tierKey, status, suggestedQty,
                        bar == null ? null : bar.closeFen(), bar == null ? null : bar.dataVersionId(),
                        evidence, conflict.priorityOrderedReasons(),
                        exitEval.updatedPeakCloseFen() > 0 ? exitEval.updatedPeakCloseFen() : null,
                        exitEval.updatedPeakDate(), predNotified,
                        effectiveBuy, hasActionSell, heldQty
                ));
            }
        }

        // 7. Cross-strategy conflict detection (22): same stock with BUY in one strategy and SELL in another!
        var buyStocks = new LinkedHashSet<String>();
        var sellStocks = new LinkedHashSet<String>();
        for (Candidate c : candidates) {
            if (c.hasBuySignal) buyStocks.add(c.instrumentId);
            if (c.hasSellSignal) sellStocks.add(c.instrumentId);
        }
        int triggered = 0;
        for (Candidate c : candidates) {
            if ((c.hasBuySignal || c.hasSellSignal) && buyStocks.contains(c.instrumentId) && sellStocks.contains(c.instrumentId)) {
                c.direction = "CONFLICT";
                c.status = "CONFLICT";
                c.suggestedQty = 0L;
                c.orderedReasons.add(0, "[跨策略冲突] 同日其他启用策略对该标的触发了反向买卖信号，已暂停冲突计划请人工核对");
            }
            c.evidence.put("orderedReasons", c.orderedReasons);
            if (hasExistingActionSignal(c)) {
                continue;
            }
            if ("TRIGGERED".equals(c.status) || "CONFLICT".equals(c.status)) triggered++;
            persistRuntimeState(c);
            String insertedSignalId = upsertSignal(c, prefs);
            if (insertedSignalId != null && ("TRIGGERED".equals(c.status) || "CONFLICT".equals(c.status))) {
                deliverNotice(userId, insertedSignalId, c, prefs, quietNow);
            }
        }
        String userSkip = (checked > 0 && pendingData == checked) ? "行情尚未就绪" : null;
        return new UserEvalResult(active.size(), checked, triggered, pendingData, userSkip);
    }

    private boolean hasActiveThesisReminder(String uid, String strategyId, String instrumentId, LocalDate nextReviewDate) {
        String key = "THESIS_DUE_" + nextReviewDate;
        Integer cnt = db.queryForObject("""
                SELECT COUNT(*) FROM strategy_signal
                WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND instrument_id=? AND tier_key=?
                """, Integer.class, uid, strategyId, instrumentId, key);
        return cnt != null && cnt > 0;
    }

    private boolean hasExistingActionSignal(Candidate c) {
        Integer existing = db.queryForObject("""
                SELECT COUNT(*) FROM strategy_signal
                WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND strategy_version=?
                  AND instrument_id=? AND trade_date=? AND direction=? AND tier_key=?
                  AND status IN ('TRIGGERED','CONFLICT')
                """, Integer.class, c.userId, c.strategy.strategyId(), c.strategy.currentVersion(),
                c.instrumentId, Date.valueOf(c.barDate), c.direction, c.tierKey);
        return existing != null && existing > 0;
    }

    private String upsertSignal(Candidate c, Prefs prefs) {
        String sigId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        boolean wantNotify = "TRIGGERED".equals(c.status) || "CONFLICT".equals(c.status);
        String inAppInit = (wantNotify && prefs.inApp()) ? "PENDING" : "SKIPPED";
        String emailInit = (wantNotify && prefs.email() && !"DIGEST_ONLY".equals(prefs.frequency())) ? "PENDING" : "SKIPPED";
        // E02: When late-arriving data resolves a prior PENDING_DATA row for the same (direction, tier_key), refresh it instead of leaving stale PENDING_DATA.
        if (!"PENDING_DATA".equals(c.status)) {
            int resolved = db.update("""
                    UPDATE strategy_signal
                    SET status=?, suggested_qty=?, reference_price_fen=?, evidence_json=?, data_version_id=?,
                        notify_in_app_status=?, notify_email_status=?, updated_at=?
                    WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND strategy_version=?
                      AND instrument_id=? AND trade_date=? AND direction=? AND tier_key=? AND status='PENDING_DATA'
                    """, c.status, c.suggestedQty, c.refPriceFen, encode(c.evidence), c.dataVersionId,
                    inAppInit, emailInit, now,
                    c.userId, c.strategy.strategyId(), c.strategy.currentVersion(),
                    c.instrumentId, Date.valueOf(c.barDate), c.direction, c.tierKey);
            if (resolved > 0) {
                var ids = db.queryForList("""
                        SELECT signal_id FROM strategy_signal
                        WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND strategy_version=?
                          AND instrument_id=? AND trade_date=? AND direction=? AND tier_key=?
                        LIMIT 1
                        """, String.class, c.userId, c.strategy.strategyId(), c.strategy.currentVersion(),
                        c.instrumentId, Date.valueOf(c.barDate), c.direction, c.tierKey);
                return ids.isEmpty() ? null : ids.get(0);
            }
        }
        int rows = db.update("""
                INSERT IGNORE INTO strategy_signal(
                    signal_id, user_id, ledger_scope, strategy_id, strategy_version, instrument_id,
                    trade_date, direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                    evidence_json, data_version_id, notify_in_app_status, notify_email_status, notify_email_attempts,
                    created_at, updated_at
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                sigId, c.userId, "SIM", c.strategy.strategyId(), c.strategy.currentVersion(), c.instrumentId,
                Date.valueOf(c.barDate), c.direction, c.tierKey, c.status, "UNREAD", c.suggestedQty,
                c.refPriceFen, encode(c.evidence), c.dataVersionId, inAppInit, emailInit, 0, now, now);
        return rows > 0 ? sigId : null;
    }

    private void deliverNotice(UUID userId, String signalId, Candidate c, Prefs prefs, boolean quietNow) {
        boolean inAppWanted = prefs.inApp();
        boolean emailWanted = prefs.email() && !"DIGEST_ONLY".equals(prefs.frequency());
        if (!inAppWanted && !emailWanted) return;
        String inAppRes = inAppWanted ? "FAILED" : "SKIPPED";
        String emailRes = emailWanted ? "FAILED" : "SKIPPED";
        String note = null;
        if (noticeClient != null && !internalToken.isBlank()) {
            try {
                String dirLabel = switch (c.direction) {
                    case "BUY" -> "买入条件满足";
                    case "SELL" -> "卖出条件满足";
                    case "CONFLICT" -> "买卖信号冲突";
                    case "REVIEW" -> "持有逻辑待复核";
                    default -> "策略提示";
                };
                String title = c.strategy.name() + " · " + c.instrumentId + " " + dirLabel;
                String body = c.orderedReasons.isEmpty()
                        ? String.valueOf(c.evidence.getOrDefault("conditionSummary", "请登录系统查看策略依据"))
                        : String.join("；", c.orderedReasons.stream().limit(3).toList());
                var resp = noticeClient.deliver(new StrategyNoticeClient.CreateCommand(
                        "strategy:" + signalId, userId,
                        UUID.fromString(c.strategy.strategyId()), c.strategy.currentVersion(),
                        UUID.fromString(signalId), c.instrumentId, c.barDate, c.direction, c.status,
                        title, body, inAppWanted, emailWanted, quietNow
                ), internalToken);
                if (resp != null && "OK".equals(resp.code()) && resp.data() != null) {
                    inAppRes = "SENT".equals(resp.data().inAppStatus()) ? "SENT"
                            : ("SKIPPED".equals(resp.data().inAppStatus()) ? "SKIPPED" : "FAILED");
                    String em = resp.data().emailStatus();
                    emailRes = "SENT".equals(em) ? "SENT"
                            : ("UNKNOWN".equals(em) || "DEFERRED_QUIET_HOURS".equals(em) || "SKIPPED".equals(em)) ? "SKIPPED" : "FAILED";
                    note = resp.data().emailNote();
                }
            } catch (RuntimeException err) {
                log.warn("Strategy notice delivery failed: {}", err.getClass().getSimpleName());
                note = "通知投递暂不可用";
            }
        } else {
            note = "通知服务未连接";
        }
        db.update("""
                UPDATE strategy_signal
                SET notify_in_app_status=?, notify_email_status=?, revision_reason=?, updated_at=?
                WHERE user_id=? AND signal_id=?
                """, inAppRes, emailRes, note == null ? null : (note.length() > 160 ? note.substring(0, 160) : note),
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), c.userId, signalId);
    }

    private void persistRuntimeState(Candidate c) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        boolean triggered = "TRIGGERED".equals(c.status) || "CONFLICT".equals(c.status);
        if (c.heldQty <= 0L) {
            // D03: Clear peak close & date when flat (including manual ledger exits).
            db.update("""
                    INSERT INTO strategy_runtime_state(
                        user_id, strategy_id, instrument_id, peak_close_fen, peak_date,
                        last_signal_date, pred_verified_notified_id, consecutive_losses, updated_at
                    ) VALUES (?,?,?,NULL,NULL,?,?,0,?)
                    ON DUPLICATE KEY UPDATE
                        peak_close_fen=NULL,
                        peak_date=NULL,
                        last_signal_date=COALESCE(VALUES(last_signal_date), last_signal_date),
                        pred_verified_notified_id=COALESCE(VALUES(pred_verified_notified_id), pred_verified_notified_id),
                        updated_at=VALUES(updated_at)
                    """,
                    c.userId, c.strategy.strategyId(), c.instrumentId,
                    triggered ? Date.valueOf(c.barDate) : null, c.predVerifiedIdToRecord, now);
            return;
        }
        db.update("""
                INSERT INTO strategy_runtime_state(
                    user_id, strategy_id, instrument_id, peak_close_fen, peak_date,
                    last_signal_date, pred_verified_notified_id, consecutive_losses, updated_at
                ) VALUES (?,?,?,?,?,?,?,0,?)
                ON DUPLICATE KEY UPDATE
                    peak_date=CASE
                        WHEN VALUES(peak_close_fen) IS NOT NULL AND VALUES(peak_close_fen) > COALESCE(peak_close_fen, 0)
                        THEN VALUES(peak_date) ELSE peak_date END,
                    peak_close_fen=NULLIF(GREATEST(COALESCE(peak_close_fen, 0), COALESCE(VALUES(peak_close_fen), 0)), 0),
                    last_signal_date=COALESCE(VALUES(last_signal_date), last_signal_date),
                    pred_verified_notified_id=COALESCE(VALUES(pred_verified_notified_id), pred_verified_notified_id),
                    updated_at=VALUES(updated_at)
                """,
                c.userId, c.strategy.strategyId(), c.instrumentId,
                c.updatedPeakClose, c.updatedPeakDate == null ? null : Date.valueOf(c.updatedPeakDate),
                triggered ? Date.valueOf(c.barDate) : null, c.predVerifiedIdToRecord, now);
    }

    private Map<String, MarketBarSnapshot> loadBarSnapshots(Set<String> allIds, LocalDate tradeDate, boolean strictDate) {
        var out = new LinkedHashMap<String, MarketBarSnapshot>();
        if (internalToken.isBlank()) return out;
        var batch = allIds.stream().limit(100).toList();
        if (snapshotClient != null) {
            try {
                String asOf = strictDate ? tradeDate.toString() : null;
                var resp = snapshotClient.batch(new StrategySnapshotClient.BatchRequest(batch, asOf), internalToken);
                if (resp != null && "OK".equals(resp.code()) && resp.data() != null && resp.data().items() != null) {
                    for (var e : resp.data().items().entrySet()) {
                        var s = e.getValue();
                        if (s == null || s.tradeDate() == null) continue;
                        out.put(e.getKey(), new MarketBarSnapshot(
                                s.instrumentId(), LocalDate.parse(s.tradeDate()), s.dataVersionId(),
                                s.suspended(), s.staleDate(), s.abnormalJump(),
                                toFen(s.close()), toFenNullable(s.prevClose()),
                                dec(s.ma5()), dec(s.prevMa5()), dec(s.ma20()), dec(s.prevMa20()),
                                dec(s.dif()), dec(s.prevDif()), dec(s.dea()), dec(s.prevDea()),
                                dec(s.rsi14()), dec(s.prevRsi14()),
                                dec(s.volRatio5v20()), dec(s.drawdown20Pct()),
                                toFenNullable(s.highClose20ExclToday()), toFenNullable(s.lowClose20ExclToday()),
                                s.consecutiveDownDays(), dec(s.ret1dPct()), null, null));
                    }
                    if (!out.isEmpty()) return out;
                }
            } catch (RuntimeException err) {
                log.warn("StrategySnapshotClient unavailable, falling back: {}", err.getClass().getSimpleName());
            }
        }
        // Fallback to point-in-time momentum signals when snapshot endpoint is unavailable.
        if (marketSignals != null) {
            try {
                var resp = marketSignals.batch(new MomentumSignalsClient.BatchRequest(batch), internalToken);
                if (resp != null && "OK".equals(resp.code()) && resp.data() != null && resp.data().items() != null) {
                    for (var e : resp.data().items().entrySet()) {
                        var s = e.getValue();
                        if (s == null || s.tradeDate() == null) continue;
                        out.put(e.getKey(), new MarketBarSnapshot(
                                s.instrumentId(), LocalDate.parse(s.tradeDate()), null,
                                !s.participated() && "suspended".equals(s.excludeReason()),
                                strictDate && !tradeDate.toString().equals(s.tradeDate()),
                                s.abnormalJump(), toFen(s.close()), null,
                                dec(s.ma5()), null, dec(s.ma20()), null,
                                dec(s.dif()), null, dec(s.dea()), null,
                                dec(s.rsi14()), null, dec(s.volRatio5v20()), dec(s.drawdown20Pct()),
                                null, null, null, dec(s.ret1d()), null, null));
                    }
                }
            } catch (RuntimeException err) {
                log.warn("Fallback momentum batch unavailable: {}", err.getClass().getSimpleName());
            }
        }
        return out;
    }

    private Map<String, String> loadIndustries(Set<String> ids, String[] indDateOut) {
        if (industryClient == null || internalToken.isBlank()) return Map.of();
        try {
            var resp = industryClient.industry(String.join(",", ids.stream().limit(100).toList()), internalToken);
            if (resp != null && "OK".equals(resp.code()) && resp.data() != null && resp.data().items() != null) {
                indDateOut[0] = resp.data().snapshotDate();
                var m = new LinkedHashMap<String, String>();
                for (var item : resp.data().items()) m.put(item.instrumentId(), item.industry());
                return m;
            }
        } catch (RuntimeException err) {
            log.warn("Strategy eval industry unavailable: {}", err.getClass().getSimpleName());
        }
        return Map.of();
    }

    private StrategyHybridBudget.HybridBudgetSnapshot loadHybridBudgetForEval(
            String userId, String strategyId, long totalBudgetFen, int leftPct, int rightPct) {
        long[] filled = {0L, 0L, 0L};
        db.query("""
                SELECT e.budget_side, COALESCE(SUM(e.qty * e.price_fen + e.fee_fen), 0)
                FROM strategy_execution e
                WHERE e.user_id=? AND e.strategy_id=? AND e.side=1
                  AND NOT EXISTS (SELECT 1 FROM strategy_execution c WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id)
                GROUP BY e.budget_side
                """, rs -> {
            String bs = rs.getString(1);
            long amt = rs.getLong(2);
            if ("LEFT".equals(bs)) filled[0] += amt;
            else if ("RIGHT".equals(bs)) filled[1] += amt;
            else filled[2] += amt;
        }, userId, strategyId);
        long[] reserved = {0L, 0L, 0L};
        db.query("""
                SELECT budget_side, COALESCE(SUM(reserve_cash_fen), 0)
                FROM simulation_order
                WHERE user_id=? AND strategy_id=? AND side=1 AND status IN ('PENDING','NEEDS_REVIEW')
                GROUP BY budget_side
                """, rs -> {
            String bs = rs.getString(1);
            long amt = rs.getLong(2);
            if ("LEFT".equals(bs)) reserved[0] += amt;
            else if ("RIGHT".equals(bs)) reserved[1] += amt;
            else reserved[2] += amt;
        }, userId, strategyId);
        return StrategyHybridBudget.compute(totalBudgetFen, leftPct, rightPct,
                filled[0], reserved[0], filled[1], reserved[1], filled[2], reserved[2]);
    }

    private Map<String, PredictionSnapshot> loadLatestPredictions(String userId, Set<String> ids, LocalDate tradeDate) {
        var out = new LinkedHashMap<String, PredictionSnapshot>();
        if (predictionClient == null || internalToken.isBlank()) return out;
        for (String id : ids) {
            try {
                var resp = predictionClient.latest(userId, id, tradeDate.toString(), internalToken);
                if (resp == null || !"OK".equals(resp.code()) || resp.data() == null) continue;
                var lp = resp.data();
                if (lp.points() == null || lp.points().size() < 5) continue;
                LocalDate originDate = lp.originDate() == null ? null : LocalDate.parse(lp.originDate());
                if (originDate != null && originDate.isAfter(tradeDate)) continue;
                BigDecimal origin = dec(lp.originRawClose());
                BigDecimal p5 = dec(lp.points().get(4).referencePrice());
                if (origin == null || origin.signum() <= 0 || p5 == null) continue;
                BigDecimal day5Pct = p5.subtract(origin).multiply(BigDecimal.valueOf(100))
                        .divide(origin, 2, RoundingMode.HALF_UP);
                int upDays = 0;
                BigDecimal minDrop = BigDecimal.ZERO;
                BigDecimal prev = origin;
                boolean allPointsValid = true;
                var targetDates = new ArrayList<LocalDate>();
                for (var pt : lp.points()) {
                    targetDates.add(LocalDate.parse(pt.targetDate()));
                    BigDecimal val = dec(pt.referencePrice());
                    if (val == null) {
                        allPointsValid = false;
                        continue;
                    }
                    if (val.compareTo(prev) > 0) upDays++;
                    BigDecimal drop = val.subtract(origin).multiply(BigDecimal.valueOf(100))
                            .divide(origin, 2, RoundingMode.HALF_UP);
                    if (drop.compareTo(minDrop) < 0) minDrop = drop;
                    prev = val;
                }
                LocalDate lastTarget = targetDates.get(targetDates.size() - 1);
                boolean expired = tradeDate.isAfter(lastTarget.plusDays(5));
                out.put(id, new PredictionSnapshot(
                        String.valueOf(lp.predictionId()), lp.modelId(), lp.modelArtifactId(),
                        originDate, List.copyOf(targetDates),
                        lp.createdAt() == null ? null : Instant.parse(lp.createdAt()),
                        day5Pct, allPointsValid ? upDays : null, allPointsValid ? minDrop : null, true, expired,
                        lp.verifiedDays(), lp.totalDays(), dec(lp.modelMae()), dec(lp.baselineMae()),
                        allPointsValid ? null : "部分目标日参考价缺失"));
            } catch (RuntimeException err) {
                log.warn("Latest prediction fetch failed for {}: {}", id, err.getClass().getSimpleName());
            }
        }
        return out;
    }

    private Prefs loadPrefs(String userId) {
        return db.query("""
                SELECT notify_in_app, notify_email, quiet_hours_enabled, quiet_start_hour, quiet_end_hour, notify_frequency
                FROM user_investment_preference WHERE user_id=?
                """, (rs, n) -> new Prefs(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3),
                rs.getInt(4), rs.getInt(5), rs.getString(6)), userId)
                .stream().findFirst().orElse(new Prefs(true, false, false, 22, 8, "DAILY"));
    }

    private boolean isQuietHours(Prefs p) {
        if (!p.quietEnabled() || p.quietStart() == p.quietEnd()) return false;
        int hour = clock.instant().atZone(SHANGHAI).getHour();
        return p.quietStart() < p.quietEnd()
                ? (hour >= p.quietStart() && hour < p.quietEnd())
                : (hour >= p.quietStart() || hour < p.quietEnd());
    }

    private PlanState loadPlanState(String uid, String strategyId, String instrumentId) {
        return db.query("""
                SELECT filled_cost_fen, reserved_fen, initial_hold_qty, executed_levels_json, peak_close_fen, first_fill_date
                FROM strategy_position_plan WHERE user_id=? AND strategy_id=? AND instrument_id=?
                """, (rs, n) -> {
            Set<String> levels = new LinkedHashSet<>();
            try {
                List<String> list = json.readValue(rs.getString(4), new TypeReference<List<String>>() {});
                if (list != null) levels.addAll(list);
            } catch (JsonProcessingException ignored) {}
            return new PlanState(rs.getLong(1), rs.getLong(2), rs.getLong(3), levels,
                    rs.getObject(5) == null ? null : rs.getLong(5), rs.getObject(6, LocalDate.class));
        }, uid, strategyId, instrumentId).stream().findFirst()
                .orElse(new PlanState(0L, 0L, 0L, Set.of(), null, null));
    }

    private RuntimeState loadRuntimeState(String uid, String strategyId, String instrumentId) {
        return db.query("""
                SELECT peak_close_fen, peak_date, last_signal_date, last_buy_date, last_sell_date,
                       pred_verified_notified_id, next_review_date
                FROM strategy_runtime_state WHERE user_id=? AND strategy_id=? AND instrument_id=?
                """, (rs, n) -> new RuntimeState(
                rs.getObject(1) == null ? null : rs.getLong(1),
                rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class),
                rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class),
                rs.getString(6), rs.getObject(7, LocalDate.class)), uid, strategyId, instrumentId)
                .stream().findFirst()
                .orElse(new RuntimeState(null, null, null, null, null, null, null));
    }

    private int countCompletedTranches(String uid, String strategyId, String instrumentId) {
        Integer cnt = db.queryForObject("""
                SELECT COUNT(DISTINCT COALESCE(order_id, execution_id)) FROM strategy_execution
                WHERE user_id=? AND strategy_id=? AND instrument_id=? AND side=1
                  AND NOT EXISTS (
                      SELECT 1 FROM strategy_execution c
                      WHERE c.user_id=strategy_execution.user_id AND c.corrected_from_id=strategy_execution.execution_id
                  )
                """, Integer.class, uid, strategyId, instrumentId);
        return cnt == null ? 0 : cnt;
    }

    private static long buyCostWithFee(long qty, long priceFen) {
        if (qty <= 0 || priceFen <= 0) return 0L;
        long principal = qty * priceFen;
        if (qty <= Integer.MAX_VALUE && priceFen <= Integer.MAX_VALUE) {
            return principal + SimulationOrderFee.fee(1, (int) qty, (int) priceFen).totalFen();
        }
        return principal;
    }

    private static Set<Integer> parseGridLevels(Set<String> executedLevels) {
        var out = new LinkedHashSet<Integer>();
        for (String tk : executedLevels) {
            if (tk != null && tk.startsWith("GRID_")) {
                for (String p : tk.substring(5).split("_")) {
                    if (p.matches("[0-9]+")) out.add(Integer.parseInt(p));
                }
            }
        }
        return out;
    }

    private static String safeTrim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t);
    }

    private static int countTrailingClosedLosses(List<PersonalStorage.Trade> trades, LocalDate cutoff) {
        var held = new HashMap<String, Long>();
        var cost = new HashMap<String, BigDecimal>();
        var results = new ArrayList<Boolean>(); // true = loss
        for (var t : trades) {
            if (t.voided() || t.date().isAfter(cutoff)) continue;
            long q = held.getOrDefault(t.id(), 0L);
            BigDecimal c = cost.getOrDefault(t.id(), BigDecimal.ZERO);
            if (t.qty() > 0) {
                held.put(t.id(), q + t.qty());
                cost.put(t.id(), c.add(BigDecimal.valueOf((long) t.qty() * t.price() + t.fee())));
            } else if (t.qty() < 0 && q > 0) {
                long sold = Math.min(q, -((long) t.qty()));
                BigDecimal alloc = c.multiply(BigDecimal.valueOf(sold))
                        .divide(BigDecimal.valueOf(q), 0, RoundingMode.HALF_UP);
                long proceeds = sold * t.price() - t.fee();
                results.add(proceeds < alloc.longValueExact());
                long left = q - sold;
                if (left == 0) { held.remove(t.id()); cost.remove(t.id()); }
                else { held.put(t.id(), left); cost.put(t.id(), c.subtract(alloc)); }
            }
        }
        int streak = 0;
        for (int i = results.size() - 1; i >= 0; i--) {
            if (Boolean.TRUE.equals(results.get(i))) streak++;
            else break;
        }
        return streak;
    }

    private static int countConsecutiveAddOns(List<PersonalStorage.Trade> trades, String id, LocalDate cutoff) {
        int count = 0;
        for (int i = trades.size() - 1; i >= 0; i--) {
            var t = trades.get(i);
            if (t.voided() || !id.equals(t.id()) || t.date().isAfter(cutoff)) continue;
            if (t.qty() > 0) count++;
            else break;
        }
        return count;
    }

    private EvalBatchView recordSkippedBatch(String source, LocalDate date, String reason, Instant started, String state, UUID ownerUserId) {
        String id = UUID.randomUUID().toString();
        LocalDateTime ts = LocalDateTime.ofInstant(started, ZoneOffset.UTC);
        String ownerStr = ownerUserId == null ? null : ownerUserId.toString();
        db.update("""
                INSERT INTO strategy_eval_batch(
                    batch_id, trigger_source, owner_user_id, trade_date, state,
                    eligible_count, eligible_recorded, eligible_strategy_count,
                    skip_reason, error_summary, failure_unit, metrics_version, started_at, finished_at
                ) VALUES (?,?,?,?,?,0,1,0,?,?,'USER','batch-v2',?,?)
                """, id, source, ownerStr, Date.valueOf(date), state,
                safeTrim(reason, 120), safeTrim(reason, 160), ts, ts);
        if (ownerStr != null) {
            db.update("""
                    INSERT INTO strategy_eval_user_summary(
                        batch_id, user_id, trigger_source, trade_date, state,
                        eligible_recorded, eligible_strategy_count, checked_pair_count, triggered_count,
                        pending_data_count, failed_count, failure_unit, skip_reason, error_summary_safe,
                        duration_ms, metrics_version, started_at, finished_at
                    ) VALUES (?,?,?,?,?,1,0,0,0,0,0,'USER',?,?,0,'batch-v2',?,?)
                    """, id, ownerStr, source, Date.valueOf(date), state,
                    safeTrim(reason, 120), safeTrim(reason, 160), ts, ts);
        }
        return new EvalBatchView(id, source, date, state, 0, 0, 0, 0, 0, 0, reason, started, started,
                true, 0, reason, "USER", "batch-v2");
    }

    private static long toFen(String v) {
        Long f = toFenNullable(v);
        return f == null ? 0L : f;
    }

    private static Long toFenNullable(String v) {
        BigDecimal d = dec(v);
        return d == null ? null : d.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private static BigDecimal dec(String v) {
        if (v == null || v.isBlank()) return null;
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String encode(Object v) {
        try {
            return json.writeValueAsString(v);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Serialize signal evidence failed", e);
        }
    }
}
