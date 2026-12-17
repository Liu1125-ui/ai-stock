package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class ScreeningMysqlTest {
    private ScreeningService service(AuthDatabaseFixture f) {
        return new ScreeningService(f.jdbc(), new ObjectMapper(), new DataSourceTransactionManager(f.jdbc().getDataSource()), f.clock());
    }
    private UsernamePasswordAuthenticationToken auth(UUID id) {
        return new UsernamePasswordAuthenticationToken(new Identity(id, "USER", false, 1), null);
    }
    private void user(AuthDatabaseFixture f, UUID id) {
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) "
                        + "VALUES (?,?,?,?,?,'USER','ENABLED','tester',1,?)", id.toString(), id + "@example.com", id + "@example.com",
                java.sql.Timestamp.from(f.clock().instant()), "$2a$12$" + "a".repeat(53), java.sql.Timestamp.from(f.clock().instant()));
    }
    private static String code(Throwable error) { return ((BusinessException) error).code(); }

    @Test void plansArePrivateVersionedCopiedAndLimited() {
        var f = new AuthDatabaseFixture();
        var svc = service(f);
        var a = UUID.randomUUID(); var b = UUID.randomUUID();
        user(f, a); user(f, b);
        var first = auth(a); var second = auth(b);
        var saved = svc.savePlan(first, new ScreeningService.PlanInput(null, "  趋势观察  ", List.of("rsi", "ma"), false));
        assertEquals("趋势观察", saved.name());
        assertEquals(List.of("ma", "rsi"), saved.rules());
        assertFalse(saved.modelOnly());
        assertEquals(UUID.fromString(saved.planId()).toString(), saved.planId());
        var duplicate = assertThrows(BusinessException.class, () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "趋势观察", List.of("ma"), null)));
        assertEquals("SCREENING_PLAN_NAME_TAKEN", duplicate.code());
        assertEquals(409, duplicate.status().value());
        var updated = svc.savePlan(first, new ScreeningService.PlanInput(saved.planId(), "趋势观察2", List.of("volume", "ma"), true));
        assertEquals(saved.planId(), updated.planId());
        assertEquals("趋势观察2", updated.name());
        assertEquals(List.of("ma", "volume"), updated.rules());
        assertTrue(updated.modelOnly());
        assertFalse(updated.createdAt().isAfter(updated.updatedAt()));
        var copy = svc.copyPlan(first, new ScreeningService.CopyInput(saved.planId(), "趋势副本"));
        assertNotEquals(saved.planId(), copy.planId());
        assertEquals(updated.rules(), copy.rules());
        assertEquals(2, svc.plans(first).size());
        assertTrue(svc.plans(second).isEmpty());
        assertEquals("RESOURCE_NOT_FOUND", code(assertThrows(BusinessException.class,
                () -> svc.copyPlan(second, new ScreeningService.CopyInput(saved.planId(), "越权复制")))));
        assertEquals("RESOURCE_NOT_FOUND", code(assertThrows(BusinessException.class,
                () -> svc.deletePlan(second, saved.planId()))));
        for (int i = 2; i < ScreeningService.MAX_PLANS; i++) {
            svc.savePlan(first, new ScreeningService.PlanInput(null, "方案" + i, List.of("macd"), false));
        }
        assertEquals(ScreeningService.MAX_PLANS, svc.plans(first).size());
        var limit = assertThrows(BusinessException.class,
                () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "超额", List.of("ma"), false)));
        assertEquals("SCREENING_PLAN_LIMIT", limit.code());
        assertEquals(422, limit.status().value());
        svc.deletePlan(first, saved.planId());
        assertEquals(ScreeningService.MAX_PLANS - 1, svc.plans(first).size());
        assertEquals("RESOURCE_NOT_FOUND", code(assertThrows(BusinessException.class, () -> svc.deletePlan(first, saved.planId()))));
        assertThrows(BusinessException.class, () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "   ", List.of("ma"), false)));
        assertThrows(BusinessException.class, () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "x", List.of(), false)));
        assertThrows(BusinessException.class, () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "x", List.of("unknown"), false)));
        assertThrows(BusinessException.class, () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "x".repeat(31), List.of("ma"), false)));
        assertThrows(BusinessException.class, () -> svc.savePlan(first, new ScreeningService.PlanInput(null, "坏\n名", List.of("ma"), false)));
    }

    @Test void runsAreIdempotentConflictDetectedAndTrimmed() {
        var f = new AuthDatabaseFixture();
        var svc = service(f);
        var a = UUID.randomUUID(); var b = UUID.randomUUID();
        user(f, a); user(f, b);
        var first = auth(a); var second = auth(b);
        var plan = svc.savePlan(first, new ScreeningService.PlanInput(null, "突破方案", List.of("high", "ma"), false));
        String runId = UUID.randomUUID().toString();
        var input = new ScreeningService.RunInput(runId, plan.planId(), "被覆盖的名字", List.of("ma", "high"), false,
                "2026-09-30", 10, 8, 2, 1,
                List.of(new ScreeningService.Hit("SZ000002", "", List.of("high")),
                        new ScreeningService.Hit("SH600001", "  样本一  ", List.of("ma", "high"))));
        var saved = svc.saveRun(first, input);
        assertEquals(runId, saved.run().runId());
        assertEquals("突破方案", saved.run().planName());
        assertEquals(List.of("ma", "high"), saved.run().rules());
        assertEquals(2, saved.run().hitCount());
        assertEquals(List.of("SH600001", "SZ000002"), saved.hits().stream().map(h -> h.id()).toList());
        assertEquals("样本一", saved.hits().get(0).name());
        assertEquals("SZ000002", saved.hits().get(1).name());
        assertEquals(List.of("ma", "high"), saved.hits().get(0).rules());
        var replay = svc.saveRun(first, new ScreeningService.RunInput(runId, plan.planId(), "突破方案", List.of("high", "ma"), false,
                "2026-09-30", 10, 8, 2, 1,
                List.of(new ScreeningService.Hit("SH600001", "样本一", List.of("high", "ma")),
                        new ScreeningService.Hit("SZ000002", null, List.of("high")))));
        assertEquals(saved.run().createdAt(), replay.run().createdAt());
        assertEquals(1, svc.runs(first, null, 50).size());
        var conflict = assertThrows(BusinessException.class, () -> svc.saveRun(first, new ScreeningService.RunInput(runId, plan.planId(), null,
                List.of("ma", "high"), false, "2026-09-30", 10, 8, 2, 1,
                List.of(new ScreeningService.Hit("SH600001", null, List.of("ma"))))));
        assertEquals("REQUEST_CONFLICT", conflict.code());
        assertEquals(409, conflict.status().value());
        assertEquals("RESOURCE_NOT_FOUND", code(assertThrows(BusinessException.class, () -> svc.runDetail(second, runId))));
        var other = svc.saveRun(second, new ScreeningService.RunInput(runId, null, "  ", List.of("ma", "high"), false,
                "2026-09-30", 10, 8, 2, 1,
                List.of(new ScreeningService.Hit("SZ000002", "", List.of("high")),
                        new ScreeningService.Hit("SH600001", "  样本一  ", List.of("ma", "high")))));
        assertEquals("", other.run().planName());
        assertEquals(1, svc.runs(second, null, 50).size());
        assertThrows(BusinessException.class, () -> svc.saveRun(first, new ScreeningService.RunInput(UUID.randomUUID().toString(), null, null,
                List.of("ma"), false, "2026-09-30", 10, 8, 1, 0, List.of())));
        assertThrows(BusinessException.class, () -> svc.saveRun(first, new ScreeningService.RunInput(UUID.randomUUID().toString(), null, null,
                List.of("ma"), false, "2026-09-30", 10, 8, 3, 0, List.of())));
        assertThrows(BusinessException.class, () -> svc.saveRun(first, new ScreeningService.RunInput(UUID.randomUUID().toString(), null, null,
                List.of("ma"), false, "2099-01-01", 10, 8, 2, 0, List.of())));
        assertThrows(BusinessException.class, () -> svc.saveRun(first, new ScreeningService.RunInput(UUID.randomUUID().toString(), null, null,
                List.of("ma"), false, "2026-09-30", 10, 8, 2, 0, List.of(new ScreeningService.Hit("HK00700", null, List.of("ma"))))));
        assertThrows(BusinessException.class, () -> svc.saveRun(first, new ScreeningService.RunInput(UUID.randomUUID().toString(), null, null,
                List.of("ma"), false, "2026-09-30", 10, 8, 2, 0, List.of(new ScreeningService.Hit("SH600001", null, List.of("ma")),
                        new ScreeningService.Hit("SH600001", null, List.of("ma"))))));
        // 方案删除后执行历史保留，planId 置空，方案名保留。
        svc.deletePlan(first, plan.planId());
        var retained = svc.runDetail(first, runId);
        assertNull(retained.run().planId());
        assertEquals("突破方案", retained.run().planName());
        // 每个账号仅保留最近 100 条执行记录。
        for (int i = 0; i < ScreeningService.MAX_RUNS + 2; i++) {
            svc.saveRun(first, new ScreeningService.RunInput(UUID.randomUUID().toString(), null, null, List.of("ma"), false,
                    "2026-09-30", 1, 1, 0, 0, List.of()));
        }
        assertEquals(ScreeningService.MAX_RUNS, (int) f.jdbc().queryForObject("SELECT COUNT(*) FROM screening_run WHERE user_id=?", Integer.class, a.toString()));
        assertEquals(1, svc.runs(second, null, 50).size());
        assertEquals(20, svc.runs(first, null, 20).size());
        assertEquals(50, svc.runs(first, null, 50).size());
        assertThrows(BusinessException.class, () -> svc.runs(first, null, 51));
        assertThrows(BusinessException.class, () -> svc.runs(first, null, 0));
    }

    @Test void compareReportsHitAndMissingChanges() {
        var f = new AuthDatabaseFixture();
        var svc = service(f);
        var a = UUID.randomUUID(); var b = UUID.randomUUID();
        user(f, a); user(f, b);
        var first = auth(a); var second = auth(b);
        String fromId = UUID.randomUUID().toString();
        String toId = UUID.randomUUID().toString();
        svc.saveRun(first, new ScreeningService.RunInput(fromId, null, null, List.of("ma"), false, "2026-09-29",
                10, 8, 2, 0, List.of(new ScreeningService.Hit("SH600002", null, List.of("ma")),
                new ScreeningService.Hit("SH600001", null, List.of("ma")))));
        svc.saveRun(first, new ScreeningService.RunInput(toId, null, null, List.of("ma", "rsi"), false, "2026-09-30",
                10, 7, 3, 0, List.of(new ScreeningService.Hit("SH600002", null, List.of("ma")),
                new ScreeningService.Hit("SH600003", null, List.of("rsi")))));
        var diff = svc.compare(first, fromId, toId);
        assertEquals(List.of("SH600003"), diff.hitDiff().added());
        assertEquals(List.of("SH600001"), diff.hitDiff().removed());
        assertEquals(List.of("SH600002"), diff.hitDiff().kept());
        assertEquals(1, diff.hitDiff().addedCount());
        assertEquals(1, diff.hitDiff().removedCount());
        assertEquals(1, diff.hitDiff().keptCount());
        assertTrue(diff.conditionChanged());
        assertTrue(diff.dateChanged());
        assertEquals(2, diff.missingDiff().fromMissing());
        assertEquals(3, diff.missingDiff().toMissing());
        assertEquals(1, diff.missingDiff().delta());
        assertEquals(8, diff.missingDiff().fromParticipated());
        assertEquals(7, diff.missingDiff().toParticipated());
        var same = svc.compare(first, fromId, fromId);
        assertFalse(same.conditionChanged());
        assertFalse(same.dateChanged());
        assertTrue(same.hitDiff().added().isEmpty());
        assertTrue(same.hitDiff().removed().isEmpty());
        assertEquals(List.of("SH600001", "SH600002"), same.hitDiff().kept());
        assertEquals("RESOURCE_NOT_FOUND", code(assertThrows(BusinessException.class, () -> svc.compare(second, fromId, toId))));
    }
}
