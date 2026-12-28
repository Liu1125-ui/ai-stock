package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.BoardLotRules;
import com.aistock.user.watchlist.PersonalStorage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 策略中心核心服务（24、17、30—31、33—34、37—38）：不可变版本、执行进度重建、复盘统计与能力披露。 */
@Service
public class StrategyService {
    private static final Set<String> SCOPES = Set.of("INSTRUMENTS", "WATCHLIST", "SIM_HOLDINGS");
    private static final Set<String> BUCKETS = Set.of("CORE", "FLEXIBLE", "THEME");
    private static final Set<String> STATUSES = Set.of("DRAFT", "ACTIVE", "PAUSED", "COMPLETED", "ARCHIVED");
    private static final Set<String> DECISIONS = Set.of("HOLD", "REDUCE", "EXIT", "WATCH");
    private static final Set<String> READ_STATES = Set.of("UNREAD", "READ", "IGNORED", "EXPIRED");

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ObjectMapper json;
    private final PersonalStorage storage;
    private final StrategyPlanRebuilder rebuilder;
    private final StrategyPredictionClient predictionClient;
    private final StrategyNoticeClient noticeClient;
    private final String internalToken;
    private StrategySnapshotClient snapshotClient;
    private com.aistock.user.watchlist.SimulationTradingCalendar tradingCalendar;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setQuoteAndCalendarDeps(
            StrategySnapshotClient snapshotClient,
            com.aistock.user.watchlist.SimulationTradingCalendar tradingCalendar) {
        this.snapshotClient = snapshotClient;
        this.tradingCalendar = tradingCalendar;
    }

    public StrategyService(
            JdbcTemplate db,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectMapper mapper,
            PersonalStorage storage) {
        this(db, manager, clock, mapper, storage, new StrategyPlanRebuilder(db, mapper), null, null, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public StrategyService(
            JdbcTemplate db,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectMapper mapper,
            PersonalStorage storage,
            StrategyPlanRebuilder rebuilder,
            StrategyPredictionClient predictionClient,
            StrategyNoticeClient noticeClient,
            @org.springframework.beans.factory.annotation.Value("${aistock.internal.token:}") String internalToken) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
        this.json = mapper;
        this.storage = storage;
        this.rebuilder = rebuilder;
        this.predictionClient = predictionClient;
        this.noticeClient = noticeClient;
        this.internalToken = internalToken == null ? "" : internalToken;
    }

    public record StrategyWriteInput(
            String name,
            String scopeType,
            List<String> targetIds,
            String bucket,
            String status,
            String templateSource,
            EntryPlanConfig entryPlan,
            ExitPlanConfig exitPlan,
            RiskLimitsConfig riskLimits,
            ConditionTree conditionTree,
            HoldThesisConfig holdThesis,
            Long expectedRevision
    ) {}

    public record ThesisReviewInput(
            String strategyId,
            String instrumentId,
            List<String> buyReasons,
            int expectedHoldDays,
            String invalidationNote,
            LocalDate nextReviewDate,
            String decision,
            String userNote
    ) {}

    public record ExecutionLinkInput(
            String strategyId,
            Integer strategyVersion,
            String signalId,
            String predictionId,
            String orderId,
            Integer tradeSeq,
            String linkKind,
            int side,
            long qty,
            long priceFen,
            long feeFen,
            LocalDate tradeDate,
            String correctedFromId,
            String instrumentId,
            String tierKey,
            String budgetSide
    ) {
        public ExecutionLinkInput(
                String strategyId, Integer strategyVersion, String signalId, String predictionId,
                String orderId, Integer tradeSeq, String linkKind, int side, long qty, long priceFen,
                long feeFen, LocalDate tradeDate, String correctedFromId, String instrumentId, String tierKey) {
            this(strategyId, strategyVersion, signalId, predictionId, orderId, tradeSeq, linkKind,
                    side, qty, priceFen, feeFen, tradeDate, correctedFromId, instrumentId, tierKey, null);
        }
    }

    public record DraftOrderSuggestion(
            String instrumentId,
            String side,
            long suggestedQty,
            Long referencePriceFen,
            String strategyId,
            int strategyVersion,
            String signalId,
            String note,
            LocalDate signalTradeDate,
            Long signalPriceFen,
            String signalDataVersionId,
            Long latestPriceFen,
            LocalDate latestTradeDate,
            String latestProvider,
            String latestVersionId,
            String latestQuoteState,
            Long priceGapFen,
            String priceGapPct,
            String strategyStatus,
            String signalStatus,
            LocalDate expiresAfterDate,
            String existingOrderId,
            String quoteWarning,
            String budgetSide
    ) {
        public DraftOrderSuggestion(
                String instrumentId, String side, long suggestedQty, Long referencePriceFen,
                String strategyId, int strategyVersion, String signalId, String note,
                LocalDate signalTradeDate, Long signalPriceFen, String signalDataVersionId,
                Long latestPriceFen, LocalDate latestTradeDate, String latestProvider,
                String latestVersionId, String latestQuoteState, Long priceGapFen, String priceGapPct,
                String strategyStatus, String signalStatus, LocalDate expiresAfterDate,
                String existingOrderId, String quoteWarning) {
            this(instrumentId, side, suggestedQty, referencePriceFen, strategyId, strategyVersion, signalId, note,
                    signalTradeDate, signalPriceFen, signalDataVersionId, latestPriceFen, latestTradeDate, latestProvider,
                    latestVersionId, latestQuoteState, priceGapFen, priceGapPct, strategyStatus, signalStatus,
                    expiresAfterDate, existingOrderId, quoteWarning, null);
        }

        public DraftOrderSuggestion(
                String instrumentId, String side, long suggestedQty, Long referencePriceFen,
                String strategyId, int strategyVersion, String signalId, String note) {
            this(instrumentId, side, suggestedQty, referencePriceFen, strategyId, strategyVersion, signalId, note,
                    null, referencePriceFen, null, referencePriceFen, null, null, null,
                    referencePriceFen != null ? "AVAILABLE" : "UNAVAILABLE", 0L, "0.00",
                    "ACTIVE", "TRIGGERED", null, null, null, null);
        }
    }

    public record EffectiveQuoteView(
            String instrumentId,
            String state,
            LocalDate tradeDate,
            Long closeFen,
            Long prevCloseFen,
            String provider,
            String versionId,
            boolean suspended,
            boolean staleDate,
            LocalDate lastTradableDate,
            Long lastTradableCloseFen
    ) {}

    public record ExplanationPreview(
            String targetType,
            String targetId,
            String factSummary,
            boolean aiConfigured,
            boolean consentRequired,
            String statusMessage,
            String aiStatus,
            String model,
            List<StrategyPredictionClient.ExplainParagraph> paragraphs,
            String explanationId,
            String snapshotId,
            Integer revisionNo,
            Boolean hasNewerSnapshot,
            Integer latestRevisionNo,
            String promptVersion
    ) {
        public ExplanationPreview(
                String targetType, String targetId, String factSummary,
                boolean aiConfigured, boolean consentRequired, String statusMessage,
                String aiStatus, String model, List<StrategyPredictionClient.ExplainParagraph> paragraphs) {
            this(targetType, targetId, factSummary, aiConfigured, consentRequired, statusMessage,
                    aiStatus, model, paragraphs, null, null, null, null, null, null);
        }

        public ExplanationPreview(
                String targetType, String targetId, String factSummary,
                boolean aiConfigured, boolean consentRequired, String statusMessage) {
            this(targetType, targetId, factSummary, aiConfigured, consentRequired, statusMessage,
                    consentRequired ? "AWAITING_CONSENT" : "NOT_CONFIGURED", null, List.of(),
                    null, null, null, null, null, null);
        }
    }

    public List<StrategySummary> listStrategies(UUID owner) {
        return db.query("""
                SELECT s.strategy_id, s.name, s.scope_type, s.target_ids_json, s.bucket, s.status,
                       s.current_version, s.revision, v.template_source, v.template_version,
                       v.entry_plan_json, v.exit_plan_json, v.risk_limits_json, v.condition_tree_json,
                       v.hold_thesis_json, v.effective_at, s.updated_at
                FROM investment_strategy s
                JOIN investment_strategy_version v
                  ON v.user_id = s.user_id AND v.strategy_id = s.strategy_id AND v.version_no = s.current_version
                WHERE s.user_id = ?
                ORDER BY s.updated_at DESC, s.strategy_id DESC
                """, (rs, n) -> mapSummary(rs), owner.toString());
    }

    public StrategySummary getStrategy(UUID owner, String strategyId) {
        return db.query("""
                SELECT s.strategy_id, s.name, s.scope_type, s.target_ids_json, s.bucket, s.status,
                       s.current_version, s.revision, v.template_source, v.template_version,
                       v.entry_plan_json, v.exit_plan_json, v.risk_limits_json, v.condition_tree_json,
                       v.hold_thesis_json, v.effective_at, s.updated_at
                FROM investment_strategy s
                JOIN investment_strategy_version v
                  ON v.user_id = s.user_id AND v.strategy_id = s.strategy_id AND v.version_no = s.current_version
                WHERE s.user_id = ? AND s.strategy_id = ?
                """, (rs, n) -> mapSummary(rs), owner.toString(), strategyId)
                .stream().findFirst()
                .orElseThrow(() -> new BusinessException("RESOURCE_NOT_FOUND", "未找到该投资策略", HttpStatus.NOT_FOUND));
    }

    public StrategySummary create(UUID owner, StrategyWriteInput input) {
        validateWrite(input);
        String strategyId = UUID.randomUUID().toString();
        String status = input.status() == null ? "ACTIVE" : input.status();
        String templateSource = input.templateSource() == null ? "CUSTOM" : input.templateSource();
        return tx.execute(txStatus -> {
            lockAccount(owner);
            Instant instant = clock.instant();
            LocalDateTime now = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
            db.update("""
                    INSERT INTO investment_strategy(
                        user_id, strategy_id, name, scope_type, target_ids_json, bucket, status,
                        current_version, revision, created_at, updated_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    owner.toString(), strategyId, input.name().trim(), input.scopeType(),
                    encode(normalizeTargets(input.targetIds())), input.bucket(), status, 1, 1L, now, now);
            db.update("""
                    INSERT INTO investment_strategy_version(
                        user_id, strategy_id, version_no, template_source, template_version,
                        entry_plan_json, exit_plan_json, risk_limits_json, condition_tree_json,
                        hold_thesis_json, effective_at, created_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    owner.toString(), strategyId, 1, templateSource, InvestmentStrategyTemplates.TEMPLATE_VERSION,
                    encode(input.entryPlan()), encode(input.exitPlan()), encode(input.riskLimits()),
                    encode(input.conditionTree()), input.holdThesis() == null ? null : encode(input.holdThesis()),
                    now, now);
            List<String> normalizedTargets = normalizeTargets(input.targetIds());
            seedPlans(owner.toString(), strategyId, input.bucket(), input.entryPlan(), normalizedTargets, now);
            if (input.holdThesis() != null && input.holdThesis().nextReviewDate() != null) {
                seedThesisReviewDates(owner.toString(), strategyId, normalizedTargets, input.holdThesis().nextReviewDate(), now);
            }
            return getStrategy(owner, strategyId);
        });
    }

    /** 编辑生成新的不可变 version_no，旧策略信号仍绑定原版本。归档策略只读不可编辑。 */
    public StrategySummary update(UUID owner, String strategyId, StrategyWriteInput input) {
        validateWrite(input);
        if (input.expectedRevision() == null || input.expectedRevision() < 0) {
            throw invalid("缺少有效的策略修订版本");
        }
        return tx.execute(txStatus -> {
            lockAccount(owner);
            StrategySummary current = getStrategy(owner, strategyId);
            if ("ARCHIVED".equals(current.status())) {
                throw new BusinessException("STRATEGY_ARCHIVED", "归档策略为只读历史记录，不可编辑或恢复；如需继续使用请点击「复制」生成新草稿", HttpStatus.CONFLICT);
            }
            if (current.revision() != input.expectedRevision()) {
                throw new BusinessException("REVISION_CONFLICT", "策略已在其他窗口更新，请刷新后再保存（草稿已保留）", HttpStatus.CONFLICT);
            }
            int nextVer = current.currentVersion() + 1;
            long nextRev = current.revision() + 1L;
            // Preserve current status during edit so paused/draft strategies are never silently re-enabled.
            String nextStatus = current.status();
            String templateSource = input.templateSource() == null ? current.templateSource() : input.templateSource();
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            List<String> targets = normalizeTargets(input.targetIds());
            db.update("""
                    UPDATE investment_strategy
                    SET name=?, scope_type=?, target_ids_json=?, bucket=?, status=?, current_version=?, revision=?, updated_at=?
                    WHERE user_id=? AND strategy_id=?
                    """,
                    input.name().trim(), input.scopeType(), encode(targets),
                    input.bucket(), nextStatus, nextVer, nextRev, now, owner.toString(), strategyId);
            db.update("""
                    INSERT INTO investment_strategy_version(
                        user_id, strategy_id, version_no, template_source, template_version,
                        entry_plan_json, exit_plan_json, risk_limits_json, condition_tree_json,
                        hold_thesis_json, effective_at, created_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    owner.toString(), strategyId, nextVer, templateSource, InvestmentStrategyTemplates.TEMPLATE_VERSION,
                    encode(input.entryPlan()), encode(input.exitPlan()), encode(input.riskLimits()),
                    encode(input.conditionTree()), input.holdThesis() == null ? null : encode(input.holdThesis()),
                    now, now);
            seedPlans(owner.toString(), strategyId, input.bucket(), input.entryPlan(), targets, now);
            if (input.holdThesis() != null && input.holdThesis().nextReviewDate() != null) {
                seedThesisReviewDates(owner.toString(), strategyId, targets, input.holdThesis().nextReviewDate(), now);
            }
            if ("INSTRUMENTS".equals(input.scopeType()) && !targets.isEmpty()) {
                String placeholders = String.join(",", java.util.Collections.nCopies(targets.size(), "?"));
                var args = new ArrayList<Object>();
                args.add(now);
                args.add(owner.toString());
                args.add(strategyId);
                args.addAll(targets);
                db.update("UPDATE strategy_position_plan SET status='ARCHIVED', updated_at=? "
                        + "WHERE user_id=? AND strategy_id=? AND filled_cost_fen=0 AND reserved_fen=0 "
                        + "AND instrument_id NOT IN (" + placeholders + ")", args.toArray());
            }
            return getStrategy(owner, strategyId);
        });
    }

    public StrategySummary copy(UUID owner, String strategyId) {
        StrategySummary src = getStrategy(owner, strategyId);
        return create(owner, new StrategyWriteInput(
                src.name() + "（副本）", src.scopeType(), src.targetIds(), src.bucket(),
                "DRAFT", src.templateSource(), src.entryPlan(), src.exitPlan(),
                src.riskLimits(), src.conditionTree(), src.holdThesis(), null
        ));
    }

    public StrategySummary changeStatus(UUID owner, String strategyId, String nextStatus, long expectedRevision) {
        if (!STATUSES.contains(nextStatus)) throw invalid("策略状态无效");
        return tx.execute(txStatus -> {
            lockAccount(owner);
            StrategySummary cur = getStrategy(owner, strategyId);
            if ("ARCHIVED".equals(cur.status()) && !"ARCHIVED".equals(nextStatus)) {
                throw new BusinessException("STRATEGY_ARCHIVED", "已归档策略不可重新启用或恢复，请复制为新草稿后再编辑启用", HttpStatus.CONFLICT);
            }
            if (cur.revision() != expectedRevision) {
                throw new BusinessException("REVISION_CONFLICT", "策略状态已变更，请刷新后重试", HttpStatus.CONFLICT);
            }
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            db.update("UPDATE investment_strategy SET status=?, revision=?, updated_at=? WHERE user_id=? AND strategy_id=?",
                    nextStatus, cur.revision() + 1L, now, owner.toString(), strategyId);
            return getStrategy(owner, strategyId);
        });
    }

    public List<SignalView> listSignals(UUID owner, String instrumentId, String strategyId, String statusFilter, int limit) {
        int cap = Math.max(1, Math.min(limit, 100));
        var sql = new StringBuilder("""
                SELECT signal_id, strategy_id, strategy_version, instrument_id, trade_date,
                       direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                       evidence_json, data_version_id, revision_reason, notify_in_app_status,
                       notify_email_status, notify_email_attempts, created_at
                FROM strategy_signal
                WHERE user_id = ?
                """);
        var args = new ArrayList<Object>();
        args.add(owner.toString());
        if (instrumentId != null && !instrumentId.isBlank()) {
            sql.append(" AND instrument_id = ?");
            args.add(instrumentId.trim().toUpperCase());
        }
        if (strategyId != null && !strategyId.isBlank()) {
            sql.append(" AND strategy_id = ?");
            args.add(strategyId.trim());
        }
        if (statusFilter != null && !statusFilter.isBlank()) {
            sql.append(" AND status = ?");
            args.add(statusFilter.trim().toUpperCase());
        }
        sql.append(" ORDER BY trade_date DESC, created_at DESC LIMIT ?");
        args.add(cap);
        return db.query(sql.toString(), (rs, n) -> mapSignal(rs), args.toArray());
    }

    public SignalView updateSignalReadState(UUID owner, String signalId, String readState) {
        if (!READ_STATES.contains(readState)) throw invalid("信号状态无效");
        int updated = db.update(
                "UPDATE strategy_signal SET read_state=?, updated_at=? WHERE user_id=? AND signal_id=?",
                readState, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), owner.toString(), signalId);
        if (updated == 0) throw new BusinessException("RESOURCE_NOT_FOUND", "未找到该策略信号", HttpStatus.NOT_FOUND);
        return db.query("""
                SELECT signal_id, strategy_id, strategy_version, instrument_id, trade_date,
                       direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                       evidence_json, data_version_id, revision_reason, notify_in_app_status,
                       notify_email_status, notify_email_attempts, created_at
                FROM strategy_signal WHERE user_id=? AND signal_id=?
                """, (rs, n) -> mapSignal(rs), owner.toString(), signalId).get(0);
    }

    public SignalView retrySignalEmail(UUID owner, String signalId) {
        // Retry email delivery immediately without duplicating in-app notices.
        SignalView sig = db.query("""
                SELECT signal_id, strategy_id, strategy_version, instrument_id, trade_date,
                       direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                       evidence_json, data_version_id, revision_reason, notify_in_app_status,
                       notify_email_status, notify_email_attempts, created_at
                FROM strategy_signal WHERE user_id=? AND signal_id=?
                """, (rs, n) -> mapSignal(rs), owner.toString(), signalId)
                .stream().findFirst()
                .orElseThrow(() -> new BusinessException("RESOURCE_NOT_FOUND", "未找到该策略信号", HttpStatus.NOT_FOUND));
        if (!Set.of("FAILED", "SKIPPED").contains(sig.notifyEmailStatus())) {
            throw new BusinessException("STRATEGY_INVALID", "该信号邮件状态当前无需重试", HttpStatus.CONFLICT);
        }
        if (sig.revisionReason() != null && sig.revisionReason().contains("不确定")) {
            throw new BusinessException("STRATEGY_INVALID", "此前邮件投递结果不确定，为防止重复发送已禁止自动重发，请先核查收件箱", HttpStatus.CONFLICT);
        }
        var prefRows = db.query("SELECT notify_email FROM user_investment_preference WHERE user_id=?",
                (rs, n) -> rs.getBoolean(1), owner.toString());
        if (prefRows.isEmpty() || !Boolean.TRUE.equals(prefRows.get(0))) {
            throw new BusinessException("STRATEGY_INVALID", "您当前已关闭策略邮件提醒偏好，请在「投资偏好」中开启后再试", HttpStatus.CONFLICT);
        }
        String newStatus = "FAILED";
        String note = "通知服务暂不可用";
        if (noticeClient != null && !internalToken.isBlank()) {
            try {
                boolean quiet = isQuietHoursNow(owner.toString());
                String title = "策略信号：" + sig.instrumentId() + " " + sig.direction();
                String bodyText = String.valueOf(sig.evidence().getOrDefault("conditionSummary", "请登录系统查看策略依据"));
                var resp = noticeClient.deliver(new StrategyNoticeClient.CreateCommand(
                        "strategy:" + sig.signalId(),
                        owner,
                        UUID.fromString(sig.strategyId()),
                        sig.strategyVersion(),
                        UUID.fromString(sig.signalId()),
                        sig.instrumentId(),
                        sig.tradeDate(),
                        sig.direction(),
                        sig.status(),
                        title,
                        bodyText,
                        false,
                        true,
                        quiet
                ), internalToken);
                if (resp != null && "OK".equals(resp.code()) && resp.data() != null) {
                    String rawMail = resp.data().emailStatus();
                    if ("SENT".equals(rawMail)) {
                        newStatus = "SENT";
                    } else if ("UNKNOWN".equals(rawMail) || "DEFERRED_QUIET_HOURS".equals(rawMail) || "SKIPPED".equals(rawMail)) {
                        newStatus = "SKIPPED";
                    } else {
                        newStatus = "FAILED";
                    }
                    note = resp.data().emailNote() == null ? rawMail : resp.data().emailNote();
                }
            } catch (RuntimeException err) {
                newStatus = "FAILED";
                note = "邮件投递请求异常：" + err.getClass().getSimpleName();
            }
        }
        db.update("""
                UPDATE strategy_signal
                SET notify_email_status=?, notify_email_attempts=notify_email_attempts+1, revision_reason=?, updated_at=?
                WHERE user_id=? AND signal_id=?
                """, newStatus, safeText(note, 160), LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC),
                owner.toString(), signalId);
        return db.query("""
                SELECT signal_id, strategy_id, strategy_version, instrument_id, trade_date,
                       direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                       evidence_json, data_version_id, revision_reason, notify_in_app_status,
                       notify_email_status, notify_email_attempts, created_at
                FROM strategy_signal WHERE user_id=? AND signal_id=?
                """, (rs, n) -> mapSignal(rs), owner.toString(), signalId).get(0);
    }

    private boolean isQuietHoursNow(String userId) {
        var rows = db.query(
                "SELECT quiet_hours_enabled, quiet_start_hour, quiet_end_hour FROM user_investment_preference WHERE user_id=?",
                (rs, n) -> new int[]{rs.getBoolean(1) ? 1 : 0, rs.getInt(2), rs.getInt(3)}, userId);
        if (rows.isEmpty() || rows.get(0)[0] == 0) return false;
        int hour = clock.instant().atZone(java.time.ZoneId.of("Asia/Shanghai")).getHour();
        int start = rows.get(0)[1], end = rows.get(0)[2];
        if (start == end) return false;
        return start < end ? (hour >= start && hour < end) : (hour >= start || hour < end);
    }

    public EffectiveQuoteView fetchEffectiveQuote(String instrumentId) {
        return fetchEffectiveQuote(instrumentId, StrategyReviewSnapshotService.resolveReviewDate(clock, null));
    }

    private EffectiveQuoteView fetchEffectiveQuote(String instrumentId, LocalDate asOfDate) {
        String code = instrumentId == null ? "" : instrumentId.trim().toUpperCase();
        if (!code.matches("(SH|SZ)[0-9]{6}")) throw invalid("标的仅支持沪深 A 股代码");
        if (snapshotClient == null || internalToken.isBlank()) {
            return new EffectiveQuoteView(code, "UNAVAILABLE", null, null, null, null, null, false, false, null, null);
        }
        try {
            var resp = snapshotClient.effectiveQuote(code, asOfDate.toString(), internalToken);
            if (resp == null || !"OK".equals(resp.code()) || resp.data() == null) {
                return new EffectiveQuoteView(code, "UNAVAILABLE", null, null, null, null, null, false, false, null, null);
            }
            var q = resp.data();
            return new EffectiveQuoteView(
                    q.instrumentId(), q.state(),
                    parseIsoDate(q.tradeDate()), toFenNullable(q.close()), toFenNullable(q.prevClose()),
                    q.provider(), q.versionId(), q.suspended(), q.staleDate(),
                    parseIsoDate(q.lastTradableDate()), toFenNullable(q.lastTradableClose()));
        } catch (RuntimeException err) {
            return new EffectiveQuoteView(code, "UNAVAILABLE", null, null, null, null, null, false, false, null, null);
        }
    }

    public DraftOrderSuggestion buildDraftFromSignal(UUID owner, String signalId) {
        SignalView signal = db.query("""
                SELECT signal_id, strategy_id, strategy_version, instrument_id, trade_date,
                       direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                       evidence_json, data_version_id, revision_reason, notify_in_app_status,
                       notify_email_status, notify_email_attempts, created_at
                FROM strategy_signal WHERE user_id=? AND signal_id=?
                """, (rs, n) -> mapSignal(rs), owner.toString(), signalId)
                .stream().findFirst()
                .orElseThrow(() -> new BusinessException("RESOURCE_NOT_FOUND", "未找到该策略信号", HttpStatus.NOT_FOUND));
        StrategySummary strat = getStrategy(owner, signal.strategyId());
        Integer newerCnt = db.queryForObject("""
                SELECT COUNT(*) FROM strategy_signal
                WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND strategy_version=?
                  AND instrument_id=? AND trade_date > ? AND status IN ('TRIGGERED','CONFLICT','NOT_MET','RISK_LIMITED')
                """, Integer.class, owner.toString(), signal.strategyId(), signal.strategyVersion(),
                signal.instrumentId(), Date.valueOf(signal.tradeDate()));
        boolean superseded = newerCnt != null && newerCnt > 0;
        var priorOrders = db.query("""
                SELECT order_id, status FROM simulation_order
                WHERE user_id=? AND strategy_signal_id=?
                ORDER BY created_at DESC LIMIT 1
                """, (rs, n) -> new String[]{rs.getString(1), rs.getString(2)}, owner.toString(), signalId);
        String existingOrderId = priorOrders.isEmpty() ? null : priorOrders.get(0)[0];
        String existingOrderStatus = priorOrders.isEmpty() ? null : priorOrders.get(0)[1];
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai")));
        List<LocalDate> openDates = List.of();
        boolean calendarCovers = false;
        if (today.isAfter(signal.tradeDate())) {
            if (tradingCalendar != null) {
                var cal = tradingCalendar.fetchConfirmedOpenDates(signal.tradeDate(), today);
                if (cal.isPresent()) {
                    openDates = cal.get();
                    calendarCovers = true;
                }
            }
        } else {
            calendarCovers = true;
        }
        var guard = StrategySignalGuard.check(new StrategySignalGuard.Input(
                strat.status(), strat.currentVersion(), signal.strategyVersion(), signal.status(),
                signal.direction(), signal.tradeDate(), superseded, existingOrderId, existingOrderStatus,
                today, now, openDates, calendarCovers));
        if (!guard.allowed()) {
            throw new BusinessException(guard.code(), guard.message(), HttpStatus.CONFLICT);
        }

        // A01—A04: Fetch unified effective RAW quote so draft price matches strategy source selection!
        var eq = fetchEffectiveQuote(signal.instrumentId());
        Long signalPriceFen = signal.referencePriceFen();
        Long latestPriceFen = "AVAILABLE".equals(eq.state()) ? eq.closeFen() : eq.lastTradableCloseFen();
        LocalDate latestDate = "AVAILABLE".equals(eq.state()) ? eq.tradeDate() : eq.lastTradableDate();
        String quoteWarning = null;
        if ("SUSPENDED".equals(eq.state())) {
            quoteWarning = "该股最新交易日（" + (eq.tradeDate() == null ? "未知" : eq.tradeDate()) + "）停牌，无法确认正常成交条件，暂不可提交委托。";
        } else if ("UNAVAILABLE".equals(eq.state()) || "NO_DATA".equals(eq.state())) {
            quoteWarning = "暂未读取到最新有效未复权报价，仅展示信号参考价，请点击「刷新报价」重试。";
        } else if (latestDate != null && signal.tradeDate() != null && latestDate.isBefore(signal.tradeDate())) {
            quoteWarning = "最新可用报价日期（" + latestDate + "）早于信号日期（" + signal.tradeDate() + "），请核对行情更新后再提交。";
        }
        Long chosenRefFen = ("AVAILABLE".equals(eq.state()) && eq.closeFen() != null) ? eq.closeFen() : signalPriceFen;
        Long gapFen = null;
        String gapPct = null;
        if (signalPriceFen != null && signalPriceFen > 0L && latestPriceFen != null && latestPriceFen > 0L) {
            gapFen = latestPriceFen - signalPriceFen;
            gapPct = BigDecimal.valueOf(gapFen).multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(signalPriceFen), 2, RoundingMode.HALF_UP).toPlainString();
        }

        long qty = signal.suggestedQty();
        if ("SELL".equals(signal.direction())) {
            var reserved = storage.reservedForSale(owner);
            long available = StrategyAvailability.sellable(storage.tradeRows(owner.toString()),
                    signal.instrumentId(), today, reserved.getOrDefault(signal.instrumentId(), 0L));
            qty = Math.min(qty, available);
        }
        if ("BUY".equals(signal.direction()) && qty > 0) {
            if (signalPriceFen != null && signalPriceFen > 0L && latestPriceFen != null && latestPriceFen > 0L
                    && !latestPriceFen.equals(signalPriceFen)) {
                long origBudgetCap = qty * signalPriceFen;
                qty = StrategyEntryEngine.maxAffordableLotQty(signal.instrumentId(), origBudgetCap, latestPriceFen);
            }
            if (qty > 0 && !BoardLotRules.validBuyQty(signal.instrumentId(), (int) qty)) {
                qty = 0;
            }
        }
        String note = qty == 0
                ? "当前额度或可卖股数不足一个最小申报单位，进入委托页后请核对可用资金与股数"
                : "已按策略信号与统一有效行情生成草稿，不会自动下单；提交前请复核限价、费用与交易资格";
        String draftBudgetSide = null;
        if (signal.evidence() != null && signal.evidence().get("budgetSide") instanceof String bs
                && ("LEFT".equals(bs) || "RIGHT".equals(bs))) {
            draftBudgetSide = bs;
        }
        return new DraftOrderSuggestion(
                signal.instrumentId(), signal.direction(), qty, chosenRefFen,
                signal.strategyId(), signal.strategyVersion(), signal.signalId(), note,
                signal.tradeDate(), signalPriceFen, signal.dataVersionId(),
                latestPriceFen, latestDate, eq.provider(), eq.versionId(), eq.state(),
                gapFen, gapPct, strat.status(), signal.status(), guard.expiresAfterDate(),
                existingOrderId, quoteWarning, draftBudgetSide);
    }

    private static LocalDate parseIsoDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return LocalDate.parse(raw.trim()); } catch (RuntimeException ignored) { return null; }
    }

    private static Long toFenNullable(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return new BigDecimal(raw.trim()).multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP).longValueExact();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public ExecutionView linkExecution(UUID owner, ExecutionLinkInput input) {
        if (input == null || input.strategyId() == null || input.qty() <= 0 || input.priceFen() <= 0 || input.feeFen() < 0) {
            throw invalid("成交关联参数无效");
        }
        if (input.side() != 1 && input.side() != -1) throw invalid("方向仅支持买入(1)或卖出(-1)");
        String linkKind = input.linkKind() == null ? "BASIS" : input.linkKind();
        if (!Set.of("BASIS", "UNCERTAIN", "POST_HOC").contains(linkKind)) throw invalid("关联类型无效");
        return tx.execute(txStatus -> {
            lockAccount(owner);
            StrategySummary s = getStrategy(owner, input.strategyId());
            if ("ARCHIVED".equals(s.status())) {
                throw new BusinessException("STRATEGY_ARCHIVED", "归档策略为只读历史记录，不能新增成交关联", HttpStatus.CONFLICT);
            }
            if (input.orderId() != null && !input.orderId().isBlank()) {
                Integer dup = db.queryForObject(
                        "SELECT COUNT(*) FROM strategy_execution WHERE user_id=? AND order_id=? AND COALESCE(trade_seq, -1)=COALESCE(?, -1)",
                        Integer.class, owner.toString(), input.orderId().trim(), input.tradeSeq());
                if (dup != null && dup > 0) {
                    throw new BusinessException("REQUEST_CONFLICT", "该委托成交已关联到策略，请勿重复关联", HttpStatus.CONFLICT);
                }
            }
            int ver = input.strategyVersion() == null ? s.currentVersion() : input.strategyVersion();
            String id = UUID.randomUUID().toString();
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            String resolvedInstrument = input.instrumentId() == null ? null : input.instrumentId().trim().toUpperCase();
            String resolvedTier = input.tierKey();
            if (input.signalId() != null && !input.signalId().isBlank()) {
                var sigMeta = db.query(
                        "SELECT strategy_id, instrument_id, tier_key FROM strategy_signal WHERE user_id=? AND signal_id=?",
                        (rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3)},
                        owner.toString(), input.signalId());
                if (sigMeta.isEmpty() || !input.strategyId().equals(sigMeta.get(0)[0])) {
                    throw new BusinessException("RESOURCE_NOT_FOUND", "关联的策略信号不存在或不属于当前策略", HttpStatus.NOT_FOUND);
                }
                if (resolvedInstrument == null) resolvedInstrument = sigMeta.get(0)[1];
                if (resolvedTier == null) resolvedTier = sigMeta.get(0)[2];
            }
            if (resolvedInstrument != null && !resolvedInstrument.matches("(SH|SZ)[0-9]{6}")) {
                throw invalid("股票代码格式不正确");
            }
            LocalDate tradeDate = input.tradeDate() == null ? LocalDate.now(clock) : input.tradeDate();
            String budgetSide = input.budgetSide() == null ? null : input.budgetSide().trim().toUpperCase();
            if (budgetSide != null && !budgetSide.isEmpty() && !Set.of("LEFT", "RIGHT").contains(budgetSide)) {
                throw invalid("预算归属仅支持 LEFT 或 RIGHT");
            }
            if (budgetSide != null && budgetSide.isEmpty()) budgetSide = null;
            db.update("""
                    INSERT INTO strategy_execution(
                        execution_id, user_id, strategy_id, strategy_version, signal_id, prediction_id,
                        order_id, trade_seq, instrument_id, tier_key, budget_side, link_kind, side, qty, price_fen,
                        fee_fen, trade_date, corrected_from_id, created_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    id, owner.toString(), input.strategyId(), ver, input.signalId(), input.predictionId(),
                    input.orderId(), input.tradeSeq(), resolvedInstrument, resolvedTier, budgetSide, linkKind,
                    input.side(), input.qty(), input.priceFen(), input.feeFen(),
                    Date.valueOf(tradeDate), input.correctedFromId(), now);
            if (resolvedInstrument != null) {
                rebuilder.rebuildForInstrument(owner.toString(), input.strategyId(), resolvedInstrument, clock.instant());
                rebuilder.updateRuntimeOnFill(owner.toString(), input.strategyId(), resolvedInstrument, input.side(), tradeDate, clock.instant());
            } else {
                rebuildPlanProgress(owner.toString(), input.strategyId(), s.bucket(), tradeDate);
            }
            return new ExecutionView(id, input.strategyId(), ver, input.signalId(), input.predictionId(),
                    input.orderId(), input.tradeSeq(), linkKind, input.side(), input.qty(), input.priceFen(),
                    input.feeFen(), tradeDate, input.correctedFromId(), clock.instant(), budgetSide);
        });
    }

    public List<ExecutionView> listExecutions(UUID owner, String strategyId) {
        String sql = strategyId == null || strategyId.isBlank()
                ? "SELECT execution_id, strategy_id, strategy_version, signal_id, prediction_id, order_id, trade_seq, link_kind, side, qty, price_fen, fee_fen, trade_date, corrected_from_id, created_at, budget_side FROM strategy_execution WHERE user_id=? ORDER BY trade_date DESC, created_at DESC LIMIT 200"
                : "SELECT execution_id, strategy_id, strategy_version, signal_id, prediction_id, order_id, trade_seq, link_kind, side, qty, price_fen, fee_fen, trade_date, corrected_from_id, created_at, budget_side FROM strategy_execution WHERE user_id=? AND strategy_id=? ORDER BY trade_date DESC, created_at DESC LIMIT 200";
        Object[] args = strategyId == null || strategyId.isBlank()
                ? new Object[]{owner.toString()} : new Object[]{owner.toString(), strategyId.trim()};
        return db.query(sql, (rs, n) -> new ExecutionView(
                rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), (Integer) rs.getObject(7), rs.getString(8), rs.getInt(9),
                rs.getLong(10), rs.getLong(11), rs.getLong(12),
                rs.getObject(13, LocalDate.class), rs.getString(14),
                rs.getTimestamp(15) == null ? null : rs.getTimestamp(15).toInstant(),
                rs.getString(16)
        ), args);
    }

    /** 31 重放成交记录重建计划进度，避免累加漂移；C06 为混合策略附带左右侧独立预算快照。 */
    public List<PlanProgressView> listPlans(UUID owner, String strategyId) {
        var hybridByStrat = new HashMap<String, StrategyHybridBudget.HybridBudgetSnapshot>();
        for (var s : listStrategies(owner)) {
            if (strategyId != null && !strategyId.isBlank() && !strategyId.trim().equals(s.strategyId())) continue;
            var ep = s.entryPlan();
            if (ep != null && "HYBRID".equals(ep.entryBias()) && ep.leftBudgetPct() != null && ep.rightBudgetPct() != null) {
                long effBudget = Math.max(0L, ep.budgetFen());
                if ("TRANCHE".equals(ep.planKind()) && ep.tranche() != null && ep.tranche().budgetFen() > 0) {
                    effBudget = ep.tranche().budgetFen();
                } else if ("GRID".equals(ep.planKind()) && ep.grid() != null && ep.grid().totalBudgetCapFen() > 0) {
                    effBudget = ep.grid().totalBudgetCapFen();
                }
                hybridByStrat.put(s.strategyId(), rebuilder.loadHybridBudget(
                        owner.toString(), s.strategyId(), effBudget, ep.leftBudgetPct(), ep.rightBudgetPct()));
            }
        }
        String sql = strategyId == null || strategyId.isBlank()
                ? "SELECT strategy_id, instrument_id, bucket, plan_kind, budget_fen, filled_cost_fen, reserved_fen, initial_hold_qty, executed_levels_json, peak_close_fen, first_fill_date, status FROM strategy_position_plan WHERE user_id=? AND status<>'ARCHIVED' ORDER BY strategy_id, instrument_id"
                : "SELECT strategy_id, instrument_id, bucket, plan_kind, budget_fen, filled_cost_fen, reserved_fen, initial_hold_qty, executed_levels_json, peak_close_fen, first_fill_date, status FROM strategy_position_plan WHERE user_id=? AND strategy_id=? AND status<>'ARCHIVED' ORDER BY instrument_id";
        Object[] args = strategyId == null || strategyId.isBlank()
                ? new Object[]{owner.toString()} : new Object[]{owner.toString(), strategyId.trim()};
        return db.query(sql, (rs, n) -> {
            String sid = rs.getString(1);
            long budget = rs.getLong(5);
            long filled = rs.getLong(6);
            long reserved = rs.getLong(7);
            return new PlanProgressView(
                    sid, rs.getString(2), rs.getString(3), rs.getString(4),
                    budget, filled, reserved, Math.max(0L, budget - filled - reserved),
                    rs.getLong(8),
                    decode(rs.getString(9), new TypeReference<List<String>>() {}),
                    rs.getObject(10) == null ? null : rs.getLong(10),
                    rs.getObject(11, LocalDate.class),
                    rs.getString(12),
                    hybridByStrat.get(sid)
            );
        }, args);
    }

    public record SnapshotInputBundle(String marketVersionId, Map<String, Long> closePriceFenByStock, boolean settlementPending) {}

    public SnapshotInputBundle prepareSnapshotInputs(UUID owner, String strategyId, LocalDate requestedDate) {
        LocalDate reviewDate = StrategyReviewSnapshotService.resolveReviewDate(clock, requestedDate);
        var cutoffUtc = StrategyReviewSnapshotService.exclusiveCutoffUtc(reviewDate);
        getStrategy(owner, strategyId);
        var stocks = new LinkedHashSet<>(db.queryForList("""
                SELECT DISTINCT COALESCE(e.instrument_id, sg.instrument_id)
                FROM strategy_execution e
                LEFT JOIN strategy_signal sg ON sg.user_id=e.user_id AND sg.signal_id=e.signal_id
                WHERE e.user_id=? AND e.strategy_id=? AND e.trade_date<=? AND e.created_at<?
                  AND NOT EXISTS (SELECT 1 FROM strategy_execution c
                    WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id
                      AND c.trade_date<=? AND c.created_at<?)
                """, String.class, owner.toString(), strategyId, reviewDate, cutoffUtc, reviewDate, cutoffUtc));
        var closeMap = new LinkedHashMap<String, Long>();
        var versions = new java.util.TreeSet<String>();
        for (String code : stocks) {
            if (code == null || !code.matches("(SH|SZ)[0-9]{6}")) continue;
            var q = fetchEffectiveQuote(code, reviewDate);
            if (reviewDate.equals(q.tradeDate()) && "AVAILABLE".equals(q.state())
                    && q.closeFen() != null && q.closeFen() > 0L) {
                closeMap.put(code, q.closeFen());
                if (q.versionId() != null && !q.versionId().isBlank()) versions.add(q.versionId());
            }
        }
        Integer pending = db.queryForObject("""
                SELECT COUNT(*) FROM simulation_order
                WHERE user_id=? AND strategy_id=? AND created_at<?
                  AND (target_date IS NULL OR target_date<=?)
                  AND (status IN ('PENDING','NEEDS_REVIEW') OR updated_at>=?)
                """, Integer.class, owner.toString(), strategyId, cutoffUtc, reviewDate, cutoffUtc);
        String ver = versions.isEmpty() ? null : String.join(",", versions);
        return new SnapshotInputBundle(ver, closeMap, pending != null && pending > 0);
    }

    public ThesisReviewView addThesisReview(UUID owner, ThesisReviewInput input) {
        if (input == null || input.strategyId() == null || input.instrumentId() == null
                || !input.instrumentId().matches("(SH|SZ)[0-9]{6}")) {
            throw invalid("复核参数无效");
        }
        if (input.expectedHoldDays() < 1 || input.expectedHoldDays() > 750) {
            throw invalid("预期持有期限需在 1 至 750 个交易日之间");
        }
        if (!DECISIONS.contains(input.decision())) throw invalid("复核决定无效");
        return tx.execute(txStatus -> {
            lockAccount(owner);
            StrategySummary cur = getStrategy(owner, input.strategyId());
            if ("ARCHIVED".equals(cur.status())) {
                throw new BusinessException("STRATEGY_ARCHIVED", "归档策略只读，不能新增持有逻辑复核", HttpStatus.CONFLICT);
            }
            String id = UUID.randomUUID().toString();
            Instant now = clock.instant();
            LocalDateTime ts = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
            List<String> reasons = input.buyReasons() == null ? List.of() : input.buyReasons();
            db.update("""
                    INSERT INTO strategy_thesis_review(
                        review_id, user_id, strategy_id, instrument_id, buy_reasons_json,
                        expected_hold_days, invalidation_note, next_review_date, decision, user_note, created_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    id, owner.toString(), input.strategyId(), input.instrumentId(), encode(reasons),
                    input.expectedHoldDays(), safeText(input.invalidationNote(), 300),
                    input.nextReviewDate() == null ? null : Date.valueOf(input.nextReviewDate()),
                    input.decision(), safeText(input.userNote(), 500), ts);
            db.update("""
                    INSERT INTO strategy_runtime_state(user_id, strategy_id, instrument_id, consecutive_losses, next_review_date, updated_at)
                    VALUES (?,?,?,0,?,?)
                    ON DUPLICATE KEY UPDATE next_review_date=VALUES(next_review_date), updated_at=VALUES(updated_at)
                    """, owner.toString(), input.strategyId(), input.instrumentId(),
                    input.nextReviewDate() == null ? null : Date.valueOf(input.nextReviewDate()), ts);
            return new ThesisReviewView(id, input.strategyId(), input.instrumentId(), reasons,
                    input.expectedHoldDays(), safeText(input.invalidationNote(), 300),
                    input.nextReviewDate(), input.decision(), safeText(input.userNote(), 500), now);
        });
    }

    public List<ThesisReviewView> listThesisReviews(UUID owner, String strategyId) {
        return db.query("""
                SELECT review_id, strategy_id, instrument_id, buy_reasons_json, expected_hold_days,
                       invalidation_note, next_review_date, decision, user_note, created_at
                FROM strategy_thesis_review
                WHERE user_id = ? AND strategy_id = ?
                ORDER BY created_at DESC LIMIT 50
                """, (rs, n) -> new ThesisReviewView(
                rs.getString(1), rs.getString(2), rs.getString(3),
                decode(rs.getString(4), new TypeReference<List<String>>() {}),
                rs.getInt(5), rs.getString(6), rs.getObject(7, LocalDate.class),
                rs.getString(8), rs.getString(9),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant()
        ), owner.toString(), strategyId);
    }

    /** 34 策略执行统计：按股票分别核算含费移动加权成本、排除已被更正记录、盈亏比=平均盈利÷平均亏损绝对值。 */
    public StrategyStatsView computeStats(UUID owner, String strategyId) {
        getStrategy(owner, strategyId);
        List<String> triggeredSignalIds = db.queryForList(
                "SELECT signal_id FROM strategy_signal WHERE user_id=? AND strategy_id=? AND status='TRIGGERED'",
                String.class, owner.toString(), strategyId);
        Set<String> validTriggeredSet = new LinkedHashSet<>(triggeredSignalIds);
        int triggers = validTriggeredSet.size();
        // Query all non-superseded executions with resolved instrumentId (no silent LIMIT 200).
        record ExecRow(String inst, String signalId, int side, long qty, long priceFen, long feeFen, LocalDate tradeDate, Instant createdAt) {}
        List<ExecRow> execs = db.query("""
                SELECT COALESCE(e.instrument_id, sg.instrument_id, 'UNKNOWN'), e.signal_id,
                       e.side, e.qty, e.price_fen, e.fee_fen, e.trade_date, e.created_at
                FROM strategy_execution e
                LEFT JOIN strategy_signal sg ON sg.user_id=e.user_id AND sg.signal_id=e.signal_id
                WHERE e.user_id=? AND e.strategy_id=?
                  AND NOT EXISTS (
                      SELECT 1 FROM strategy_execution c
                      WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id
                  )
                ORDER BY e.trade_date, e.created_at
                """, (rs, n) -> new ExecRow(
                rs.getString(1), rs.getString(2), rs.getInt(3), rs.getLong(4),
                rs.getLong(5), rs.getLong(6), rs.getObject(7, LocalDate.class),
                rs.getTimestamp(8) == null ? Instant.EPOCH : rs.getTimestamp(8).toInstant()
        ), owner.toString(), strategyId);

        Set<String> executedSignals = new LinkedHashSet<>();
        long totalFees = 0L;
        long realizedPnl = 0L;
        long grossWin = 0L;
        long grossLoss = 0L;
        int closed = 0;
        int wins = 0;
        int losses = 0;
        long holdDaysSum = 0L;
        var heldByStock = new HashMap<String, Long>();
        var costByStock = new HashMap<String, Long>();
        var firstBuyByStock = new HashMap<String, LocalDate>();

        for (ExecRow e : execs) {
            if (e.signalId() != null && validTriggeredSet.contains(e.signalId())) {
                executedSignals.add(e.signalId());
            }
            totalFees += e.feeFen();
            long heldQty = heldByStock.getOrDefault(e.inst(), 0L);
            long costTotal = costByStock.getOrDefault(e.inst(), 0L);
            if (e.side() > 0) {
                heldByStock.put(e.inst(), heldQty + e.qty());
                costByStock.put(e.inst(), costTotal + e.qty() * e.priceFen() + e.feeFen());
                firstBuyByStock.putIfAbsent(e.inst(), e.tradeDate());
            } else if (heldQty > 0) {
                long sold = Math.min(heldQty, e.qty());
                long allocatedCost = BigDecimal.valueOf(costTotal)
                        .multiply(BigDecimal.valueOf(sold))
                        .divide(BigDecimal.valueOf(heldQty), 0, RoundingMode.HALF_UP)
                        .longValueExact();
                long proceeds = sold * e.priceFen() - e.feeFen();
                long pnl = proceeds - allocatedCost;
                realizedPnl += pnl;
                if (pnl > 0) {
                    grossWin += pnl;
                } else if (pnl < 0) {
                    grossLoss += -pnl;
                }
                long remaining = heldQty - sold;
                if (remaining == 0L) {
                    closed++;
                    if (pnl > 0) wins++;
                    else if (pnl < 0) losses++;
                    LocalDate firstBuy = firstBuyByStock.remove(e.inst());
                    if (firstBuy != null && e.tradeDate() != null) {
                        holdDaysSum += Math.max(0L, java.time.temporal.ChronoUnit.DAYS.between(firstBuy, e.tradeDate()));
                    }
                    heldByStock.remove(e.inst());
                    costByStock.remove(e.inst());
                } else {
                    heldByStock.put(e.inst(), remaining);
                    costByStock.put(e.inst(), Math.max(0L, costTotal - allocatedCost));
                    if (pnl > 0) wins++;
                    else if (pnl < 0) losses++;
                    closed++;
                    LocalDate firstBuy = firstBuyByStock.get(e.inst());
                    if (firstBuy != null && e.tradeDate() != null) {
                        holdDaysSum += Math.max(0L, java.time.temporal.ChronoUnit.DAYS.between(firstBuy, e.tradeDate()));
                    }
                }
            }
        }
        String execRate = triggers == 0 ? "样本不足"
                : BigDecimal.valueOf(executedSignals.size() * 100L)
                        .divide(BigDecimal.valueOf(triggers), 2, RoundingMode.HALF_UP).toPlainString() + "%";
        String winRate = closed == 0 ? "样本不足"
                : BigDecimal.valueOf(wins * 100L)
                        .divide(BigDecimal.valueOf(closed), 2, RoundingMode.HALF_UP).toPlainString() + "%";
        String profitLossRatio;
        if (losses == 0 || grossLoss == 0L) {
            profitLossRatio = (wins > 0 && grossWin > 0L) ? "仅盈利样本" : "样本不足";
        } else if (wins == 0 || grossWin == 0L) {
            profitLossRatio = "0.00";
        } else {
            BigDecimal avgWin = BigDecimal.valueOf(grossWin).divide(BigDecimal.valueOf(wins), 6, RoundingMode.HALF_UP);
            BigDecimal avgLoss = BigDecimal.valueOf(grossLoss).divide(BigDecimal.valueOf(losses), 6, RoundingMode.HALF_UP);
            profitLossRatio = avgWin.divide(avgLoss, 2, RoundingMode.HALF_UP).toPlainString();
        }
        String avgHold = closed == 0 ? "样本不足"
                : BigDecimal.valueOf(holdDaysSum).divide(BigDecimal.valueOf(closed), 1, RoundingMode.HALF_UP).toPlainString() + " 天";
        return new StrategyStatsView(
                strategyId, triggers, executedSignals.size(), execRate,
                closed, wins, winRate, profitLossRatio, avgHold, totalFees, realizedPnl,
                "仅统计关联到本策略且未更正的模拟成交流水（按股票独立核算含费成本）；若同一持仓被多策略共享，请以模拟账户总盈亏为准，不重复累计。"
        );
    }

    /** 38 估值止盈数据能力核查：如实披露 Baostock 已返回历史 PE/PB 但未回填，且缺少股息率与行业历史中位。 */
    public ValuationCapabilityView valuationCapability() {
        return new ValuationCapabilityView(
                "BLOCKED_BY_DATA",
                "估值止盈当前尚未开放自动分位触发：Baostock 虽提供历史 peTTM/pbMRQ，但现库仅落库单日点时快照，且缺少股息率与历史行业估值中位。",
                List.of(
                        "stock_valuation_snapshot 已支持沪深 A 股单日点时 pe_ttm 与 pb_mrq（来源 baostock）",
                        "algorithm/app/market/providers.py 查询字段已含 peTTM 与 pbMRQ（目前仅保留最后交易日）"
                ),
                List.of(
                        "需扩展 providers.py 与入库逻辑以回填连续多年历史 PE/PB 序列并排除负盈利畸变",
                        "当前 Baostock/AKShare 脚本未提供股息率字段与历史行业估值中位对照数据",
                        "在真实历史序列与字段补齐验收前，保持阻断状态避免伪造分位"
                )
        );
    }

    /** 37 AI 解释：先生成确定性规则事实摘要；用户显式确认 consent 后调用预测服务 MaaS 接口生成落地解读。 */
    public ExplanationPreview buildExplanationPreview(UUID owner, String targetType, String targetId, boolean consent) {
        if ("REVIEW_SNAPSHOT".equals(targetType)) {
            throw invalid("历史复盘快照解释必须通过快照编号与修订号绑定接口生成，严禁回退至实时统计");
        }
        if (!Set.of("SIGNAL", "STRATEGY", "RISK").contains(targetType == null ? "" : targetType)) {
            throw invalid("解释对象类型仅支持 SIGNAL、STRATEGY、RISK 或 REVIEW_SNAPSHOT");
        }
        String summary;
        var facts = new LinkedHashMap<String, String>();
        if ("SIGNAL".equals(targetType) || "RISK".equals(targetType)) {
            SignalView sig = db.query("""
                    SELECT signal_id, strategy_id, strategy_version, instrument_id, trade_date,
                           direction, tier_key, status, read_state, suggested_qty, reference_price_fen,
                           evidence_json, data_version_id, revision_reason, notify_in_app_status,
                           notify_email_status, notify_email_attempts, created_at
                    FROM strategy_signal WHERE user_id=? AND signal_id=?
                    """, (rs, n) -> mapSignal(rs), owner.toString(), targetId)
                    .stream().findFirst()
                    .orElseThrow(() -> new BusinessException("RESOURCE_NOT_FOUND", "未找到该策略信号", HttpStatus.NOT_FOUND));
            String refPrice = sig.referencePriceFen() == null ? "—"
                    : BigDecimal.valueOf(sig.referencePriceFen()).movePointLeft(2).toPlainString() + " 元";
            summary = String.format("标的 %s · 日期 %s · 方向 %s · 状态 %s · 策略版本 v%d · 建议数量 %d 股 · 参考价 %s",
                    sig.instrumentId(), sig.tradeDate(), sig.direction(), sig.status(), sig.strategyVersion(),
                    sig.suggestedQty(), refPrice);
            facts.put("TARGET", sig.instrumentId());
            facts.put("TRADE_DATE", String.valueOf(sig.tradeDate()));
            facts.put("STATUS", sig.status() + "（" + sig.direction() + "，v" + sig.strategyVersion() + "）");
            facts.put("SUMMARY", String.valueOf(sig.evidence().getOrDefault("conditionSummary", summary)));
            facts.put("CONDITIONS", safeText(String.valueOf(sig.evidence().getOrDefault("orderedReasons", sig.evidence().getOrDefault("conditionDetails", "—"))), 280));
            facts.put("RISK_LIMITS", safeText(String.valueOf(sig.evidence().getOrDefault("restrictions", sig.evidence().getOrDefault("riskNotes", "无阻断"))), 220));
            facts.put("DATA_VERSION", sig.dataVersionId() == null ? "未记录" : sig.dataVersionId());
            facts.put("PRICE_AND_QTY", "参考价 " + refPrice + "，建议数量 " + sig.suggestedQty() + " 股");
            facts.put("LIMIT", "以上为收盘后确定性规则结果，仅供模拟复盘参考，不构成投资建议，不改变数量或下单");
        } else {
            StrategyStatsView stats = computeStats(owner, targetId);
            String pnl = BigDecimal.valueOf(stats.realizedPnlFen()).movePointLeft(2).toPlainString();
            String fees = BigDecimal.valueOf(stats.totalFeesFen()).movePointLeft(2).toPlainString();
            summary = String.format("触发 %d 次 · 已执行 %d 次（执行率 %s）· 已平仓 %d 笔（胜率 %s）· 已实现盈亏 %s 元 · 累计费用 %s 元",
                    stats.triggerCount(), stats.executedCount(), stats.executionRatePct(),
                    stats.closedTrades(), stats.winRatePct(), pnl, fees);
            facts.put("TARGET", "策略 " + targetId.substring(0, 8));
            facts.put("TRADE_DATE", LocalDate.now(clock).toString());
            facts.put("STATUS", "触发 " + stats.triggerCount() + " 次 / 已执行 " + stats.executedCount() + " 次");
            facts.put("TRIGGER_SUMMARY", "规则触发 " + stats.triggerCount() + " 次，用户确认并成交信号 " + stats.executedCount() + " 条");
            facts.put("FEE_AND_PNL", stats.closedTrades() == 0
                    ? "当前尚无平仓成交记录（禁止给出盈利结论），累计费用 " + fees + " 元"
                    : "已实现净盈亏 " + pnl + " 元，累计费用 " + fees + " 元，盈亏比 " + stats.profitFactor());
            facts.put("SUMMARY", "执行率 " + stats.executionRatePct() + "，平仓胜率 " + stats.winRatePct() + "；相关性不等于因果关系");
            facts.put("LIMIT", stats.attributionNote());
        }
        if (!consent) {
            return new ExplanationPreview(targetType, targetId, summary, predictionClient != null && !internalToken.isBlank(),
                    true, "请先核对上方事实摘要，再点击下方按钮确认发起 AI 解释；未确认前不向外发送个人持仓或策略信息。",
                    "AWAITING_CONSENT", null, List.of());
        }
        if (predictionClient == null || internalToken.isBlank()) {
            return new ExplanationPreview(targetType, targetId, summary, false, false,
                    "当前环境未配置内部 AI 解释连接，请参考上方确定性规则事实摘要。",
                    "NOT_CONFIGURED", null, List.of());
        }
        try {
            var resp = predictionClient.generateExplanation(
                    new StrategyPredictionClient.ExplainRequest(true, targetType, targetId, facts), internalToken);
            if (resp != null && "OK".equals(resp.code()) && resp.data() != null) {
                var d = resp.data();
                return new ExplanationPreview(targetType, targetId, summary, d.enabled(), false,
                        d.message(), d.status(), d.model(), d.paragraphs() == null ? List.of() : d.paragraphs());
            }
        } catch (RuntimeException err) {
            // Fall through to honest unavailable fallback without discarding deterministic summary.
        }
        return new ExplanationPreview(targetType, targetId, summary, true, false,
                "外部 AI 解读暂不可用，请参考上方确定性规则事实摘要。",
                "UNAVAILABLE", null, List.of());
    }

    private void rebuildPlanProgress(String userId, String strategyId, String bucket, LocalDate fillDate) {
        var rows = db.query("""
                SELECT side, qty, price_fen, fee_fen, trade_date
                FROM strategy_execution
                WHERE user_id=? AND strategy_id=?
                ORDER BY trade_date, created_at
                """, (rs, n) -> new Object[]{rs.getInt(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getObject(5, LocalDate.class)},
                userId, strategyId);
        long filledBuyCost = 0L;
        for (Object[] r : rows) {
            if ((int) r[0] > 0) filledBuyCost += (long) r[1] * (long) r[2] + (long) r[3];
        }
        db.update("""
                UPDATE strategy_position_plan
                SET filled_cost_fen=?, first_fill_date=COALESCE(first_fill_date, ?), updated_at=?
                WHERE user_id=? AND strategy_id=?
                """, filledBuyCost, fillDate == null ? null : Date.valueOf(fillDate),
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), userId, strategyId);
    }

    private void seedThesisReviewDates(String userId, String strategyId, List<String> targets,
                                       LocalDate nextReviewDate, LocalDateTime now) {
        if (targets.isEmpty() || nextReviewDate == null) return;
        for (String code : targets) {
            db.update("""
                    INSERT INTO strategy_runtime_state(user_id, strategy_id, instrument_id, consecutive_losses, next_review_date, updated_at)
                    VALUES (?,?,?,0,?,?)
                    ON DUPLICATE KEY UPDATE next_review_date=COALESCE(next_review_date, VALUES(next_review_date)), updated_at=VALUES(updated_at)
                    """, userId, strategyId, code, Date.valueOf(nextReviewDate), now);
        }
    }

    private void seedPlans(String userId, String strategyId, String bucket, EntryPlanConfig entry,
                           List<String> targets, LocalDateTime now) {
        if (targets.isEmpty()) return;
        long effectiveBudget = Math.max(0L, entry.budgetFen());
        if ("TRANCHE".equals(entry.planKind()) && entry.tranche() != null && entry.tranche().budgetFen() > 0) {
            effectiveBudget = entry.tranche().budgetFen();
        } else if ("GRID".equals(entry.planKind()) && entry.grid() != null && entry.grid().totalBudgetCapFen() > 0) {
            effectiveBudget = entry.grid().totalBudgetCapFen();
        }
        for (String code : targets) {
            db.update("""
                    INSERT INTO strategy_position_plan(
                        user_id, strategy_id, instrument_id, bucket, plan_kind,
                        budget_fen, filled_cost_fen, reserved_fen, initial_hold_qty,
                        executed_levels_json, status, revision, updated_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE
                        bucket=VALUES(bucket),
                        plan_kind=VALUES(plan_kind),
                        budget_fen=VALUES(budget_fen),
                        status=CASE WHEN status='ARCHIVED' THEN 'ARCHIVED' ELSE 'ACTIVE' END,
                        updated_at=VALUES(updated_at)
                    """, userId, strategyId, code, bucket, entry.planKind(),
                    effectiveBudget, 0L, 0L, 0L, "[]", "ACTIVE", 0L, now);
        }
    }

    static void validateWrite(StrategyWriteInput input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().trim().length() > 80) {
            throw invalid("策略名称需为 1 至 80 个字符");
        }
        if (input.scopeType() == null || !SCOPES.contains(input.scopeType())) throw invalid("策略适用范围无效");
        if (input.bucket() == null || !BUCKETS.contains(input.bucket())) throw invalid("资金层级无效");
        if (input.status() != null && !STATUSES.contains(input.status())) throw invalid("策略状态无效");
        if ("INSTRUMENTS".equals(input.scopeType())) {
            var targets = normalizeTargets(input.targetIds());
            if (targets.isEmpty()) throw invalid("指定股票范围至少需要选择一只沪深 A 股");
        }
        if (input.entryPlan() == null || input.exitPlan() == null || input.riskLimits() == null) {
            throw invalid("买入计划、卖出计划和风险限制不能为空");
        }
        var ep = input.entryPlan();
        if (!Set.of("TRANCHE", "GRID", "DCA", "SINGLE").contains(ep.planKind())) {
            throw invalid("建仓计划类型无效");
        }
        if (ep.budgetFen() < 0) throw invalid("计划预算不能为负数");
        if (ep.entryBias() != null && !Set.of("LEFT", "RIGHT", "HYBRID").contains(ep.entryBias())) {
            throw invalid("建仓偏向仅支持 LEFT（左侧）、RIGHT（右侧）或 HYBRID（混合）");
        }
        if (ep.leftBudgetPct() != null && (ep.leftBudgetPct() < 0 || ep.leftBudgetPct() > 100)) {
            throw invalid("左侧预算比例须在 0 至 100 之间");
        }
        if (ep.rightBudgetPct() != null && (ep.rightBudgetPct() < 0 || ep.rightBudgetPct() > 100)) {
            throw invalid("右侧预算比例须在 0 至 100 之间");
        }
        if ("HYBRID".equals(ep.entryBias())) {
            if (ep.leftBudgetPct() == null || ep.rightBudgetPct() == null) {
                throw invalid("混合建仓必须同时指定左侧与右侧预算比例");
            }
            if (ep.leftBudgetPct() + ep.rightBudgetPct() > 100) {
                throw invalid("左右侧预算比例之和不能超过 100%（未分配部分不自动挪给任一侧）");
            }
        }
        if ("TRANCHE".equals(ep.planKind())) {
            var t = ep.tranche();
            if (t == null || t.tranchePcts() == null || t.tranchePcts().isEmpty()) {
                throw invalid("分批建仓必须配置各批占比");
            }
            if (t.budgetFen() <= 0 && ep.budgetFen() <= 0) {
                throw invalid("分批建仓预算必须大于 0");
            }
            if (t.minIntervalDays() < 0) throw invalid("分批最小间隔天数不能为负数");
            int sum = 0;
            for (Integer p : t.tranchePcts()) {
                if (p == null || p <= 0) throw invalid("分批建仓每档占比必须为正整数");
                sum += p;
            }
            if (sum != 100) throw invalid("分批建仓各批占比合计须等于 100%");
        }
        if ("GRID".equals(ep.planKind())) {
            var g = ep.grid();
            if (g == null) throw invalid("网格买入必须配置网格参数");
            if (!Set.of("AMOUNT", "RATIO").contains(g.spacingMode())) throw invalid("网格间距方式无效");
            if (g.basePriceFen() <= 0 || g.spacingValue() <= 0 || g.maxLevels() < 1 || g.maxLevels() > 20
                    || g.perLevelBudgetFen() <= 0 || g.totalBudgetCapFen() <= 0) {
                throw invalid("网格基准价、档距、档数（1-20）、单档金额和总预算上限均须为正数");
            }
            if (g.floorPriceFen() < 0 || g.floorPriceFen() >= g.basePriceFen()) {
                throw invalid("网格价格下限需非负且低于基准价格");
            }
            if ("RATIO".equals(g.spacingMode()) && g.spacingValue() * g.maxLevels() >= 10_000L) {
                throw invalid("网格最大档数与比例间距乘积须小于 100%");
            }
        }
        if ("DCA".equals(ep.planKind())) {
            var d = ep.dca();
            if (d == null || !Set.of("WEEKLY", "MONTHLY", "EVERY_N_DAYS").contains(d.frequency())
                    || !Set.of("AMOUNT", "QTY").contains(d.amountMode())
                    || d.intervalValue() < 1 || d.fixedValue() <= 0 || d.startDate() == null) {
                throw invalid("定期定额周期、方式、间隔、投入值或开始日期无效");
            }
            if (d.endDate() != null && d.endDate().isBefore(d.startDate())) {
                throw invalid("定投结束日期不能早于开始日期");
            }
        }
        var ex = input.exitPlan();
        if (ex.fixedTakeProfitPct() != null && ex.fixedTakeProfitPct() <= 0) {
            throw invalid("固定止盈比例必须大于 0%");
        }
        if (ex.fixedTakeProfitSellPct() != null && (ex.fixedTakeProfitSellPct() < 1 || ex.fixedTakeProfitSellPct() > 100)) {
            throw invalid("固定止盈卖出比例须在 1% 至 100% 之间");
        }
        if (ex.fixedStopLossPct() != null && ex.fixedStopLossPct() <= 0) {
            throw invalid("固定止损幅度必须填写正数（例如 8 表示收益率 ≤ −8%）");
        }
        if (ex.fixedStopLossPriceFen() != null && ex.fixedStopLossPriceFen() <= 0) {
            throw invalid("固定止损价格必须大于 0");
        }
        if (ex.maxLossAmountFen() != null && ex.maxLossAmountFen() <= 0) {
            throw invalid("单股最大亏损金额必须大于 0");
        }
        if (ex.trailingDrawdownPct() != null && (ex.trailingDrawdownPct() <= 0 || ex.trailingDrawdownPct() >= 100)) {
            throw invalid("移动止盈回撤比例须在 1% 至 99% 之间");
        }
        if (ex.tieredTakeProfit() != null && !ex.tieredTakeProfit().isEmpty()) {
            int sellSum = 0;
            for (TakeProfitTier tier : ex.tieredTakeProfit()) {
                if (tier == null || tier.profitPct() <= 0 || (!tier.sellRemaining() && (tier.sellPct() <= 0 || tier.sellPct() > 100))) {
                    throw invalid("分批止盈每档目标收益率与卖出比例须为正数");
                }
                if (!tier.sellRemaining()) sellSum += tier.sellPct();
            }
            if (sellSum > 100) throw invalid("分批止盈固定档位卖出比例合计不能超过 100%");
        }
        var rl = input.riskLimits();
        if (rl.maxTotalPositionPct() < 1 || rl.maxTotalPositionPct() > 100
                || rl.maxSingleStockPct() < 1 || rl.maxSingleStockPct() > 100
                || rl.minCashReservePct() < 0 || rl.minCashReservePct() > 100) {
            throw invalid("仓位与现金保留百分比需在合理范围内");
        }
        if (rl.maxTotalPositionPct() + rl.minCashReservePct() > 100) {
            throw invalid("总仓位上限与最低现金保留之和不能超过 100%");
        }
        if (rl.maxSingleStockPct() > rl.maxTotalPositionPct()) {
            throw invalid("单股仓位上限不能高于总仓位上限");
        }
        if (rl.maxIndustryPct() != null && (rl.maxIndustryPct() < 1 || rl.maxIndustryPct() > 100)) {
            throw invalid("行业仓位上限须在 1% 至 100% 之间");
        }
        if (rl.cooldownTradingDays() < 0) {
            throw invalid("策略冷却天数不能为负数");
        }
        try {
            StrategyConditionEvaluator.validateTree(input.conditionTree());
        } catch (IllegalArgumentException error) {
            throw invalid(error.getMessage());
        }
    }

    private static List<String> normalizeTargets(List<String> raw) {
        if (raw == null) return List.of();
        var set = new LinkedHashSet<String>();
        for (String id : raw) {
            if (id == null) continue;
            String clean = id.trim().toUpperCase();
            if (!clean.matches("(SH|SZ)[0-9]{6}")) throw invalid("标的仅支持沪深 A 股代码：" + clean);
            set.add(clean);
        }
        return List.copyOf(set);
    }

    private void lockAccount(UUID owner) {
        var rows = db.query("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",
                (rs, n) -> rs.getString(1), owner.toString());
        if (rows.isEmpty()) throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
    }

    private StrategySummary mapSummary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StrategySummary(
                rs.getString(1), rs.getString(2), rs.getString(3),
                decode(rs.getString(4), new TypeReference<List<String>>() {}),
                rs.getString(5), rs.getString(6), rs.getInt(7), rs.getLong(8),
                rs.getString(9), rs.getString(10),
                decode(rs.getString(11), new TypeReference<EntryPlanConfig>() {}),
                decode(rs.getString(12), new TypeReference<ExitPlanConfig>() {}),
                decode(rs.getString(13), new TypeReference<RiskLimitsConfig>() {}),
                decode(rs.getString(14), new TypeReference<ConditionTree>() {}),
                rs.getString(15) == null ? null : decode(rs.getString(15), new TypeReference<HoldThesisConfig>() {}),
                rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant(),
                rs.getTimestamp(17) == null ? null : rs.getTimestamp(17).toInstant()
        );
    }

    private SignalView mapSignal(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new SignalView(
                rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7),
                rs.getString(8), rs.getString(9), rs.getLong(10),
                rs.getObject(11) == null ? null : rs.getLong(11),
                decode(rs.getString(12), new TypeReference<Map<String, Object>>() {}),
                rs.getString(13), rs.getString(14), rs.getString(15),
                rs.getString(16), rs.getInt(17),
                rs.getTimestamp(18) == null ? null : rs.getTimestamp(18).toInstant()
        );
    }

    private String encode(Object v) {
        try {
            return json.writeValueAsString(v);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Serialize strategy failed", e);
        }
    }

    private <T> T decode(String raw, TypeReference<T> type) {
        try {
            return json.readValue(raw, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Parse strategy failed", e);
        }
    }

    private static String safeText(String s, int max) {
        if (s == null) return null;
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : (trimmed.length() > max ? trimmed.substring(0, max) : trimmed);
    }

    private static BusinessException invalid(String msg) {
        return new BusinessException("STRATEGY_INVALID", msg, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
