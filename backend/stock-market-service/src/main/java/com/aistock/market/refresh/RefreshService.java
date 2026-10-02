package com.aistock.market.refresh;
import com.aistock.common.BusinessException;
import com.aistock.market.ingestion.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
@Service public class RefreshService {
    private final RefreshRepository repository;private final PublicationService publisher;private final MarketCollector collector;private final Clock clock;
    @Autowired public RefreshService(RefreshRepository repository,PublicationService publisher,MarketCollector collector){this(repository,publisher,collector,Clock.systemUTC());}
    public RefreshService(RefreshRepository repository,PublicationService publisher,MarketCollector collector,Clock clock){this.repository=repository;this.publisher=publisher;this.collector=collector;this.clock=clock;}
    public RefreshResult refresh(RefreshRequest r) {
        validate(r);var replay=repository.begin(r,clock);if(replay!=null)return replay;
        RefreshRepository.Head head=null;
        try {
            checkLease(r);head=repository.head(r.instrumentId());
            if(r.targetDate().isBefore(head.start()) || java.time.temporal.ChronoUnit.DAYS.between(head.start(),r.targetDate())>1500)throw invalid("REFRESH_RANGE_INVALID");
            var source=collector.collect(r.operationId(),r.instrumentId(),head.start(),r.targetDate());checkLease(r);
            if(source==null || !r.operationId().equals(source.operationId()))throw invalid("SOURCE_INVALID");
            if(!"AVAILABLE".equals(source.state())) {
                if("LEGITIMATE_EMPTY".equals(source.state()) && source.candidate()==null && source.errorCode()==null) {var empty=new RefreshResult(r.operationId(),"LEGITIMATE_EMPTY",head.versionId(),null);repository.finish(empty,clock.instant());return empty;}
                var code=Set.of("SOURCE_TIMEOUT","SOURCE_BUSY","SOURCE_UNAVAILABLE","SOURCE_INVALID").contains(source.state())?source.state():"SOURCE_INVALID";throw invalid(code);
            }
            var c=source.candidate();complete(c,r,head.start());
            var guarded=new MarketCandidate(c.operationId(),c.instrumentId(),c.ticker(),c.displayName(),c.displayNameVerified(),c.listingStatus(),c.provider(),c.priceBasis(),c.fetchedAt(),c.sourceVersionId(),c.sourcePayloadHash(),c.bars(),c.calendar(),head.revision());
            var publication=publisher.publish(guarded,r.leaseUntil(),clock);
            var result=new RefreshResult(r.operationId(),"AVAILABLE",publication.versionId(),null);repository.finish(result,clock.instant());return result;
        } catch(BusinessException e) {
            if(head!=null && !e.code().equals("ATTEMPT_EXPIRED"))repository.failure(r.instrumentId(),head.revision(),e.code());
            var result=new RefreshResult(r.operationId(),"FAILED",null,e.code());repository.finish(result,clock.instant());return result;
        } catch(Exception e) {
            if(head!=null)repository.failure(r.instrumentId(),head.revision(),"SOURCE_UNAVAILABLE");
            var result=new RefreshResult(r.operationId(),"FAILED",null,"SOURCE_UNAVAILABLE");repository.finish(result,clock.instant());return result;
        }
    }
    private void complete(MarketCandidate c,RefreshRequest r,LocalDate start) {
        if(c==null || !r.operationId().equals(c.operationId()) || !r.instrumentId().equals(c.instrumentId()) || !"baostock".equals(c.provider()) || !"RAW".equals(c.priceBasis()) || c.bars()==null || c.bars().isEmpty() || c.calendar()==null)throw invalid("SOURCE_INVALID");
        new CandidateValidator().validate(c);
        if(!c.bars().get(0).date().equals(start))throw invalid("MARKET_DATA_INCOMPLETE");
        var barDates=new HashSet<LocalDate>();for(var bar:c.bars()){if(bar.date().isBefore(start)||bar.date().isAfter(r.targetDate()))throw invalid("SOURCE_INVALID");barDates.add(bar.date());}
        var expected=start;
        for(var day:c.calendar()) {if(!day.date().equals(expected) || day.date().isAfter(r.targetDate()))throw invalid("MARKET_DATA_INCOMPLETE");if(day.open()&&!barDates.contains(day.date()))throw invalid("MARKET_DATA_INCOMPLETE");expected=expected.plusDays(1);}
        if(!expected.equals(r.targetDate().plusDays(1)))throw invalid("MARKET_DATA_INCOMPLETE");
    }
    private void validate(RefreshRequest r) {
        if(r==null || r.operationId()==null || !r.operationId().matches("[A-Za-z0-9_-]{1,128}") || r.instrumentId()==null || !r.instrumentId().matches("(SH|SZ)[0-9]{6}") || r.targetDate()==null || r.targetDate().isBefore(LocalDate.of(1990,1,1)) || r.targetDate().isAfter(LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai")))) || r.leaseUntil()==null || r.leaseUntil().isAfter(clock.instant().plusSeconds(120)))throw invalid("REFRESH_REQUEST_INVALID");
    }
    private void checkLease(RefreshRequest r){if(!clock.instant().isBefore(r.leaseUntil()))throw invalid("ATTEMPT_EXPIRED");}
    private BusinessException invalid(String code){return new BusinessException(code,"行情刷新未通过检查，已有版本保留",HttpStatus.UNPROCESSABLE_ENTITY);}
}
