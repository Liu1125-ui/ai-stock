package com.aistock.notification.alertmail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("mysql")
class TechnicalSignalCodesUpgradeMysqlTest {
    private final String owner = UUID.randomUUID().toString();
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanup() {
        if (jdbc != null) {
            jdbc.update("delete from technical_signal where owner_id=?", owner);
            jdbc.update("delete from technical_subscription where owner_id=?", owner);
        }
    }

    @Test
    void upgradesFromV10WideningResultCodesWhileKeepingRows() {
        String url = System.getenv("MAIL_TEST_DB_URL");
        String password = System.getenv("MAIL_TEST_DB_PASSWORD");
        if (!"jdbc:mysql://127.0.0.1:13316/stock_notification_test?serverTimezone=UTC".equals(url)
                || password == null || password.isBlank()) {
            throw new IllegalStateException("isolated notification database required");
        }
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, "root", password);
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        jdbc = new JdbcTemplate(dataSource);

        var atV10 = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
                .cleanDisabled(false).target("10").load();
        atV10.clean();
        var baseline = atV10.migrate();
        assertEquals(10, baseline.migrationsExecuted);
        assertEquals("10", jdbc.queryForObject(
                "select version from flyway_schema_history where success=1 order by installed_rank desc limit 1", String.class));

        jdbc.update("insert into technical_subscription(owner_id,stock,revision,since_day,result_code,mail_account,mail_since) "
                + "values(?,'SH600030','rev','2026-10-01','UP',7,'2026-10-09')", owner);
        jdbc.update("insert into technical_signal(owner_id,stock,trade_day,result_code,source_version,mail_state,mail_attempts) "
                + "values(?,'SH600030','2026-10-10','DOWN_VOLUME','v1','NOT_REQUESTED',0)", owner);

        var latest = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load();
        var upgraded = latest.migrate();
        assertEquals(2, upgraded.migrationsExecuted);
        assertEquals("12", jdbc.queryForObject(
                "select version from flyway_schema_history where success=1 order by installed_rank desc limit 1", String.class));
        assertEquals(64, jdbc.queryForObject(
                "select character_maximum_length from information_schema.columns where table_schema=database() "
                        + "and table_name='technical_subscription' and column_name='result_code'", Integer.class));
        assertEquals(64, jdbc.queryForObject(
                "select character_maximum_length from information_schema.columns where table_schema=database() "
                        + "and table_name='technical_signal' and column_name='result_code'", Integer.class));
        assertEquals("DOWN_VOLUME", jdbc.queryForObject(
                "select result_code from technical_signal where owner_id=? and stock='SH600030' and trade_day='2026-10-10'",
                String.class, owner));
        assertEquals("UP", jdbc.queryForObject(
                "select result_code from technical_subscription where owner_id=? and stock='SH600030'", String.class, owner));

        String extended = "DOWN_VOLUME_FALL3_BRKDOWN";
        assertTrue(extended.length() > 24);
        jdbc.update("insert into technical_signal(owner_id,stock,trade_day,result_code,source_version,mail_state,mail_attempts) "
                + "values(?,'SZ000002','2026-10-10',?,'v1','NOT_REQUESTED',0)", owner, extended);
        jdbc.update("update technical_subscription set result_code=? where owner_id=? and stock='SH600030'", extended, owner);
        assertEquals(extended, jdbc.queryForObject(
                "select result_code from technical_signal where owner_id=? and stock='SZ000002'", String.class, owner));
        assertEquals(extended, jdbc.queryForObject(
                "select result_code from technical_subscription where owner_id=? and stock='SH600030'", String.class, owner));

        var repeated = latest.migrate();
        assertEquals(0, repeated.migrationsExecuted);
        assertEquals(extended, jdbc.queryForObject(
                "select result_code from technical_subscription where owner_id=? and stock='SH600030'", String.class, owner));
    }
}
