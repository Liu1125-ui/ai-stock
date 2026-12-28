package com.aistock.user.portfolio;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** D/E 批迁移：空库全量初始化与 V17→最新升级（保留既有持仓/自选数据，重复 migrate 0）。 */
@Tag("mysql")
class PortfolioMigrationMysqlTest {
    private static final String[] D_TABLES={"portfolio_ledger","portfolio_tx","portfolio_valuation"};
    private static final String[] E_TABLES={"user_preference","risk_quiz_attempt","learning_favorite","learning_quiz_attempt"};

    @Test void initializesEmptyDatabaseAndRepeatsWithoutMigratingAgain(){
        var f=new AuthDatabaseFixture();
        var jdbc=f.jdbc();
        assertEquals("stock_user_test",jdbc.queryForObject("select database()",String.class));
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        var flyway=Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(22,flyway.migrate().migrationsExecuted);
        for(String table:D_TABLES){
            assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table);
        }
        for(String table:E_TABLES){
            assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table);
        }
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='18'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='19'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='20'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='21'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='22'",Integer.class));
        assertEquals(0,flyway.migrate().migrationsExecuted);
    }

    @Test void upgradesV17ToLatestPreservingPositionsAndWatchlist(){
        var f=new AuthDatabaseFixture();
        var jdbc=f.jdbc();
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("17").load().migrate();
        UUID owner=UUID.fromString("88888888-8888-8888-8888-888888888888");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                owner.toString(),owner+"@example.com",owner+"@example.com");
        jdbc.update("INSERT INTO position_book(user_id,revision,updated_at) VALUES (?,3,now(3))",owner.toString());
        jdbc.update("insert into `position`(position_id,user_id,instrument_id,quantity,average_cost,revision,created_at,updated_at) values (?,?,?,?,?,1,now(3),now(3))",
                UUID.randomUUID().toString(),owner.toString(),"SH600030",100L,new java.math.BigDecimal("10.250000"));
        jdbc.update("INSERT INTO watchlist(user_id,instrument_id,created_at) VALUES (?,?,now(3))",owner.toString(),"SZ000002");
        for(String table:D_TABLES){
            assertEquals(0,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table);
        }
        var latest=Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(5,latest.migrate().migrationsExecuted);
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='18'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='19'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='20'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='21'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='22'",Integer.class));
        for(String table:D_TABLES){
            assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table);
        }
        for(String table:E_TABLES){
            assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table);
        }
        // 既有数据保留。
        assertEquals(100L,jdbc.queryForObject("select quantity from `position` where user_id=? and instrument_id='SH600030'",Long.class,owner.toString()));
        assertEquals(3L,jdbc.queryForObject("select revision from position_book where user_id=?",Long.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from watchlist where user_id=? and instrument_id='SZ000002'",Integer.class,owner.toString()));
        // 新表可用。
        jdbc.update("INSERT INTO portfolio_ledger(user_id,start_date,opening_json,revision,opened_at,updated_at) VALUES (?,?,?,0,now(3),now(3))",
                owner.toString(),java.sql.Date.valueOf("2026-09-01"),"[{\"instrumentId\":\"SH600030\",\"quantity\":100,\"averageCost\":\"10.250000\"}]");
        jdbc.update("INSERT INTO portfolio_tx(user_id,seq_no,tx_id,type,instrument_id,trade_date,quantity,price_fen,fee_fen,amount_fen,note,payload_hash,created_at) VALUES (?,1,?,'BUY','SH600030','2026-09-02',10,1000,0,-10000,'',?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"b".repeat(64));
        jdbc.update("INSERT INTO user_preference(user_id,home_mode,explanation_style,onboarding_state,revision,updated_at) VALUES (?,'PRO','PRO','SAVED',1,now(3))",owner.toString());
        // 重复 migrate 不重复执行，且既有数据保留。
        assertEquals(0,latest.migrate().migrationsExecuted);
        assertEquals(1,jdbc.queryForObject("select count(*) from portfolio_tx where user_id=?",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from `position` where user_id=?",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from user_preference where user_id=?",Integer.class,owner.toString()));
    }
}
