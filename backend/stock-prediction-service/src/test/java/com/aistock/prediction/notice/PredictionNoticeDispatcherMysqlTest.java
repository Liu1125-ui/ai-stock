package com.aistock.prediction.notice;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class PredictionNoticeDispatcherMysqlTest {
    static final class MoveableClock extends Clock {
        private Instant now;
        MoveableClock(Instant now){this.now=now;}
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return now;}
        void advance(Duration duration){now=now.plus(duration);}
    }
    private JdbcTemplate db;
    private MoveableClock clock;
    private final PredictionNoticeDispatcher.Settings settings=new PredictionNoticeDispatcher.Settings(true,30,2,10);

    @BeforeEach void setup(){
        String url=System.getenv("PREDICTION_TEST_DB_URL"),password=System.getenv("PREDICTION_TEST_DB_PASSWORD");
        if(!"jdbc:mysql://127.0.0.1:13316/stock_prediction_test?serverTimezone=UTC".equals(url)||password==null||password.isBlank())throw new IllegalStateException("isolated DB required");
        var ds=new DriverManagerDataSource(url,"root",password);ds.setDriverClassName("com.mysql.cj.jdbc.Driver");
        db=new JdbcTemplate(ds);
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        db.update("delete from prediction_notice_outbox");
        clock=new MoveableClock(Instant.parse("2026-12-16T00:00:00Z"));
    }

    private void row(String key,String state,int attempts,Instant next,Instant lease,String token){
        var now=Timestamp.from(clock.instant());
        db.update("""
            insert into prediction_notice_outbox(notice_key,prediction_id,owner_id,kind,request_json,state,attempts,
              next_attempt_at,lease_until,claim_token,created_at,updated_at) values(?,?,?,?,?,?,?,?,?,?,?,?)
            """,key,UUID.randomUUID().toString(),UUID.randomUUID().toString(),"PREDICTION_COMPLETED",
            "{\"noticeKey\":\""+key+"\"}",state,attempts,Timestamp.from(next),lease==null?null:Timestamp.from(lease),token,now,now);
    }

    @Test void deliversPendingRowAndMarksItDelivered() {
        var delivered=new AtomicReference<String>();
        var dispatcher=new PredictionNoticeDispatcher(db,clock,delivered::set,settings);
        row("fixture-success","PENDING",0,clock.instant(),null,null);
        assertEquals(1,dispatcher.dispatchBatch(10));
        assertEquals("{\"noticeKey\":\"fixture-success\"}",delivered.get());
        var state=db.queryForMap("select state,attempts,delivered_at,claim_token,lease_until from prediction_notice_outbox where notice_key='fixture-success'");
        assertEquals("DELIVERED",state.get("state"));
        assertEquals(1,((Number)state.get("attempts")).intValue());
        assertNotNull(state.get("delivered_at"));
        assertNull(state.get("claim_token"));
        assertNull(state.get("lease_until"));
    }

    @Test void failureRetriesAfterBackoffAndKeepsTheClaimRecoverable() {
        var calls=new AtomicInteger();
        var delivered=new AtomicReference<String>();
        PredictionNoticeDispatcher.Transport transport=request->{
            if(calls.incrementAndGet()==1)throw new IllegalStateException("transport boom");
            delivered.set(request);
        };
        var dispatcher=new PredictionNoticeDispatcher(db,clock,transport,settings);
        row("fixture-retry","PENDING",0,clock.instant(),null,null);
        assertEquals(1,dispatcher.dispatchBatch(10));
        var failed=db.queryForMap("select state,attempts,last_error,next_attempt_at,claim_token from prediction_notice_outbox where notice_key='fixture-retry'");
        assertEquals("PENDING",failed.get("state"));
        assertEquals(1,((Number)failed.get("attempts")).intValue());
        assertTrue(((String)failed.get("last_error")).contains("transport boom"));
        assertNull(failed.get("claim_token"));
        assertTrue(((Timestamp)failed.get("next_attempt_at")).toInstant().isAfter(clock.instant()));
        assertEquals(0,dispatcher.dispatchBatch(10));
        clock.advance(Duration.ofSeconds(2));
        assertEquals(1,dispatcher.dispatchBatch(10));
        assertEquals("{\"noticeKey\":\"fixture-retry\"}",delivered.get());
        var retried=db.queryForMap("select state,attempts,delivered_at from prediction_notice_outbox where notice_key='fixture-retry'");
        assertEquals("DELIVERED",retried.get("state"));
        assertEquals(2,((Number)retried.get("attempts")).intValue());
        assertNotNull(retried.get("delivered_at"));
    }

    @Test void expiredLeaseIsReclaimedAndDisabledDispatcherDoesNothing() {
        var delivered=new AtomicReference<String>();
        var dispatcher=new PredictionNoticeDispatcher(db,clock,delivered::set,settings);
        row("fixture-lease","CLAIMED",1,clock.instant().minusSeconds(30),clock.instant().minusSeconds(1),"old-token");
        assertEquals(1,dispatcher.dispatchBatch(10));
        assertEquals("{\"noticeKey\":\"fixture-lease\"}",delivered.get());
        var state=db.queryForMap("select state,attempts,claim_token from prediction_notice_outbox where notice_key='fixture-lease'");
        assertEquals("DELIVERED",state.get("state"));
        assertEquals(2,((Number)state.get("attempts")).intValue());
        assertNull(state.get("claim_token"));

        delivered.set(null);
        var disabled=new PredictionNoticeDispatcher(db,clock,delivered::set,new PredictionNoticeDispatcher.Settings(false,30,2,10));
        row("fixture-disabled","PENDING",0,clock.instant(),null,null);
        assertEquals(0,disabled.dispatchBatch(10));
        assertNull(delivered.get());
        assertEquals("PENDING",db.queryForObject("select state from prediction_notice_outbox where notice_key='fixture-disabled'",String.class));
    }
}
