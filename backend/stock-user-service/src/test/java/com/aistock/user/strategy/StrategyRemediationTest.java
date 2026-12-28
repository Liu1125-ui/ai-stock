package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.watchlist.MarketCalendarClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** 第二阶段 7 项整改回归测试：H06、E07-R1、C03/T08、D06/T13、C06/T10、F09-R1、G05-R1。 */
class StrategyRemediationTest {
    private static final UUID USER_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID USER_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final String STRAT_ID = "11111111-1111-1111-1111-111111111111";
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-28T13:05:00Z"), ZoneOffset.UTC);

    private static PlatformTransactionManager noopTx() {
        return new PlatformTransactionManager() {
            @Override public TransactionStatus getTransaction(TransactionDefinition def) { return new SimpleTransactionStatus(); }
            @Override public void commit(TransactionStatus status) {}
            @Override public void rollback(TransactionStatus status) {}
        };
    }

    private MockMvc buildMvc(StrategyService svc, StrategyEvaluationService eval, StrategyReviewSnapshotService snaps) {
        return MockMvcBuilders.standaloneSetup(new StrategyController(svc, eval, snaps, json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override public boolean supportsParameter(MethodParameter p) { return Authentication.class.isAssignableFrom(p.getParameterType()); }
                    @Override public Object resolveArgument(MethodParameter p, ModelAndViewContainer c, NativeWebRequest r, WebDataBinderFactory b) { return r.getUserPrincipal(); }
                }).build();
    }

    // ===== H06 (P0) + E07-R1 (P1) =====
    @Test
    void h06AndE07IsolateBatchesPerUserAndDistinguishLegacyUnknownFromTrueZero() throws Exception {
        var svc = mock(StrategyService.class);
        var eval = mock(StrategyEvaluationService.class);
        var snaps = mock(StrategyReviewSnapshotService.class);
        var mvc = buildMvc(svc, eval, snaps);

        var authA = new UsernamePasswordAuthenticationToken(new Identity(USER_A, "USER", false, 1), null, List.of());
        var authB = new UsernamePasswordAuthenticationToken(new Identity(USER_B, "USER", false, 1), null, List.of());

        when(eval.listBatchesForUser(USER_A, 20)).thenReturn(List.of(
                new EvalBatchView("b-a", "USER_MANUAL", LocalDate.of(2026, 12, 28), "DONE",
                        1, 2, 1, 0, 0, 12, null, fixedClock.instant(), fixedClock.instant(),
                        true, 1, null, "STRATEGY_PAIR", "batch-v2")));
        when(eval.listBatchesForUser(USER_B, 20)).thenReturn(List.of(
                new EvalBatchView("b-b", "USER_MANUAL", LocalDate.of(2026, 12, 28), "DONE",
                        0, 0, 0, 0, 0, 3, null, fixedClock.instant(), fixedClock.instant(),
                        true, 0, "无启用策略", "STRATEGY_PAIR", "batch-v2")));

        // User A sees only A (1 strategy, 2 pairs), never B or global listRecentBatches().
        mvc.perform(get("/api/v1/users/me/strategy-batches").principal(authA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].batchId").value("b-a"))
                .andExpect(jsonPath("$.data[0].eligibleRecorded").value(true))
                .andExpect(jsonPath("$.data[0].eligibleStrategyCount").value(1))
                .andExpect(jsonPath("$.data[0].checkedCount").value(2));

        // User B sees only B (true zero with skipReason).
        mvc.perform(get("/api/v1/users/me/strategy-batches").principal(authB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].batchId").value("b-b"))
                .andExpect(jsonPath("$.data[0].eligibleStrategyCount").value(0))
                .andExpect(jsonPath("$.data[0].skipReason").value("无启用策略"));

        verify(eval, never()).listRecentBatches(anyInt());

        // Legacy unrecorded batch preserves eligibleRecorded=false and eligibleStrategyCount=null (never faked as 0).
        var legacy = new EvalBatchView("b-legacy", "USER_MANUAL", LocalDate.of(2026, 12, 25), "DONE",
                0, 2, 0, 0, 0, 5, null, fixedClock.instant(), fixedClock.instant(),
                false, null, null, "USER", "legacy-pre-v29");
        assertFalse(legacy.eligibleRecorded());
        assertNull(legacy.eligibleStrategyCount());
        assertEquals(2, legacy.checkedCount());
    }

    // ===== C03 / T08 =====
    @Test
    void c03DcaRejectsWeekdayFallbackMissingDaysAndHandlesHolidayRollAndShortMonth() {
        // Short month (Feb 2026 = 28 days) + weekend + cross-year holiday roll
        var known = new LinkedHashMap<LocalDate, Boolean>();
        LocalDate start = LocalDate.of(2026, 1, 25);
        LocalDate end = LocalDate.of(2026, 3, 5);
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            int dow = d.getDayOfWeek().getValue();
            boolean open = dow <= 5;
            if (d.equals(LocalDate.of(2026, 2, 16)) || d.equals(LocalDate.of(2026, 2, 17))) open = false;
            known.put(d, open);
        }
        var fullCal = StrategyTradingCalendar.fromDays(start, end, known, "cal-v1", null);
        assertTrue(fullCal.complete());

        var monthly31 = new DcaPlanConfig("MONTHLY", 31, "AMOUNT", 100_000L, LocalDate.of(2026, 1, 1), null);
        // Out of coverage at start -> PENDING_CALENDAR (never Mon-Fri fallback!)
        assertEquals(StrategyEntryEngine.DcaDayStatus.PENDING_CALENDAR,
                StrategyEntryEngine.evaluateDcaWithCalendar(monthly31, fullCal, LocalDate.of(2026, 2, 2)).status());

        var monthlyFromJan25 = new DcaPlanConfig("MONTHLY", 31, "AMOUNT", 100_000L, start, null);
        // Jan 31 (Sat) rolls to Feb 2 (Mon).
        var feb2 = StrategyEntryEngine.evaluateDcaWithCalendar(monthlyFromJan25, fullCal, LocalDate.of(2026, 2, 2));
        assertEquals(StrategyEntryEngine.DcaDayStatus.EXECUTE, feb2.status());
        assertTrue(feb2.rolledForward());
        assertEquals(List.of(LocalDate.of(2026, 1, 31)), feb2.plannedDates());

        // Feb 28 (Sat, short month clamped from 31) rolls to Mar 2 (Mon).
        var mar2 = StrategyEntryEngine.evaluateDcaWithCalendar(monthlyFromJan25, fullCal, LocalDate.of(2026, 3, 2));
        assertEquals(StrategyEntryEngine.DcaDayStatus.EXECUTE, mar2.status());
        assertEquals(List.of(LocalDate.of(2026, 2, 28)), mar2.plannedDates());

        // Gap of 1 day (Jan 31 unknown) -> PENDING_CALENDAR, MUST NOT skip to Feb 2!
        known.remove(LocalDate.of(2026, 1, 31));
        var gapped = StrategyTradingCalendar.fromDays(start, end, known, "cal-v1", null);
        assertFalse(gapped.complete());
        assertTrue(gapped.nextConfirmedOpenDate(LocalDate.of(2026, 1, 31)).isEmpty());
        assertEquals(StrategyEntryEngine.DcaDayStatus.PENDING_CALENDAR,
                StrategyEntryEngine.evaluateDcaWithCalendar(monthlyFromJan25, gapped, LocalDate.of(2026, 2, 2)).status());

        // Full outage (empty client/days) -> PENDING_CALENDAR (zero weekday synthesis).
        var outage = StrategyTradingCalendar.fromDays(start, end, Map.of(), null, "服务不可用");
        assertEquals(StrategyEntryEngine.DcaDayStatus.PENDING_CALENDAR,
                StrategyEntryEngine.evaluateDcaWithCalendar(monthlyFromJan25, outage, LocalDate.of(2026, 2, 2)).status());
    }

    // ===== D06 / T13 =====
    @Test
    void d06CountsExact240TradingDaysOver365CalendarDaysAndSegmentsMultiYearFetch() {
        LocalDate firstFill = LocalDate.of(2025, 12, 28);
        LocalDate evalDate = firstFill.plusDays(365); // 2026-12-28 (365 natural days later)
        var map = new LinkedHashMap<LocalDate, Boolean>();
        int openAdded = 0;
        LocalDate day239 = null;
        for (LocalDate d = firstFill; !d.isAfter(evalDate); d = d.plusDays(1)) {
            if (d.equals(firstFill)) {
                map.put(d, true); // Day 0
            } else if (openAdded < 240 && d.getDayOfWeek().getValue() <= 5) {
                map.put(d, true);
                openAdded++;
                if (openAdded == 239) day239 = d;
            } else {
                map.put(d, false);
            }
        }
        assertEquals(240, openAdded);
        var cal = StrategyTradingCalendar.fromDays(firstFill, evalDate, map, "cal-365", null);
        assertEquals(239, cal.countTradingDaysAfter(firstFill, day239).getAsInt());
        assertEquals(240, cal.countTradingDaysAfter(firstFill, evalDate).getAsInt());

        // Exit threshold 240: day 239 does NOT trigger, day 240 triggers TIME_EXIT!
        var exitCfg = new ExitPlanConfig(null, null, List.of(), null, null, null, null, null,
                false, false, null, false, false, 240, false);
        var bar = new MarketBarSnapshot("SH600036", evalDate, "v1", false, false, false,
                3000L, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, "银行", "2026-12-28");
        var res239 = StrategyExitEngine.evaluate(exitCfg, bar, 100, 100, 2900L, 100, null, null, Set.of(), 239, null, false);
        var res240 = StrategyExitEngine.evaluate(exitCfg, bar, 100, 100, 2900L, 100, null, null, Set.of(), 240, null, false);
        assertTrue(res239.triggers().stream().noneMatch(t -> "TIME_EXIT".equals(t.ruleCode())));
        assertTrue(res240.triggers().stream().anyMatch(t -> "TIME_EXIT".equals(t.ruleCode()) && "TIME_MAX_240".equals(t.tierKey())));

        // Inverted date order or 1 missing day returns empty (fail-closed, never 0!).
        assertTrue(cal.countTradingDaysAfter(evalDate, firstFill).isEmpty());
        map.remove(firstFill.plusDays(10));
        var gapped = StrategyTradingCalendar.fromDays(firstFill, evalDate, map, "cal-365", null);
        assertTrue(gapped.countTradingDaysAfter(firstFill, evalDate).isEmpty());

        // Segmented fetch across 500 calendar days makes 2 calls (<= 390 days each).
        var calClient = mock(MarketCalendarClient.class);
        AtomicInteger calls = new AtomicInteger();
        when(calClient.calendar(anyString(), anyString(), eq("tok"))).thenAnswer(inv -> {
            calls.incrementAndGet();
            LocalDate s = LocalDate.parse(inv.getArgument(0));
            LocalDate e = LocalDate.parse(inv.getArgument(1));
            var days = new ArrayList<MarketCalendarClient.Day>();
            for (LocalDate d = s; !d.isAfter(e); d = d.plusDays(1)) {
                days.add(new MarketCalendarClient.Day(d.toString(), d.getDayOfWeek().getValue() <= 5));
            }
            return new ApiResponse<>("OK", "ok",
                    new MarketCalendarClient.Snapshot("v-seg",
                            new MarketCalendarClient.Candidate("stub", s.toString(), e.toString(), "2026-12-28T00:00:00Z", "h", days)), "t");
        });
        var fetched = StrategyTradingCalendar.fetch(calClient, "tok", LocalDate.of(2025, 8, 1), LocalDate.of(2026, 12, 28));
        assertTrue(calls.get() >= 2);
        assertTrue(fetched.complete());
    }

    // ===== C06 / T10 =====
    @Test
    void c06EnforcesIndependentLeftRightHybridBudgetsWithoutBorrowingOrSplittingUnattributed() {
        // Exact plan arithmetic: total 20,000 yuan, 40% left (8,000) / 60% right (12,000).
        // Left used 3,000 + reserved 2,000 -> left remaining 3,000, right remaining 12,000.
        var snap = StrategyHybridBudget.compute(2_000_000L, 40, 60, 300_000L, 200_000L, 0L, 0L, 0L, 0L);
        assertEquals(800_000L, snap.left().capFen());
        assertEquals(1_200_000L, snap.right().capFen());
        assertEquals(300_000L, snap.left().remainingFen());
        assertEquals(1_200_000L, snap.right().remainingFen());
        assertEquals(0L, snap.unallocatedFen());

        // Left 3,001 rejected (cannot borrow from right!); left 3,000 allowed.
        assertNotNull(StrategyHybridBudget.checkSideLimit(snap, "LEFT", 300_100L));
        assertNull(StrategyHybridBudget.checkSideLimit(snap, "LEFT", 300_000L));
        assertNull(StrategyHybridBudget.checkSideLimit(snap, "RIGHT", 1_200_000L));

        // After cancelling 2,000 reserved -> left 5,000; duplicate cancel still 5,000 (idempotent recompute).
        var afterCancel = StrategyHybridBudget.compute(2_000_000L, 40, 60, 300_000L, 0L, 0L, 0L, 0L, 0L);
        assertEquals(500_000L, afterCancel.left().remainingFen());
        var afterDupCancel = StrategyHybridBudget.compute(2_000_000L, 40, 60, 300_000L, 0L, 0L, 0L, 0L, 0L);
        assertEquals(500_000L, afterDupCancel.left().remainingFen());

        // Unallocated remainder (30/50 -> 20% = 4,000 yuan) never shifts to either side.
        var partial = StrategyHybridBudget.compute(2_000_000L, 30, 50, 0L, 0L, 0L, 0L, 0L, 0L);
        assertEquals(400_000L, partial.unallocatedFen());
        assertEquals(600_000L, partial.left().capFen());
        assertEquals(1_000_000L, partial.right().capFen());

        // Unattributed legacy order blocks new hybrid orders.
        var withLegacy = StrategyHybridBudget.compute(2_000_000L, 40, 60, 0L, 0L, 0L, 0L, 100_000L, 0L);
        assertTrue(withLegacy.hasUnattributed());
        assertNotNull(StrategyHybridBudget.checkSideLimit(withLegacy, "LEFT", 100_000L));

        // validateWrite rejects HYBRID sum > 100% or missing pct.
        var goodCond = new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                new ConditionLeaf("rsi14", "LT", BigDecimal.valueOf(35), "SCORE", 14, "LEFT")), "LEFT")));
        var goodExit = new ExitPlanConfig(20, 100, List.of(), 0, 8, null, 8, null, false, false, null, false, false, 20, false);
        var goodRisk = new RiskLimitsConfig(80, 20, 25, 40, null, null, null, 10, 3, 2);
        var overHybrid = new EntryPlanConfig("SINGLE", 2_000_000L, null, null, null, 0, "HYBRID", 60, 50);
        assertThrows(BusinessException.class, () -> StrategyService.validateWrite(
                new StrategyService.StrategyWriteInput("h", "INSTRUMENTS", List.of("SH600036"), "CORE", "ACTIVE", "CUSTOM",
                        overHybrid, goodExit, goodRisk, goodCond, null, null)));

        // matchedBudgetSides extracts LEFT/RIGHT properly.
        var bar = new MarketBarSnapshot("SH600036", LocalDate.of(2026, 12, 28), "v1", false, false, false,
                3000L, null, null, null, null, null, null, null, null, null, BigDecimal.valueOf(30), null, null, null,
                null, null, null, null, "银行", "2026-12-28");
        assertEquals(Set.of("LEFT"), StrategyConditionEvaluator.matchedBudgetSides(goodCond, bar, null));
    }

    // ===== F09-R1 + G05-R1 =====
    @Test
    @SuppressWarnings("unchecked")
    void f09AndG05ImmutableSnapshotsRevisionsAndStrictAiBindingWorkEndToEnd() {
        var db = mock(JdbcTemplate.class);
        var predClient = mock(StrategyPredictionClient.class);
        AtomicInteger maasCalls = new AtomicInteger();

        // In-memory state simulating MySQL rows for exact 10,000 -> buy 100x20 fee 5 -> sell 100x22 fee 6 = 10,189 / 189
        record FakeExec(String id, String inst, int side, long qty, long priceFen, long feeFen) {}
        record FakeSnap(String id, String userId, String stratId, int stratVer, LocalDate date, int rev,
                        String prevId, String reason, String state, String calcVer, String hash, String mktVer,
                        String summaryJson, Instant createdAt) {}
        record FakeExp(String id, String userId, String snapId, int rev, String idemKey, String model,
                       String promptVer, String status, String factSummary, String parasJson, String msg, Instant createdAt) {}

        var execs = new ArrayList<FakeExec>();
        execs.add(new FakeExec("e1", "SH600036", 1, 100, 2000, 500));
        execs.add(new FakeExec("e2", "SH600036", -1, 100, 2200, 600));
        var snaps = new ArrayList<FakeSnap>();
        var exps = new ArrayList<FakeExp>();

        when(db.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            RowMapper<?> rm = inv.getArgument(1);
            Object[] rawArgs = inv.getArguments();
            Object[] args = (rawArgs.length == 3 && rawArgs[2] instanceof Object[] arr)
                    ? arr : java.util.Arrays.copyOfRange(rawArgs, 2, rawArgs.length);
            if (sql.contains("SELECT version_no FROM investment_strategy_version")) {
                return List.of(1);
            }
            if (sql.contains("SELECT initial_cash_fen FROM simulation_account")) {
                return List.of(1_000_000L); // 10,000 yuan
            }
            if (sql.contains("FROM strategy_execution e")) {
                var out = new ArrayList<Object>();
                for (FakeExec e : execs) {
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getString(1)).thenReturn(e.id());
                    when(rs.getString(2)).thenReturn(e.inst());
                    when(rs.getString(3)).thenReturn(null);
                    when(rs.getString(4)).thenReturn("o-" + e.id());
                    when(rs.getInt(5)).thenReturn(e.side());
                    when(rs.getLong(6)).thenReturn(e.qty());
                    when(rs.getLong(7)).thenReturn(e.priceFen());
                    when(rs.getLong(8)).thenReturn(e.feeFen());
                    out.add(rm.mapRow(rs, out.size()));
                }
                return out;
            }
            if (sql.contains("FROM strategy_daily_review_snapshot")) {
                String uid = (String) args[0];
                var matches = new ArrayList<FakeSnap>();
                if (sql.contains("WHERE user_id=? AND snapshot_id=?")) {
                    String sid = (String) args[1];
                    for (FakeSnap s : snaps) if (s.userId().equals(uid) && s.id().equals(sid)) matches.add(s);
                } else {
                    for (FakeSnap s : snaps) if (s.userId().equals(uid)) matches.add(s);
                    matches.sort((a, b) -> Integer.compare(b.rev(), a.rev()));
                }
                var out = new ArrayList<Object>();
                for (FakeSnap s : matches) {
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getString(1)).thenReturn(s.id());
                    when(rs.getString(2)).thenReturn(s.stratId());
                    when(rs.getInt(3)).thenReturn(s.stratVer());
                    when(rs.getObject(4, LocalDate.class)).thenReturn(s.date());
                    when(rs.getInt(5)).thenReturn(s.rev());
                    when(rs.getString(6)).thenReturn(s.prevId());
                    when(rs.getString(7)).thenReturn(s.reason());
                    when(rs.getString(8)).thenReturn(s.state());
                    when(rs.getString(9)).thenReturn(s.calcVer());
                    when(rs.getString(10)).thenReturn(s.hash());
                    when(rs.getString(11)).thenReturn(s.mktVer());
                    when(rs.getString(12)).thenReturn(s.summaryJson());
                    when(rs.getTimestamp(13)).thenReturn(Timestamp.from(s.createdAt()));
                    out.add(rm.mapRow(rs, out.size()));
                }
                return out;
            }
            if (sql.contains("FROM strategy_ai_explanation")) {
                String uid = (String) args[0];
                String key = (String) args[1];
                var out = new ArrayList<Object>();
                for (FakeExp ex : exps) {
                    if (ex.userId().equals(uid) && ex.idemKey().equals(key)) {
                        ResultSet rs = mock(ResultSet.class);
                        when(rs.getString(1)).thenReturn(ex.id());
                        when(rs.getString(2)).thenReturn(ex.snapId());
                        when(rs.getInt(3)).thenReturn(ex.rev());
                        when(rs.getString(4)).thenReturn(ex.model());
                        when(rs.getString(5)).thenReturn(ex.promptVer());
                        when(rs.getString(6)).thenReturn(ex.status());
                        when(rs.getString(7)).thenReturn(ex.factSummary());
                        when(rs.getString(8)).thenReturn(ex.parasJson());
                        when(rs.getString(9)).thenReturn(ex.msg());
                        when(rs.getTimestamp(10)).thenReturn(Timestamp.from(ex.createdAt()));
                        out.add(rm.mapRow(rs, out.size()));
                    }
                }
                return out;
            }
            return List.of();
        });
        when(db.queryForList(anyString(), eq(String.class), any(Object[].class))).thenReturn(List.of());
        when(db.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("MAX(revision_no)")) {
                return snaps.stream().mapToInt(FakeSnap::rev).max().orElse(0);
            }
            return 0;
        });
        when(db.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            Object[] raw = inv.getArguments();
            Object[] a = (raw.length == 2 && raw[1] instanceof Object[] arr)
                    ? arr : java.util.Arrays.copyOfRange(raw, 1, raw.length);
            if (sql.contains("INSERT INTO strategy_daily_review_snapshot")) {
                snaps.add(new FakeSnap((String) a[0], (String) a[1], (String) a[2], (int) a[3],
                        ((Date) a[4]).toLocalDate(), (int) a[5], (String) a[6], (String) a[7],
                        (String) a[8], (String) a[9], (String) a[10], (String) a[11], (String) a[12],
                        ((Timestamp) a[13]).toInstant()));
                return 1;
            }
            if (sql.contains("INSERT INTO strategy_ai_explanation")) {
                exps.add(new FakeExp((String) a[0], (String) a[1], (String) a[2], (int) a[3],
                        (String) a[4], (String) a[5], (String) a[6], (String) a[7],
                        (String) a[8], (String) a[9], (String) a[10], ((Timestamp) a[11]).toInstant()));
                return 1;
            }
            return 0;
        });
        when(predClient.generateExplanation(any(), eq("tok"))).thenAnswer(inv -> {
            maasCalls.incrementAndGet();
            return new ApiResponse<>("OK", "ok", new StrategyPredictionClient.ExplainResponse(
                    true, "SUCCEEDED", "stub-model",
                    List.of(new StrategyPredictionClient.ExplainParagraph("overview", "仅依据固定快照摘要", List.of("SUMMARY"))),
                    "ok"), "t");
        });

        var svc = new StrategyReviewSnapshotService(db, noopTx(), json, fixedClock, predClient, "tok");
        LocalDate d = LocalDate.of(2026, 12, 28);

        // First generation: 10,000 - (2,000 + 5) + (2,200 - 6) = 10,189 / realized = 189
        assertThrows(BusinessException.class,
                () -> svc.generateSnapshot(USER_A, STRAT_ID, d.plusDays(1), null, Map.of(), false, null));
        assertEquals(java.time.LocalDateTime.parse("2026-12-28T16:00:00"),
                StrategyReviewSnapshotService.exclusiveCutoffUtc(d));
        var v1 = svc.generateSnapshot(USER_A, STRAT_ID, d, "m-v1", Map.of(), false, null);
        assertEquals(1, v1.revisionNo());
        assertEquals("COMPLETE", v1.state());
        assertEquals(1_018_900L, v1.summary().endingCashFen());
        assertEquals(18_900L, v1.summary().realizedPnlFen());
        assertEquals(1_100L, v1.summary().totalFeesFen());

        // Rerunning twice returns exact SAME snapshotId & amounts!
        var v1Again = svc.generateSnapshot(USER_A, STRAT_ID, d, "m-v1", Map.of(), false, null);
        var v1Third = svc.generateSnapshot(USER_A, STRAT_ID, d, "m-v1", Map.of(), false, null);
        assertEquals(v1.snapshotId(), v1Again.snapshotId());
        assertEquals(v1.snapshotId(), v1Third.snapshotId());
        assertEquals(1, snaps.size());

        // Fee correction (sell fee 6 -> 16) appends revision 2 while v1 stays 189!
        execs.set(1, new FakeExec("e2-fix", "SH600036", -1, 100, 2200, 1600));
        var v2 = svc.generateSnapshot(USER_A, STRAT_ID, d, "m-v1", Map.of(), false, "手续费更正");
        assertEquals(2, v2.revisionNo());
        assertEquals(v1.snapshotId(), v2.previousSnapshotId());
        assertEquals(1_017_900L, v2.summary().endingCashFen());
        assertEquals(17_900L, v2.summary().realizedPnlFen());

        var v1Reloaded = svc.getSnapshot(USER_A, v1.snapshotId());
        assertEquals(18_900L, v1Reloaded.summary().realizedPnlFen());
        assertTrue(v1Reloaded.hasNewerRevision());
        assertEquals(2, v1Reloaded.latestRevisionNo());

        // G05-R1: preview (consent=false) does NOT invoke MaaS; strict revision check blocks mismatch with 409; other user gets 404!
        var preview = svc.explainSnapshot(USER_A, v1.snapshotId(), 1, false, null);
        assertEquals("AWAITING_CONSENT", preview.status());
        assertTrue(preview.factSummary().contains("189.00"));
        assertTrue(preview.hasNewerSnapshot());
        assertEquals(0, maasCalls.get());

        assertThrows(BusinessException.class, () -> svc.explainSnapshot(USER_A, v1.snapshotId(), 2, false, null));
        assertThrows(BusinessException.class, () -> svc.explainSnapshot(USER_B, v1.snapshotId(), 1, false, null));

        // Confirmed generation with idempotency key calls MaaS ONCE and reuses saved row on duplicate click.
        var exp1 = svc.explainSnapshot(USER_A, v1.snapshotId(), 1, true, "idem-v1");
        var exp1Dup = svc.explainSnapshot(USER_A, v1.snapshotId(), 1, true, "idem-v1");
        assertEquals("SUCCEEDED", exp1.status());
        assertEquals(exp1.explanationId(), exp1Dup.explanationId());
        assertEquals(1, maasCalls.get());
        assertTrue(exp1.factSummary().contains("189.00"));
        assertTrue(exp1.hasNewerSnapshot());

        // Zero-trade snapshot forbids profit conclusion & missing close price -> PARTIAL_VALUATION (never zero-valued).
        execs.clear();
        execs.add(new FakeExec("buy-only", "SH600036", 1, 100, 2000, 500));
        var partialSnap = svc.generateSnapshot(USER_A, STRAT_ID, d, "m-v1", Map.of("SZ000001", 1000L), false, "未平仓缺价");
        assertEquals("PARTIAL_VALUATION", partialSnap.state());
        assertNull(partialSnap.summary().floatingPnlFen());
        var zeroExplain = svc.explainSnapshot(USER_A, partialSnap.snapshotId(), partialSnap.revisionNo(), false, null);
        assertTrue(zeroExplain.factSummary().contains("禁止给出盈利结论"));

        // Settlement pending -> WAITING_SETTLEMENT.
        var waitSnap = svc.generateSnapshot(USER_A, STRAT_ID, d, "m-v1", Map.of("SH600036", 2000L), true, "待结算");
        assertEquals("WAITING_SETTLEMENT", waitSnap.state());

        // StrategyService.buildExplanationPreview refuses REVIEW_SNAPSHOT silent fallback to live stats!
        var strategySvc = new StrategyService(db, noopTx(), fixedClock, json, null);
        assertThrows(BusinessException.class,
                () -> strategySvc.buildExplanationPreview(USER_A, "REVIEW_SNAPSHOT", v1.snapshotId(), false));
    }
}
