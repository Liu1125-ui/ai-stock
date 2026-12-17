package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class WatchlistGroupsMysqlTest {
    private UsernamePasswordAuthenticationToken auth(UUID id) {
        return new UsernamePasswordAuthenticationToken(new Identity(id, "USER", false, 1), null);
    }
    private void user(AuthDatabaseFixture f, UUID id) {
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) "
                        + "VALUES (?,?,?,?,?,'USER','ENABLED','tester',1,?)", id.toString(), id + "@example.com", id + "@example.com",
                java.sql.Timestamp.from(f.clock().instant()), "$2a$12$" + "a".repeat(53), java.sql.Timestamp.from(f.clock().instant()));
    }
    private WatchlistGroups groups(AuthDatabaseFixture f) {
        return new WatchlistGroups(f.jdbc(), new DataSourceTransactionManager(f.jdbc().getDataSource()), f.clock());
    }
    private static String code(Throwable error) { return ((BusinessException) error).code(); }

    @Test void multiGroupPinningDeletionAndIsolation() {
        var f = new AuthDatabaseFixture();
        var db = f.jdbc();
        var repo = new WatchlistRepository(db);
        var a = UUID.randomUUID(); var b = UUID.randomUUID();
        user(f, a); user(f, b);
        var first = auth(a); var second = auth(b);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
        var storage = new PersonalStorage(db);
        for (String id : List.of("SH600030", "SZ000002", "HK00700")) repo.add(a, id, f.clock().instant());
        repo.add(b, "SH600031", f.clock().instant());
        tx.executeWithoutResult(s -> storage.update(first, List.of(new PersonalStorage.Label("SH600030", null, true),
                new PersonalStorage.Label("SZ000002", null, false))));

        var service = groups(f);
        var state = service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030", "SZ000002"), "bank", true));
        assertEquals(List.of(new WatchlistGroups.Group("bank", 2)), state.groups());
        state = service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030"), "tech", true));
        assertEquals(List.of(new WatchlistGroups.Group("bank", 2), new WatchlistGroups.Group("tech", 1)), state.groups());
        var sh = state.labels().stream().filter(l -> l.id().equals("SH600030")).findFirst().orElseThrow();
        assertEquals(List.of("bank", "tech"), sh.groups());
        assertTrue(sh.pinned());
        assertEquals(3, state.labels().size());
        assertEquals("HK00700", state.labels().get(0).id());
        assertEquals("SH600030", state.labels().get(1).id());
        assertTrue(state.labels().get(0).groups().isEmpty());

        // 移除一只股票的一组，不影响其他组与置顶，也不改旧标签列。
        state = service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030"), "bank", false));
        sh = state.labels().stream().filter(l -> l.id().equals("SH600030")).findFirst().orElseThrow();
        assertEquals(List.of("tech"), sh.groups());
        assertTrue(sh.pinned());
        assertEquals(3, repo.count(a));

        // 删除组只清归属，保留自选、置顶与其他组。
        state = service.deleteGroup(first, "tech");
        assertEquals(List.of(new WatchlistGroups.Group("bank", 1)), state.groups());
        assertEquals(3, repo.count(a));
        state = service.deleteGroup(first, "tech");
        assertEquals(List.of(new WatchlistGroups.Group("bank", 1)), state.groups());
        assertTrue(state.labels().stream().filter(l -> l.id().equals("SH600030")).findFirst().orElseThrow().pinned());

        // 跨账号隔离与非自选 409。
        assertTrue(service.state(second).groups().isEmpty());
        assertEquals(1, service.state(second).labels().size());
        var notMine = assertThrows(BusinessException.class,
                () -> service.updateMembers(second, new WatchlistGroups.MemberInput(List.of("SH600030"), "bank", true)));
        assertEquals("WATCHLIST_GROUP_NOT_MEMBER", notMine.code());
        assertEquals(409, notMine.status().value());
        assertTrue(service.state(second).groups().isEmpty());
        assertEquals(0, (int) db.queryForObject("SELECT COUNT(*) FROM watchlist_group_member WHERE user_id=?", Integer.class, b.toString()));

        // 自选删除级联清除分组归属。
        repo.delete(a, "SZ000002");
        assertEquals(List.of(), service.state(first).groups());
        assertEquals(0, (int) db.queryForObject("SELECT COUNT(*) FROM watchlist_group_member WHERE user_id=? AND instrument_id='SZ000002'", Integer.class, a.toString()));

        // 校验。
        for (var bad : List.of(
                new WatchlistGroups.MemberInput(List.of(), "bank", true),
                new WatchlistGroups.MemberInput(java.util.Collections.nCopies(21, "SH600030"), "bank", true),
                new WatchlistGroups.MemberInput(List.of("SH600030", "SH600030"), "bank", true),
                new WatchlistGroups.MemberInput(List.of("BAD"), "bank", true),
                new WatchlistGroups.MemberInput(List.of("SH600030"), "   ", true),
                new WatchlistGroups.MemberInput(List.of("SH600030"), "x".repeat(17), true),
                new WatchlistGroups.MemberInput(List.of("SH600030"), "坏\n组", true),
                new WatchlistGroups.MemberInput(List.of("SH600030"), "bank", null))) {
            assertEquals("VALIDATION_FAILED", code(assertThrows(BusinessException.class, () -> service.updateMembers(first, bad))));
        }
        assertThrows(BusinessException.class, () -> service.deleteGroup(first, ""));
    }

    @Test void groupCountIsLimitedPerAccount() {
        var f = new AuthDatabaseFixture();
        var repo = new WatchlistRepository(f.jdbc());
        var a = UUID.randomUUID();
        user(f, a);
        var first = auth(a);
        repo.add(a, "SH600030", f.clock().instant());
        var service = groups(f);
        for (int i = 1; i <= WatchlistGroups.MAX_GROUPS; i++) {
            service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030"), String.format("g%02d", i), true));
        }
        assertEquals(WatchlistGroups.MAX_GROUPS, service.state(first).groups().size());
        // 已存在组继续加入不算新组。
        service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030"), "g20", true));
        var limit = assertThrows(BusinessException.class,
                () -> service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030"), "g21", true)));
        assertEquals("WATCHLIST_GROUP_LIMIT", limit.code());
        assertEquals(422, limit.status().value());
        service.deleteGroup(first, "g01");
        service.updateMembers(first, new WatchlistGroups.MemberInput(List.of("SH600030"), "g21", true));
        assertEquals(WatchlistGroups.MAX_GROUPS, service.state(first).groups().size());
    }
}
