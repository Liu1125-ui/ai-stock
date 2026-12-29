package com.aistock.user.watchlist;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class SimulationOrderUpgradeMysqlTest {
 @Test void upgradesV14KeepsOldLedgerAndRepeatsWithoutApplyingAgain(){
  var f=new AuthDatabaseFixture();var jdbc=f.jdbc();
  assertEquals("stock_user_test",jdbc.queryForObject("select database()",String.class));
  Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
  Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("14").load().migrate();
  UUID owner=UUID.fromString("66666666-6666-6666-6666-666666666666");
  jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",owner.toString(),owner+"@example.com",owner+"@example.com");
  jdbc.update("insert into simulation_account(user_id,initial_cash_fen,revision,created_at,updated_at) values(?,200000,1,now(3),now(3))",owner.toString());
  jdbc.update("insert into simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note) values(?,1,?,?,?,?,?,?,'旧流水')",owner.toString(),UUID.randomUUID().toString(),"SH600030","2026-12-15",100,1010,501);
  assertEquals(0,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name='simulation_order'",Integer.class));

  var latest=Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
  assertEquals(8,latest.migrate().migrationsExecuted);
  for(String version:new String[]{"15","16","17","18","19","20","21","22"})assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version=?",Integer.class,version));
  assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name='simulation_order'",Integer.class));
  assertEquals(1,jdbc.queryForObject("select count(*) from simulation_trade where user_id=? and note='旧流水' and prediction_id is null",Integer.class,owner.toString()));
  assertEquals(200000L,jdbc.queryForObject("select initial_cash_fen from simulation_account where user_id=?",Long.class,owner.toString()));
  // 新表约束：买入冻结金额必须为正、成交字段必须齐全。
  assertThrows(Exception.class,()->jdbc.update("insert into simulation_order(order_id,user_id,instrument_id,side,qty,limit_price_fen,fee_upper_fen,reserve_cash_fen,status,reason_code,reason,submitted_date,target_date,created_at,updated_at) values(?,?,?,1,100,1000,501,0,'PENDING','WAITING_CALENDAR','等待',?,null,now(3),now(3))",UUID.randomUUID().toString(),owner.toString(),"SH600030","2026-12-15"));
  assertThrows(Exception.class,()->jdbc.update("insert into simulation_order(order_id,user_id,instrument_id,side,qty,limit_price_fen,fee_upper_fen,reserve_cash_fen,status,reason_code,reason,submitted_date,target_date,created_at,updated_at) values(?,?,?,1,100,1000,501,100501,'FILLED','FILLED','成交',?,null,now(3),now(3))",UUID.randomUUID().toString(),owner.toString(),"SH600030","2026-12-15"));
  // 合法待处理委托可写入。
  UUID orderId=UUID.randomUUID();
  jdbc.update("insert into simulation_order(order_id,user_id,instrument_id,side,qty,limit_price_fen,fee_upper_fen,reserve_cash_fen,status,reason_code,reason,submitted_date,target_date,created_at,updated_at) values(?,?,?,1,100,1000,501,100501,'PENDING','WAITING_CALENDAR','等待',?,null,now(3),now(3))",orderId.toString(),owner.toString(),"SH600030","2026-12-15");
  // 重复启动不重复迁移，旧数据与新表记录保留。
  assertEquals(0,latest.migrate().migrationsExecuted);
  assertEquals(1,jdbc.queryForObject("select count(*) from simulation_order where order_id=?",Integer.class,orderId.toString()));
  assertEquals(1,jdbc.queryForObject("select count(*) from simulation_trade where user_id=?",Integer.class,owner.toString()));
 }
}
