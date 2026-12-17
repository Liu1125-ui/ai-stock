package com.aistock.user.watchlist;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class BatchCUpgradeMysqlTest {
    @Test void upgradesV15ToV17MigratingLegacyLabelsAndRepeatsWithoutApplyingAgain() {
        var f = new AuthDatabaseFixture();
        var jdbc = f.jdbc();
        assertEquals("stock_user_test", jdbc.queryForObject("select database()", String.class));
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("15").load().migrate();
        UUID owner = UUID.fromString("77777777-7777-7777-7777-777777777777");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                owner.toString(), owner + "@example.com", owner + "@example.com");
        for (String id : new String[]{"SH600030", "SZ000002"}) {
            jdbc.update("INSERT INTO watchlist(user_id,instrument_id,created_at) VALUES (?,?,now(3))", owner.toString(), id);
        }
        jdbc.update("INSERT INTO watchlist_label(user_id,instrument_id,label,pinned) VALUES (?,?,?,?)", owner.toString(), "SH600030", "银行观察", true);
        jdbc.update("INSERT INTO watchlist_label(user_id,instrument_id,label,pinned) VALUES (?,?,?,?)", owner.toString(), "SZ000002", "", false);
        for (String table : new String[]{"screening_plan", "screening_run", "watchlist_group_member", "watchlist_note"}) {
            assertEquals(0, jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?", Integer.class, table),
                    table + " should not exist before upgrade");
        }
        var latest = Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(7, latest.migrate().migrationsExecuted);
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='16'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='17'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='18'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='19'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='20'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='21'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='22'", Integer.class));
        for (String table : new String[]{"screening_plan", "screening_run", "watchlist_group_member", "watchlist_note"}) {
            assertEquals(1, jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?", Integer.class, table),
                    table + " should exist after upgrade");
        }
        // 旧 label 列迁移为分组记录，空标签不迁移，置顶保留。
        assertEquals(1, jdbc.queryForObject("select count(*) from watchlist_group_member where user_id=?", Integer.class, owner.toString()));
        assertEquals("银行观察", jdbc.queryForObject("select group_name from watchlist_group_member where user_id=? and instrument_id='SH600030'", String.class, owner.toString()));
        assertEquals(true, jdbc.queryForObject("select pinned from watchlist_label where user_id=? and instrument_id='SH600030'", Boolean.class, owner.toString()));
        assertEquals("银行观察", jdbc.queryForObject("select label from watchlist_label where user_id=? and instrument_id='SH600030'", String.class, owner.toString()));
        // 升级后新表可用，且自选删除级联清理分组归属。
        UUID noteId = UUID.randomUUID();
        jdbc.update("INSERT INTO watchlist_note(user_id,note_id,instrument_id,body,prediction_id,created_at) VALUES (?,?,?,?,null,now(3))",
                owner.toString(), noteId.toString(), "SH600030", "升级后的笔记");
        jdbc.update("INSERT INTO screening_plan(user_id,plan_id,name,rules_json,model_only,created_at,updated_at) VALUES (?,?,?,?,false,now(3),now(3))",
                owner.toString(), UUID.randomUUID().toString(), "升级后的方案", "[\"ma\"]");
        assertEquals(1, jdbc.queryForObject("select count(*) from watchlist_note where user_id=?", Integer.class, owner.toString()));
        assertEquals(1, jdbc.queryForObject("select count(*) from screening_plan where user_id=?", Integer.class, owner.toString()));
        jdbc.update("DELETE FROM watchlist WHERE user_id=? AND instrument_id='SH600030'", owner.toString());
        assertEquals(0, jdbc.queryForObject("select count(*) from watchlist_group_member where user_id=?", Integer.class, owner.toString()));
        // 重复启动不重复迁移，数据保留。
        assertEquals(0, latest.migrate().migrationsExecuted);
        assertEquals(1, jdbc.queryForObject("select count(*) from watchlist_note where note_id=?", Integer.class, noteId.toString()));
        assertEquals(1, jdbc.queryForObject("select count(*) from screening_plan where user_id=?", Integer.class, owner.toString()));
    }
}
