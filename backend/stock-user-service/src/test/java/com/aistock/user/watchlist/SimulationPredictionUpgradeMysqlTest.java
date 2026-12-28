package com.aistock.user.watchlist;

import com.aistock.user.support.AuthDatabaseFixture;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class SimulationPredictionUpgradeMysqlTest {
 @Test void upgradesV13KeepsLegacyRowsAndRepeatsWithoutApplyingAgain(){
  var f=new AuthDatabaseFixture();var jdbc=f.jdbc();
  assertEquals("stock_user_test",jdbc.queryForObject("select database()",String.class));
  // Strictly disposable schema only: build V13 with a legacy simulation trade before applying V14.
  Flyway.configure().dataSource(jdbc.getDataSource()).schemas("stock_user_test").cleanDisabled(false).load().clean();
  Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").target("13").load().migrate();
  UUID owner=UUID.fromString("55555555-5555-5555-5555-555555555555");
  jdbc.update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",owner.toString(),owner+"@example.com",owner+"@example.com");
  jdbc.update("insert into simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note) values(?,1,?,?,?,?,?,?,'')",owner.toString(),UUID.randomUUID().toString(),"SH600030","2026-12-15",100,1010,5);

  var latest=Flyway.configure().dataSource(jdbc.getDataSource()).locations("classpath:db/migration").load();
  var pending=latest.info().pending();
  assertEquals("14",pending[0].getVersion().getVersion());
  assertEquals(pending.length,latest.migrate().migrationsExecuted);
  assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where success=1 and version='14'",Integer.class));
  assertEquals(1,jdbc.queryForObject("select count(*) from simulation_trade where user_id=? and prediction_id is null and prediction_origin_date is null and prediction_model_version_id is null and prediction_reason is null and prediction_recorded_at is null",Integer.class,owner.toString()));
  assertEquals(1,jdbc.queryForObject("select count(*) from information_schema.table_constraints where table_schema=database() and table_name='simulation_trade' and constraint_name='ck_sim_trade_prediction' and constraint_type='CHECK'",Integer.class));
  // Partial prediction link is rejected by the check constraint.
  assertThrows(Exception.class,()->jdbc.update("update simulation_trade set prediction_id=? where user_id=?",UUID.randomUUID().toString(),owner.toString()));
  // Repeat startup does not apply migrations again and keeps the legacy row.
  assertEquals(0,latest.migrate().migrationsExecuted);
  assertEquals(1,jdbc.queryForObject("select count(*) from simulation_trade where user_id=?",Integer.class,owner.toString()));
 }
}
