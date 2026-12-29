package com.aistock.user.strategy;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 策略计划进度与运行状态原子重建器（30—31、06—08、12—13、16、21）：
 * 仅从当前有效成交记录与未完成模拟委托重算，保证撤单/失效/成交/更正后无累加漂移。
 */
@Component
public class StrategyPlanRebuilder {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public StrategyPlanRebuilder(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public LocalDate loadSignalTradeDate(String userId, String strategyId, String signalId) {
        if (strategyId == null || strategyId.isBlank() || signalId == null || signalId.isBlank()) return null;
        var rows = db.query(
                "SELECT trade_date FROM strategy_signal WHERE user_id=? AND strategy_id=? AND signal_id=?",
                (rs, n) -> rs.getObject(1, LocalDate.class), userId, strategyId, signalId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * B01—B06 在模拟委托事务锁内复核策略状态、版本、信号时效、方向/标的匹配、防重复下单及策略预算上限。
     * 返回解析后的 strategyVersion；任一校验失败抛出明确业务异常，避免产生孤立冻结。
     */
    public int validateOrderLink(
            String userId,
            String strategyId,
            String signalId,
            String instrumentId,
            int side,
            long reserveCashFen,
            LocalDate today,
            Instant now,
            List<LocalDate> confirmedOpenDates,
            boolean calendarCoversThroughToday) {
        return validateOrderLink(userId, strategyId, signalId, instrumentId, side, 0L,
                reserveCashFen, today, now, confirmedOpenDates, calendarCoversThroughToday);
    }

    public int validateOrderLink(
            String userId,
            String strategyId,
            String signalId,
            String instrumentId,
            int side,
            long qty,
            long reserveCashFen,
            LocalDate today,
            Instant now,
            List<LocalDate> confirmedOpenDates,
            boolean calendarCoversThroughToday) {
        return validateOrderLink(userId, strategyId, signalId, instrumentId, side, qty,
                reserveCashFen, today, now, confirmedOpenDates, calendarCoversThroughToday, null);
    }

    public int validateOrderLink(
            String userId,
            String strategyId,
            String signalId,
            String instrumentId,
            int side,
            long qty,
            long reserveCashFen,
            LocalDate today,
            Instant now,
            List<LocalDate> confirmedOpenDates,
            boolean calendarCoversThroughToday,
            String budgetSide) {
        var stratRows = db.query("""
                SELECT s.status, s.current_version, v.entry_plan_json
                FROM investment_strategy s
                JOIN investment_strategy_version v
                  ON v.user_id=s.user_id AND v.strategy_id=s.strategy_id AND v.version_no=s.current_version
                WHERE s.user_id=? AND s.strategy_id=?
                """, (rs, n) -> new Object[]{rs.getString(1), rs.getInt(2), rs.getString(3)}, userId, strategyId);
        if (stratRows.isEmpty()) {
            throw new BusinessException("RESOURCE_NOT_FOUND", "关联的投资策略不存在或无权访问", HttpStatus.NOT_FOUND);
        }
        String stratStatus = (String) stratRows.get(0)[0];
        int currentVersion = (int) stratRows.get(0)[1];
        String entryPlanJson = (String) stratRows.get(0)[2];
        long budgetFen = resolveEffectiveBudgetFen(entryPlanJson);
        int[] hybridPcts = resolveHybridPcts(entryPlanJson);
        String cleanBudgetSide = normalizeSide(budgetSide);

        if (signalId == null || signalId.isBlank()) {
            if ("PAUSED".equals(stratStatus)) {
                throw new BusinessException("STRATEGY_PAUSED", "策略已暂停，不能关联提交新委托", HttpStatus.CONFLICT);
            }
            if ("ARCHIVED".equals(stratStatus)) {
                throw new BusinessException("STRATEGY_ARCHIVED", "策略已归档，不能关联提交新委托", HttpStatus.CONFLICT);
            }
            if (!"ACTIVE".equals(stratStatus)) {
                throw new BusinessException("STRATEGY_NOT_ACTIVE", "策略当前非运行中状态，不能关联提交新委托", HttpStatus.CONFLICT);
            }
            checkStrategyBudget(userId, strategyId, instrumentId, side, reserveCashFen, budgetFen);
            if (side == 1 && hybridPcts != null) {
                var hb = loadHybridBudget(userId, strategyId, budgetFen, hybridPcts[0], hybridPcts[1]);
                String sideErr = StrategyHybridBudget.checkSideLimit(hb, cleanBudgetSide, reserveCashFen);
                if (sideErr != null) {
                    throw new BusinessException("STRATEGY_BUDGET_EXCEEDED", sideErr, HttpStatus.UNPROCESSABLE_ENTITY);
                }
            }
            return currentVersion;
        }

        var sigRows = db.query("""
                SELECT strategy_version, instrument_id, trade_date, direction, status, suggested_qty, evidence_json
                FROM strategy_signal
                WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND signal_id=?
                """, (rs, n) -> new Object[]{
                rs.getInt(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7)
        }, userId, strategyId, signalId);
        if (sigRows.isEmpty()) {
            throw new BusinessException("RESOURCE_NOT_FOUND", "关联的策略信号不存在或不属于当前策略", HttpStatus.NOT_FOUND);
        }
        int sigVer = (int) sigRows.get(0)[0];
        String sigInstrument = (String) sigRows.get(0)[1];
        LocalDate sigDate = (LocalDate) sigRows.get(0)[2];
        String sigDirection = (String) sigRows.get(0)[3];
        String sigStatus = (String) sigRows.get(0)[4];
        long sigSuggestedQty = (long) sigRows.get(0)[5];
        String sigBudgetSide = extractBudgetSide((String) sigRows.get(0)[6]);
        if (sigBudgetSide != null && cleanBudgetSide != null && !sigBudgetSide.equals(cleanBudgetSide)) {
            throw new BusinessException("SIGNAL_PAYLOAD_MISMATCH",
                    "委托预算归属与原策略信号不一致（信号为 " + sigBudgetSide + "）", HttpStatus.CONFLICT);
        }
        String effectiveBudgetSide = cleanBudgetSide != null ? cleanBudgetSide : sigBudgetSide;
        String expectedSide = side == 1 ? "BUY" : "SELL";
        if (!instrumentId.equals(sigInstrument) || !expectedSide.equals(sigDirection)) {
            throw new BusinessException("SIGNAL_PAYLOAD_MISMATCH",
                    "委托标的或方向与原策略信号不一致（信号为 " + sigDirection + " " + sigInstrument + "）", HttpStatus.CONFLICT);
        }
        if (qty > 0 && sigSuggestedQty > 0 && qty > sigSuggestedQty) {
            throw new BusinessException("SIGNAL_QTY_EXCEEDED",
                    "委托数量（" + qty + " 股）超过策略信号建议上限（" + sigSuggestedQty + " 股）", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        Integer newerCnt = db.queryForObject("""
                SELECT COUNT(*) FROM strategy_signal
                WHERE user_id=? AND ledger_scope='SIM' AND strategy_id=? AND strategy_version=?
                  AND instrument_id=? AND trade_date > ? AND status IN ('TRIGGERED','CONFLICT','NOT_MET','RISK_LIMITED')
                """, Integer.class, userId, strategyId, sigVer, sigInstrument, Date.valueOf(sigDate));
        boolean superseded = newerCnt != null && newerCnt > 0;
        var priorOrders = db.query("""
                SELECT order_id, status FROM simulation_order
                WHERE user_id=? AND strategy_signal_id=?
                ORDER BY created_at DESC LIMIT 1
                """, (rs, n) -> new String[]{rs.getString(1), rs.getString(2)}, userId, signalId);
        String existingOrderId = priorOrders.isEmpty() ? null : priorOrders.get(0)[0];
        String existingOrderStatus = priorOrders.isEmpty() ? null : priorOrders.get(0)[1];

        var guard = StrategySignalGuard.check(new StrategySignalGuard.Input(
                stratStatus, currentVersion, sigVer, sigStatus, sigDirection, sigDate, superseded,
                existingOrderId, existingOrderStatus, today, now, confirmedOpenDates, calendarCoversThroughToday));
        if (!guard.allowed()) {
            throw new BusinessException(guard.code(), guard.message(), HttpStatus.CONFLICT);
        }
        checkStrategyBudget(userId, strategyId, instrumentId, side, reserveCashFen, budgetFen);
        if (side == 1 && hybridPcts != null) {
            var hb = loadHybridBudget(userId, strategyId, budgetFen, hybridPcts[0], hybridPcts[1]);
            String sideErr = StrategyHybridBudget.checkSideLimit(hb, effectiveBudgetSide, reserveCashFen);
            if (sideErr != null) {
                throw new BusinessException("STRATEGY_BUDGET_EXCEEDED", sideErr, HttpStatus.UNPROCESSABLE_ENTITY);
            }
        }
        return sigVer;
    }

    public StrategyHybridBudget.HybridBudgetSnapshot loadHybridBudget(
            String userId, String strategyId, long totalBudgetFen, int leftPct, int rightPct) {
        long[] filled = {0L, 0L, 0L}; // LEFT, RIGHT, UNATTRIBUTED
        db.query("""
                SELECT e.budget_side, COALESCE(SUM(e.qty * e.price_fen + e.fee_fen), 0)
                FROM strategy_execution e
                WHERE e.user_id=? AND e.strategy_id=? AND e.side=1
                  AND NOT EXISTS (
                      SELECT 1 FROM strategy_execution c
                      WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id
                  )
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
        return StrategyHybridBudget.compute(
                totalBudgetFen, leftPct, rightPct,
                filled[0], reserved[0], filled[1], reserved[1], filled[2], reserved[2]);
    }

    private int[] resolveHybridPcts(String entryPlanJson) {
        if (entryPlanJson == null || entryPlanJson.isBlank()) return null;
        try {
            var ep = json.readTree(entryPlanJson);
            if (!"HYBRID".equals(ep.path("entryBias").asText(""))) return null;
            int left = ep.path("leftBudgetPct").isIntegralNumber() ? ep.path("leftBudgetPct").asInt() : -1;
            int right = ep.path("rightBudgetPct").isIntegralNumber() ? ep.path("rightBudgetPct").asInt() : -1;
            if (left < 0 || right < 0 || left + right > 100) return null;
            return new int[]{left, right};
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    private String extractBudgetSide(String evidenceJson) {
        if (evidenceJson == null || evidenceJson.isBlank()) return null;
        try {
            var node = json.readTree(evidenceJson);
            return normalizeSide(node.path("budgetSide").asText(null));
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    private static String normalizeSide(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String up = raw.trim().toUpperCase();
        return ("LEFT".equals(up) || "RIGHT".equals(up)) ? up : null;
    }

    public String lookupSignalBudgetSide(String userId, String strategyId, String signalId) {
        if (signalId == null || signalId.isBlank()) return null;
        var rows = db.query(
                "SELECT evidence_json FROM strategy_signal WHERE user_id=? AND strategy_id=? AND signal_id=?",
                (rs, n) -> rs.getString(1), userId, strategyId, signalId);
        return rows.isEmpty() ? null : extractBudgetSide(rows.get(0));
    }

    private long resolveEffectiveBudgetFen(String entryPlanJson) {
        if (entryPlanJson == null || entryPlanJson.isBlank()) return 0L;
        try {
            var ep = json.readTree(entryPlanJson);
            String kind = ep.path("planKind").asText("SINGLE");
            long base = Math.max(0L, ep.path("budgetFen").asLong(0L));
            if ("TRANCHE".equals(kind)) {
                long tb = Math.max(0L, ep.path("tranche").path("budgetFen").asLong(0L));
                return tb > 0L ? tb : base;
            }
            if ("GRID".equals(kind)) {
                long gb = Math.max(0L, ep.path("grid").path("totalBudgetCapFen").asLong(0L));
                return gb > 0L ? gb : base;
            }
            return base;
        } catch (JsonProcessingException ignored) {
            return 0L;
        }
    }

    private void checkStrategyBudget(
            String userId, String strategyId, String instrumentId, int side, long reserveCashFen, long budgetFen) {
        if (side != 1 || budgetFen <= 0L) return;
        Long filledBuy = db.queryForObject("""
                SELECT COALESCE(SUM(qty * price_fen + fee_fen), 0)
                FROM strategy_execution e
                WHERE e.user_id=? AND e.strategy_id=? AND e.instrument_id=? AND e.side=1
                  AND NOT EXISTS (
                      SELECT 1 FROM strategy_execution c
                      WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id
                  )
                """, Long.class, userId, strategyId, instrumentId);
        Long reservedBuy = db.queryForObject("""
                SELECT COALESCE(SUM(reserve_cash_fen), 0)
                FROM simulation_order
                WHERE user_id=? AND strategy_id=? AND instrument_id=? AND side=1 AND status IN ('PENDING','NEEDS_REVIEW')
                """, Long.class, userId, strategyId, instrumentId);
        long used = (filledBuy == null ? 0L : filledBuy) + (reservedBuy == null ? 0L : reservedBuy);
        if (used + reserveCashFen > budgetFen) {
            long remain = Math.max(0L, budgetFen - used);
            throw new BusinessException("STRATEGY_BUDGET_EXCEEDED",
                    "超出策略预算上限：剩余可用预算 " + BigDecimal.valueOf(remain, 2).toPlainString()
                            + " 元，本次买入需冻结 " + BigDecimal.valueOf(reserveCashFen, 2).toPlainString() + " 元",
                    HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    public int resolveStrategyVersion(String userId, String strategyId, String signalId) {
        if (signalId != null && !signalId.isBlank()) {
            var rows = db.query(
                    "SELECT strategy_version FROM strategy_signal WHERE user_id=? AND strategy_id=? AND signal_id=?",
                    (rs, n) -> rs.getInt(1), userId, strategyId, signalId);
            if (!rows.isEmpty()) return rows.get(0);
        }
        var rows = db.query(
                "SELECT current_version FROM investment_strategy WHERE user_id=? AND strategy_id=?",
                (rs, n) -> rs.getInt(1), userId, strategyId);
        return rows.isEmpty() ? -1 : rows.get(0);
    }

    public String lookupSignalTierKey(String userId, String strategyId, String signalId) {
        if (signalId == null || signalId.isBlank()) return null;
        var rows = db.query(
                "SELECT tier_key FROM strategy_signal WHERE user_id=? AND strategy_id=? AND signal_id=?",
                (rs, n) -> rs.getString(1), userId, strategyId, signalId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void onOrderFilled(
            String userId,
            String strategyId,
            int strategyVersion,
            String signalId,
            String predictionId,
            String orderId,
            int tradeSeq,
            String instrumentId,
            int side,
            long qty,
            long priceFen,
            long feeFen,
            LocalDate tradeDate,
            Instant now) {
        onOrderFilled(userId, strategyId, strategyVersion, signalId, predictionId, orderId, tradeSeq,
                instrumentId, side, qty, priceFen, feeFen, tradeDate, now, null);
    }

    public void onOrderFilled(
            String userId,
            String strategyId,
            int strategyVersion,
            String signalId,
            String predictionId,
            String orderId,
            int tradeSeq,
            String instrumentId,
            int side,
            long qty,
            long priceFen,
            long feeFen,
            LocalDate tradeDate,
            Instant now,
            String budgetSide) {
        if (strategyId == null || strategyId.isBlank()) return;
        String tierKey = lookupSignalTierKey(userId, strategyId, signalId);
        String resolvedSide = normalizeSide(budgetSide);
        if (resolvedSide == null) resolvedSide = lookupSignalBudgetSide(userId, strategyId, signalId);
        // Prevent duplicate link for the same filled (order_id, trade_seq) on retry/reconciliation.
        Integer exists = db.queryForObject(
                "SELECT COUNT(*) FROM strategy_execution WHERE user_id=? AND order_id=? AND trade_seq=?",
                Integer.class, userId, orderId, tradeSeq);
        if (exists == null || exists == 0) {
            try {
                db.update("""
                        INSERT INTO strategy_execution(
                            execution_id, user_id, strategy_id, strategy_version, signal_id, prediction_id,
                            order_id, trade_seq, instrument_id, tier_key, budget_side, link_kind, side, qty, price_fen,
                            fee_fen, trade_date, created_at
                        ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """,
                        UUID.randomUUID().toString(), userId, strategyId, strategyVersion,
                        blankToNull(signalId), blankToNull(predictionId), orderId, tradeSeq,
                        instrumentId, tierKey, resolvedSide, "BASIS", side, qty, priceFen, feeFen,
                        Date.valueOf(tradeDate), Timestamp.from(now));
            } catch (org.springframework.dao.DuplicateKeyException ignored) {
                // Concurrent replay already linked this (order_id, trade_seq).
            }
        }
        rebuildForInstrument(userId, strategyId, instrumentId, now);
        updateRuntimeOnFill(userId, strategyId, instrumentId, side, tradeDate, now);
    }

    /** 仅重算指定 (user, strategy, instrument) 的已成交含费成本、挂单预占、首次成交日、初始基准股数与已执行档位。 */
    public void rebuildForInstrument(String userId, String strategyId, String instrumentId, Instant now) {
        if (strategyId == null || strategyId.isBlank() || instrumentId == null || instrumentId.isBlank()) return;
        // Ensure a plan row exists even for WATCHLIST / SIM_HOLDINGS dynamic targets!
        var stratRows = db.query("""
                SELECT s.bucket, v.entry_plan_json
                FROM investment_strategy s
                JOIN investment_strategy_version v
                  ON v.user_id=s.user_id AND v.strategy_id=s.strategy_id AND v.version_no=s.current_version
                WHERE s.user_id=? AND s.strategy_id=?
                """, (rs, n) -> new Object[]{rs.getString(1), rs.getString(2)}, userId, strategyId);
        if (stratRows.isEmpty()) return;
        String bucket = (String) stratRows.get(0)[0];
        long budgetFen = resolveEffectiveBudgetFen((String) stratRows.get(0)[1]);
        String planKind = "SINGLE";
        try {
            var ep = json.readTree((String) stratRows.get(0)[1]);
            planKind = ep.path("planKind").asText("SINGLE");
        } catch (JsonProcessingException ignored) {}

        db.update("""
                INSERT IGNORE INTO strategy_position_plan(
                    user_id, strategy_id, instrument_id, bucket, plan_kind,
                    budget_fen, filled_cost_fen, reserved_fen, initial_hold_qty,
                    executed_levels_json, status, revision, updated_at
                ) VALUES (?,?,?,?,?,?,0,0,0,'[]','ACTIVE',0,?)
                """, userId, strategyId, instrumentId, bucket, planKind, budgetFen, Timestamp.from(now));

        // Open BUY reservations strictly from PENDING / NEEDS_REVIEW orders (cancelled/expired release automatically).
        Long reservedBuy = db.queryForObject("""
                SELECT COALESCE(SUM(reserve_cash_fen), 0)
                FROM simulation_order
                WHERE user_id=? AND strategy_id=? AND instrument_id=? AND side=1 AND status IN ('PENDING','NEEDS_REVIEW')
                """, Long.class, userId, strategyId, instrumentId);
        long reservedFen = reservedBuy == null ? 0L : Math.max(0L, reservedBuy);

        // Replay non-superseded executions strictly for this instrument (fallback join signal when older rows have null instrument_id).
        var execs = db.query("""
                SELECT e.side, e.qty, e.price_fen, e.fee_fen, e.trade_date, COALESCE(e.tier_key, sg.tier_key) AS tk
                FROM strategy_execution e
                LEFT JOIN strategy_signal sg
                  ON sg.user_id=e.user_id AND sg.signal_id=e.signal_id
                WHERE e.user_id=? AND e.strategy_id=?
                  AND (e.instrument_id=? OR (e.instrument_id IS NULL AND sg.instrument_id=?))
                  AND NOT EXISTS (
                      SELECT 1 FROM strategy_execution c
                      WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id
                  )
                ORDER BY e.trade_date, e.created_at
                """, (rs, n) -> new Object[]{
                rs.getInt(1), rs.getLong(2), rs.getLong(3), rs.getLong(4),
                rs.getObject(5, LocalDate.class), rs.getString(6)
        }, userId, strategyId, instrumentId, instrumentId);

        long filledBuyCost = 0L;
        long heldQty = 0L;
        long initialHoldQty = 0L;
        LocalDate firstFillDate = null;
        var executedLevels = new LinkedHashSet<String>();
        for (Object[] r : execs) {
            int side = (int) r[0];
            long q = (long) r[1];
            long p = (long) r[2];
            long f = (long) r[3];
            LocalDate d = (LocalDate) r[4];
            String tk = (String) r[5];
            if (side > 0) {
                filledBuyCost += q * p + f;
                if (heldQty == 0L) {
                    firstFillDate = d;
                    initialHoldQty = q;
                } else {
                    initialHoldQty += q;
                }
                heldQty += q;
            } else {
                heldQty = Math.max(0L, heldQty - q);
                if (heldQty == 0L) {
                    // Position completely closed: reset active holding timer, peak base, and take-profit tiers for next cycle.
                    firstFillDate = null;
                    initialHoldQty = 0L;
                    executedLevels.removeIf(k -> k != null && (k.startsWith("TP_TIER_") || "TP_FIXED".equals(k) || k.startsWith("TIME_MAX_")));
                }
            }
            if (tk != null && !tk.isBlank() && !"DEFAULT".equals(tk)) {
                // Expand combined grid keys like GRID_1_2 into individual executed levels too.
                if (tk.startsWith("GRID_")) {
                    for (String part : tk.substring(5).split("_")) {
                        if (part.matches("[0-9]+")) executedLevels.add("GRID_" + part);
                    }
                } else {
                    executedLevels.add(tk);
                }
            }
        }
        String levelsJson;
        try {
            levelsJson = json.writeValueAsString(executedLevels);
        } catch (JsonProcessingException e) {
            levelsJson = "[]";
        }
        db.update("""
                UPDATE strategy_position_plan
                SET filled_cost_fen=?, reserved_fen=?, initial_hold_qty=?, executed_levels_json=?,
                    peak_close_fen=CASE WHEN ?=0 THEN NULL ELSE peak_close_fen END,
                    first_fill_date=?, revision=revision+1, updated_at=?
                WHERE user_id=? AND strategy_id=? AND instrument_id=?
                """, filledBuyCost, reservedFen, initialHoldQty, levelsJson, heldQty,
                firstFillDate == null ? null : Date.valueOf(firstFillDate),
                Timestamp.from(now), userId, strategyId, instrumentId);
    }

    void updateRuntimeOnFill(
            String userId, String strategyId, String instrumentId, int side, LocalDate tradeDate, Instant now) {
        db.update("""
                INSERT IGNORE INTO strategy_runtime_state(
                    user_id, strategy_id, instrument_id, consecutive_losses, updated_at
                ) VALUES (?,?,?,0,?)
                """, userId, strategyId, instrumentId, Timestamp.from(now));
        if (side > 0) {
            db.update("""
                    UPDATE strategy_runtime_state
                    SET last_buy_date=GREATEST(COALESCE(last_buy_date, ?), ?), updated_at=?
                    WHERE user_id=? AND strategy_id=? AND instrument_id=?
                    """, Date.valueOf(tradeDate), Date.valueOf(tradeDate), Timestamp.from(now), userId, strategyId, instrumentId);
        } else {
            // Check remaining qty across non-superseded strategy executions to clear peak close on full exit.
            Long remaining = db.queryForObject("""
                    SELECT COALESCE(SUM(e.side * e.qty), 0)
                    FROM strategy_execution e
                    WHERE e.user_id=? AND e.strategy_id=? AND e.instrument_id=?
                      AND NOT EXISTS (
                          SELECT 1 FROM strategy_execution c
                          WHERE c.user_id=e.user_id AND c.corrected_from_id=e.execution_id
                      )
                    """, Long.class, userId, strategyId, instrumentId);
            if (remaining != null && remaining <= 0L) {
                db.update("""
                        UPDATE strategy_runtime_state
                        SET last_sell_date=GREATEST(COALESCE(last_sell_date, ?), ?), peak_close_fen=NULL, peak_date=NULL, updated_at=?
                        WHERE user_id=? AND strategy_id=? AND instrument_id=?
                        """, Date.valueOf(tradeDate), Date.valueOf(tradeDate), Timestamp.from(now), userId, strategyId, instrumentId);
            } else {
                db.update("""
                        UPDATE strategy_runtime_state
                        SET last_sell_date=GREATEST(COALESCE(last_sell_date, ?), ?), updated_at=?
                        WHERE user_id=? AND strategy_id=? AND instrument_id=?
                        """, Date.valueOf(tradeDate), Date.valueOf(tradeDate), Timestamp.from(now), userId, strategyId, instrumentId);
            }
        }
    }

    private static String blankToNull(String v) {
        return (v == null || v.isBlank()) ? null : v.trim();
    }
}
