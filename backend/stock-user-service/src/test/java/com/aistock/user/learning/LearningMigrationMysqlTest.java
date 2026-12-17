package com.aistock.user.learning;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** E 批 V18→V19 升级：保留既有账号、持仓、组合与自选数据；新表可用；重复启动 0 迁移。 */
@Tag("mysql")
class LearningMigrationMysqlTest {
    private static final String[] E_TABLES={"user_preference","risk_quiz_attempt","learning_favorite","learning_quiz_attempt"};

    @Test void upgradesV18ToV19PreservingExistingData(){
        var f=new AuthDatabaseFixture();
        var jdbc=f.jdbc();
        assertEquals("stock_user_test",jdbc.queryForObject("select database()",String.class));
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("18").load().migrate();
        UUID owner=UUID.fromString("99999999-9999-9999-9999-999999999999");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                owner.toString(),owner+"@example.com",owner+"@example.com");
        jdbc.update("INSERT INTO position_book(user_id,revision,updated_at) VALUES (?,3,now(3))",owner.toString());
        jdbc.update("insert into `position`(position_id,user_id,instrument_id,quantity,average_cost,revision,created_at,updated_at) values (?,?,?,?,?,1,now(3),now(3))",
                UUID.randomUUID().toString(),owner.toString(),"SH600030",100L,new java.math.BigDecimal("10.250000"));
        jdbc.update("INSERT INTO watchlist(user_id,instrument_id,created_at) VALUES (?,?,now(3))",owner.toString(),"SZ000002");
        jdbc.update("INSERT INTO portfolio_ledger(user_id,start_date,opening_json,revision,opened_at,updated_at) VALUES (?,?,?,0,now(3),now(3))",
                owner.toString(),java.sql.Date.valueOf("2026-09-01"),"[{\"instrumentId\":\"SH600030\",\"quantity\":100,\"averageCost\":\"10.250000\"}]");
        for(String table:E_TABLES){
            assertEquals(0,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table+" should not exist before V19");
        }
        var latest=Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(4,latest.migrate().migrationsExecuted);
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='19'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='20'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='21'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='22'",Integer.class));
        for(String table:E_TABLES){
            assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table+" should exist after V19");
        }
        // 既有数据保留。
        assertEquals(100L,jdbc.queryForObject("select quantity from `position` where user_id=? and instrument_id='SH600030'",Long.class,owner.toString()));
        assertEquals(3L,jdbc.queryForObject("select revision from position_book where user_id=?",Long.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from watchlist where user_id=? and instrument_id='SZ000002'",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from portfolio_ledger where user_id=?",Integer.class,owner.toString()));
        // 新表可用并满足约束。
        jdbc.update("INSERT INTO user_preference(user_id,home_mode,explanation_style,onboarding_state,revision,updated_at) VALUES (?,?,?,?,?,now(3))",
                owner.toString(),"HOLDINGS","PRO","SAVED",1);
        jdbc.update("INSERT INTO learning_favorite(user_id,article_id,created_at) VALUES (?,?,now(3))",owner.toString(),"indicator-ma");
        jdbc.update("INSERT INTO risk_quiz_attempt(user_id,attempt_id,quiz_version,score,level,answers_json,created_at) VALUES (?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"risk-quiz-v1",56,"BALANCED","[]");
        jdbc.update("INSERT INTO learning_quiz_attempt(user_id,attempt_id,quiz_version,total,correct_count,answers_json,created_at) VALUES (?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"quiz-v1",8,5,"[]");
        assertEquals("HOLDINGS",jdbc.queryForObject("select home_mode from user_preference where user_id=?",String.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from learning_favorite where user_id=?",Integer.class,owner.toString()));
        // 约束拒绝非法枚举/分数。
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO user_preference(user_id,home_mode,explanation_style,onboarding_state,revision,updated_at) VALUES (?,'BAD','PLAIN','SAVED',1,now(3))",owner.toString()));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO risk_quiz_attempt(user_id,attempt_id,quiz_version,score,level,answers_json,created_at) VALUES (?,?,?,?,?,?,now(3))",owner.toString(),UUID.randomUUID().toString(),"risk-quiz-v1",101,"BALANCED","[]"));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO learning_quiz_attempt(user_id,attempt_id,quiz_version,total,correct_count,answers_json,created_at) VALUES (?,?,?,?,?,?,now(3))",owner.toString(),UUID.randomUUID().toString(),"quiz-v1",8,9,"[]"));
        // 重复 migrate 不重复执行，数据保留。
        assertEquals(0,latest.migrate().migrationsExecuted);
        assertEquals(1,jdbc.queryForObject("select count(*) from learning_favorite where user_id=?",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from portfolio_ledger where user_id=?",Integer.class,owner.toString()));
    }
}
