package com.aistock.user.backtest;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** F 批 V19→V20 升级：保留既有账号、持仓、组合、自选与 E 批学习数据；新表可用；重复启动 0 迁移。 */
@Tag("mysql")
class BacktestMigrationMysqlTest {
    private static final String[] F_TABLES={"backtest_strategy","backtest_run"};

    @Test void upgradesV19ToV20PreservingExistingDataAndEnforcesConstraints(){
        var f=new AuthDatabaseFixture();
        var jdbc=f.jdbc();
        assertEquals("stock_user_test",jdbc.queryForObject("select database()",String.class));
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("19").load().migrate();
        UUID owner=UUID.fromString("99999999-9999-9999-9999-999999999999");
        jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                owner.toString(),owner+"@example.com",owner+"@example.com");
        jdbc.update("INSERT INTO position_book(user_id,revision,updated_at) VALUES (?,3,now(3))",owner.toString());
        jdbc.update("insert into `position`(position_id,user_id,instrument_id,quantity,average_cost,revision,created_at,updated_at) values (?,?,?,?,?,1,now(3),now(3))",
                UUID.randomUUID().toString(),owner.toString(),"SH600030",100L,new java.math.BigDecimal("10.250000"));
        jdbc.update("INSERT INTO watchlist(user_id,instrument_id,created_at) VALUES (?,?,now(3))",owner.toString(),"SZ000002");
        jdbc.update("INSERT INTO portfolio_ledger(user_id,start_date,opening_json,revision,opened_at,updated_at) VALUES (?,?,?,0,now(3),now(3))",
                owner.toString(),java.sql.Date.valueOf("2026-09-01"),"[{\"instrumentId\":\"SH600030\",\"quantity\":100,\"averageCost\":\"10.250000\"}]");
        jdbc.update("INSERT INTO user_preference(user_id,home_mode,explanation_style,onboarding_state,revision,updated_at) VALUES (?,?,?,?,?,now(3))",
                owner.toString(),"HOLDINGS","PRO","SAVED",1);
        jdbc.update("INSERT INTO learning_favorite(user_id,article_id,created_at) VALUES (?,?,now(3))",owner.toString(),"indicator-ma");
        for(String table:F_TABLES){
            assertEquals(0,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table+" should not exist before V20");
        }
        var latest=Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
        assertEquals(3,latest.migrate().migrationsExecuted);
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='20'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='21'",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='22'",Integer.class));
        for(String table:F_TABLES){
            assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name=?",Integer.class,table),table+" should exist after V20");
        }
        // 既有数据保留。
        assertEquals(100L,jdbc.queryForObject("select quantity from `position` where user_id=? and instrument_id='SH600030'",Long.class,owner.toString()));
        assertEquals(3L,jdbc.queryForObject("select revision from position_book where user_id=?",Long.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from watchlist where user_id=? and instrument_id='SZ000002'",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from portfolio_ledger where user_id=?",Integer.class,owner.toString()));
        assertEquals("HOLDINGS",jdbc.queryForObject("select home_mode from user_preference where user_id=?",String.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from learning_favorite where user_id=?",Integer.class,owner.toString()));
        // 新表可写入中文名称、中文 JSON 与约束内的合法策略。
        String strategyId=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),strategyId,"双均线策略","DUAL_MA","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),
                1_000_000L,100,500,1000,20,10,2,3);
        assertEquals("双均线策略",jdbc.queryForObject("select name from backtest_strategy where user_id=? and strategy_id=?",String.class,owner.toString(),strategyId));
        String runId=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO backtest_run(user_id,run_id,strategy_id,request_hash,strategy_json,result_json,created_at) VALUES (?,?,?,?,?,?,now(3))",
                owner.toString(),runId,strategyId,"a".repeat(64),"{\"name\":\"双均线策略\"}","{\"note\":\"中文结果\"}");
        assertEquals("中文结果",jdbc.queryForObject("select json_unquote(json_extract(result_json,'$.note')) from backtest_run where user_id=? and run_id=?",String.class,owner.toString(),runId));
        // 约束拒绝非法枚举、窗口、资金、费率与 JSON。
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"非法","GRID","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,500,1000,20,10,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"持有","BUY_HOLD","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,500,1000,20,10,2,3));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"同窗口","DUAL_MA","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,500,1000,20,10,3,3));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"缺窗口","DUAL_MA","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,500,1000,20,10,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"零资金","BUY_HOLD","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),0L,100,500,1000,20,10,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"超佣","BUY_HOLD","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,10001,500,1000,20,10,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"超低佣","BUY_HOLD","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,100001,1000,20,10,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"负印花","BUY_HOLD","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,500,-1,20,10,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),"超滑点","BUY_HOLD","SH600030",java.sql.Date.valueOf("2026-01-05"),java.sql.Date.valueOf("2026-01-09"),1_000_000L,100,500,1000,20,10001,null,null));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_run(user_id,run_id,strategy_id,request_hash,strategy_json,result_json,created_at) VALUES (?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),UUID.randomUUID().toString(),"b".repeat(64),"{}","{}"));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_run(user_id,run_id,strategy_id,request_hash,strategy_json,result_json,created_at) VALUES (?,?,?,?,?,?,now(3))",
                owner.toString(),UUID.randomUUID().toString(),strategyId,"b".repeat(64),"{}","not-json"));
        assertThrows(Exception.class,()->jdbc.update("INSERT INTO backtest_run(user_id,run_id,strategy_id,request_hash,strategy_json,result_json,created_at) VALUES (?,?,?,?,?,?,now(3))",
                UUID.randomUUID().toString(),UUID.randomUUID().toString(),strategyId,"b".repeat(64),"{}","{}"));
        assertEquals(1,jdbc.queryForObject("select count(*) from backtest_strategy where user_id=?",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from backtest_run where user_id=?",Integer.class,owner.toString()));
        // 重复 migrate 不重复执行，数据保留。
        assertEquals(0,latest.migrate().migrationsExecuted);
        assertEquals(1,jdbc.queryForObject("select count(*) from backtest_strategy where user_id=?",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from backtest_run where user_id=?",Integer.class,owner.toString()));
        assertEquals(1,jdbc.queryForObject("select count(*) from learning_favorite where user_id=?",Integer.class,owner.toString()));
    }
}
