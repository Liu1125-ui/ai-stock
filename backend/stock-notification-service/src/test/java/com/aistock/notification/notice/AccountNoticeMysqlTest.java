package com.aistock.notification.notice;

import com.aistock.common.BusinessException;
import com.aistock.notification.inbox.InboxService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class AccountNoticeMysqlTest {
    private static final ObjectMapper MAPPER=new ObjectMapper().findAndRegisterModules();
    private static final String ORIGIN="2026-09-30";
    private static final String[] DATES={"2026-10-08","2026-10-09","2026-10-12","2026-10-13","2026-10-14"};
    private JdbcTemplate db;
    private MoveableClock clock;
    private AccountNoticeService service;
    private UUID owner;

    static final class MoveableClock extends Clock {
        private Instant now=Instant.parse("2026-12-16T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return now;}
        void advance(Duration duration){now=now.plus(duration);}
    }

    @BeforeEach void setup(){
        String url=System.getenv("MAIL_TEST_DB_URL"),password=System.getenv("MAIL_TEST_DB_PASSWORD");
        if(!"jdbc:mysql://127.0.0.1:13316/stock_notification_test?serverTimezone=UTC".equals(url)||password==null)throw new IllegalStateException("isolated DB required");
        db=new JdbcTemplate(new DriverManagerDataSource(url,"root",password));
        Flyway.configure().dataSource(db.getDataSource()).load().migrate();
        clock=new MoveableClock();
        service=new AccountNoticeService(db,MAPPER,clock);
        owner=UUID.randomUUID();
    }

    private ObjectNode completed(UUID target,String key,String instrument,String... dates){
        var body=MAPPER.createObjectNode();
        body.put("noticeKey",key).put("ownerId",target.toString()).put("kind","PREDICTION_COMPLETED")
                .put("predictionId",UUID.randomUUID().toString()).put("instrumentId",instrument);
        var details=body.putObject("details");
        details.put("originDate",ORIGIN);
        var list=details.putArray("targetDates");
        for(var date:dates)list.add(date);
        return body;
    }

    private ObjectNode updated(UUID target,String key,UUID prediction,String instrument,int verified,int due){
        var body=MAPPER.createObjectNode();
        body.put("noticeKey",key).put("ownerId",target.toString()).put("kind","VERIFICATION_UPDATED")
                .put("predictionId",prediction.toString()).put("instrumentId",instrument);
        var details=body.putObject("details");
        details.put("verificationVersionId",UUID.randomUUID().toString())
                .put("verifiedCount",verified).put("dueCount",due);
        return body;
    }

    @Test void createsRendersAndDeduplicatesNotices(){
        var prediction=UUID.randomUUID();
        var completed=completed(owner,"prediction:"+prediction+":completed","SH600030",DATES);
        var first=service.create(completed);
        assertTrue(first.created());
        var duplicate=service.create(completed);
        assertFalse(duplicate.created());
        assertEquals(first.noticeId(),duplicate.noticeId());
        clock.advance(Duration.ofSeconds(5));
        var updated=updated(owner,"verification:"+prediction+":"+UUID.randomUUID(),prediction,"SH600030",3,5);
        var second=service.create(updated);
        assertTrue(second.created());

        var page=service.list(owner,1,20,false);
        assertEquals(2,page.total());
        assertEquals(2,page.unreadCount());
        assertEquals(2,page.items().size());
        assertEquals("预测核验已更新",page.items().get(0).title());
        assertTrue(page.items().get(0).body().contains("已核验 3/5 个已到期交易日"));
        assertEquals("五日预测已完成",page.items().get(1).title());
        assertTrue(page.items().get(1).body().contains("SH600030"));
        assertTrue(page.items().get(1).body().contains("2026-10-08"));
        assertTrue(page.items().get(1).body().contains("2026-10-14"));
        assertEquals("PREDICTION_COMPLETED",page.items().get(1).kind());
    }

    @Test void listPagingUnreadFilterAndReadAreOwnerScoped(){
        var prediction=UUID.randomUUID();
        var older=service.create(completed(owner,"prediction:"+prediction+":completed","SH600030",DATES)).noticeId();
        clock.advance(Duration.ofSeconds(5));
        var newer=service.create(updated(owner,"verification:"+prediction+":"+UUID.randomUUID(),prediction,"SH600030",1,5)).noticeId();

        var firstPage=service.list(owner,1,1,false);
        assertEquals(2,firstPage.total());
        assertEquals(2,firstPage.unreadCount());
        assertEquals(newer,firstPage.items().get(0).id());
        assertEquals(older,service.list(owner,2,1,false).items().get(0).id());

        var read=service.read(owner,newer);
        assertNotNull(read.readAt());
        var readAt=read.readAt();
        clock.advance(Duration.ofMinutes(2));
        assertEquals(readAt,service.read(owner,newer).readAt());
        var unreadOnly=service.list(owner,1,20,true);
        assertEquals(1,unreadOnly.total());
        assertEquals(1,unreadOnly.unreadCount());
        assertEquals(older,unreadOnly.items().get(0).id());
        assertEquals("RESOURCE_NOT_FOUND",assertThrows(BusinessException.class,()->service.read(UUID.randomUUID(),newer)).code());
        assertTrue(service.list(UUID.randomUUID(),1,20,false).items().isEmpty());
    }

    @Test void invalidPayloadsAndKeyConflictsAreRejected(){
        var prediction=UUID.randomUUID();
        var base=completed(owner,"prediction:"+prediction+":completed","SH600030",DATES);
        var wrongKind=base.deepCopy();
        ((ObjectNode)wrongKind).put("kind","OTHER");
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.create(wrongKind)).code());
        var shortDates=completed(owner,"prediction:"+prediction+":short","SH600030",DATES[0],DATES[1]);
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.create(shortDates)).code());
        var extraTop=base.deepCopy();
        ((ObjectNode)extraTop).put("extra",true);
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.create(extraTop)).code());
        var extraDetails=updated(owner,"verification:"+prediction+":"+UUID.randomUUID(),prediction,"SH600030",3,5);
        ((ObjectNode)extraDetails.get("details")).put("extra",true);
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.create(extraDetails)).code());
        var impossible=updated(owner,"verification:"+prediction+":"+UUID.randomUUID(),prediction,"SH600030",4,3);
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.create(impossible)).code());

        service.create(completed(owner,"prediction:"+prediction+":completed","SH600030",DATES));
        assertEquals("NOTICE_KEY_CONFLICT",assertThrows(BusinessException.class,
                ()->service.create(completed(UUID.randomUUID(),"prediction:"+prediction+":completed","SH600030",DATES))).code());
    }

    @Test void unreadCountAddsAlertMessagesAndPredictionNotices(){
        var trigger=UUID.randomUUID();
        var message=UUID.randomUUID();
        db.update("insert into alert_trigger(trigger_id,owner_id,instrument_id,rule_id,trade_date,rule_revision,snapshot_json,created_at) values(?,?,?,?,?,?,?,?)",
                trigger.toString(),owner.toString(),"SH600030",UUID.randomUUID().toString(),java.sql.Date.valueOf("2026-10-09"),0,"{}",Timestamp.from(clock.instant()));
        db.update("insert into inbox_message(message_id,trigger_id,owner_id,created_at,read_at) values(?,?,?,?,null)",
                message.toString(),trigger.toString(),owner.toString(),Timestamp.from(clock.instant()));
        service.create(completed(owner,"prediction:"+UUID.randomUUID()+":completed","SH600030",DATES));
        var inbox=new InboxService(db,MAPPER,clock);
        assertEquals(2,inbox.unreadCount(owner).unreadCount());
        var notice=service.list(owner,1,20,false).items().get(0);
        service.read(owner,notice.id());
        assertEquals(1,inbox.unreadCount(owner).unreadCount());
    }
}
