package com.aistock.market.refresh;
import com.aistock.common.BusinessException;
import com.aistock.market.ingestion.*;
import com.aistock.market.quotation.*;
import com.aistock.market.support.MarketDatabaseFixture;
import com.aistock.market.version.MarketVersionRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
@Tag("mysql")
class RefreshMysqlTest {
    private final LocalDate start=LocalDate.of(2026,9,24);
    private MarketCandidate candidate(String op, Long revision, boolean full) {
        var price=new BigDecimal("10");
        var bars=List.of(new RawBar(start,price,price,price,price,BigDecimal.ONE,price,1,null),
            new RawBar(start.plusDays(1),price,price,price,price,BigDecimal.ONE,price,1,null));
        return new MarketCandidate(op,"SH600030","SH600030","SH600030",false,"UNKNOWN","baostock","RAW",Instant.parse("2026-09-26T08:00:00Z"),"original","a".repeat(64),bars,
            full?List.of(new TradingDay(start,true),new TradingDay(start.plusDays(1),true)):List.of(),revision);
    }
    private PublicationService publisher(MarketDatabaseFixture f) { return new PublicationService(new MarketVersionRepository(f.jdbc()),new CandidateValidator()); }
    private String initial(MarketDatabaseFixture f) {return publisher(f).publish(candidate("initial",0L,false)).versionId();}
    private RefreshRequest request(String op) {return new RefreshRequest(op,"SH600030",start.plusDays(1),Instant.now().plusSeconds(90));}
    private RefreshService service(MarketDatabaseFixture f, MarketCollector collector) {
        return new RefreshService(new RefreshRepository(f.jdbc()),publisher(f),collector,Clock.systemUTC());
    }
    @Test void completeCalendarPublishesAndFinishedReceiptReplaysWithoutCollecting() {
        var f=new MarketDatabaseFixture();var old=initial(f);var calls=new AtomicInteger();
        var s=service(f,(op,id,a,b)->{calls.incrementAndGet();return new MarketCollector.Collected(op,"AVAILABLE",candidate(op,null,true),null);});
        var req=request("refresh-good");var result=s.refresh(req);
        assertEquals("AVAILABLE",result.state());assertNotEquals(old,result.versionId());
        assertEquals(result,s.refresh(req));assertEquals(1,calls.get());
        var conflict=new RefreshRequest(req.operationId(),req.instrumentId(),start,req.leaseUntil());
        assertEquals("REFRESH_OPERATION_CONFLICT",assertThrows(BusinessException.class,()->s.refresh(conflict)).code());
    }
    @Test void incompleteCalendarIsRejectedAndOldHeadRetained() {
        var f=new MarketDatabaseFixture();var old=initial(f);
        var result=service(f,(op,id,a,b)->new MarketCollector.Collected(op,"AVAILABLE",candidate(op,null,false),null)).refresh(request("bad-calendar"));
        assertEquals("FAILED",result.state());assertEquals("MARKET_DATA_INCOMPLETE",result.errorCode());
        assertEquals(old,f.jdbc().queryForObject("select version_id from instrument_data_head",String.class));
    }
    @Test void sourceTimeoutIsNotEmptyAndRecordedWithoutLosingOldHead() {
        var f=new MarketDatabaseFixture();var old=initial(f);
        var result=service(f,(op,id,a,b)->new MarketCollector.Collected(op,"SOURCE_TIMEOUT",null,"SOURCE_TIMEOUT")).refresh(request("timeout"));
        assertEquals("FAILED",result.state());assertEquals("SOURCE_TIMEOUT",result.errorCode());
        assertEquals(old,f.jdbc().queryForObject("select version_id from instrument_data_head",String.class));
        assertEquals("SOURCE_TIMEOUT",f.jdbc().queryForObject("select last_error_code from instrument_data_head",String.class));
    }
    @Test void expiredLeaseCannotPublishEvenAfterValidCandidate() {
        var f=new MarketDatabaseFixture();var old=initial(f);
        var clock=new MutableClock();var req=new RefreshRequest("expired","SH600030",start.plusDays(1),clock.instant().plusSeconds(90));
        var s=new RefreshService(new RefreshRepository(f.jdbc()),publisher(f),(op,id,a,b)->{
            clock.now=clock.now.plusSeconds(91);return new MarketCollector.Collected(op,"AVAILABLE",candidate(op,null,true),null);
        },clock);
        var result=s.refresh(req);assertEquals("ATTEMPT_EXPIRED",result.errorCode());
        assertEquals(old,f.jdbc().queryForObject("select version_id from instrument_data_head",String.class));
        assertEquals(1,f.jdbc().queryForObject("select count(*) from market_data_version",Integer.class));
    }
    @Test void publicationFenceCheckedInsideTransaction() {
        var f=new MarketDatabaseFixture();var old=initial(f);
        var e=assertThrows(BusinessException.class,()->publisher(f).publish(candidate("direct-expired",1L,true),Instant.now().minusSeconds(1),Clock.systemUTC()));
        assertEquals("ATTEMPT_EXPIRED",e.code());assertEquals(old,f.jdbc().queryForObject("select version_id from instrument_data_head",String.class));
    }
    @Test void runningReceiptConflictAndFutureTargetRejected() {
        var f=new MarketDatabaseFixture();initial(f);var req=request("running");
        var repo=new RefreshRepository(f.jdbc());repo.begin(req,Clock.systemUTC());
        var s=service(f,(op,id,a,b)->{throw new AssertionError("must not collect");});
        assertEquals("REFRESH_RUNNING",assertThrows(BusinessException.class,()->s.refresh(req)).code());
        var future=new RefreshRequest("future","SH600030",LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1),req.leaseUntil());
        assertThrows(BusinessException.class,()->s.refresh(future));
    }
    private static class MutableClock extends Clock {
        Instant now=Instant.now();
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return now;}
    }
}
