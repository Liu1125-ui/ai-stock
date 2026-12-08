package com.aistock.market.refresh;

import com.aistock.common.BusinessException;
import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.quotation.TradingDay;
import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class AkshareWatchlistPreparation {
    static final String MODEL_UNAVAILABLE = "AKSHARE_FORECAST_MODEL_UNAVAILABLE";
    static final String PROVIDER = "akshare-sina";
    static final String DEFINITION = "akshare-sina-backward-close-over-raw-v1";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AkshareWatchlistCollector collector;
    private final Clock clock;
    private final Set<String> eligible;

    @Autowired
    public AkshareWatchlistPreparation(JdbcTemplate jdbc, AkshareWatchlistCollector collector, Clock clock,
            @Value("${aistock.market.akshare-forecast-pilot-stocks:}") String configuredStocks) {
        this(jdbc,collector,clock,Arrays.stream(configuredStocks.split(",")).map(String::strip)
                .filter(s->!s.isEmpty()).collect(Collectors.toUnmodifiableSet()));
    }

    public AkshareWatchlistPreparation(JdbcTemplate jdbc, AkshareWatchlistCollector collector, Clock clock,
                                      Set<String> eligible) {
        if(eligible.stream().anyMatch(id->!id.matches("(SH|SZ)[0-9]{6}")))
            throw new IllegalArgumentException("Invalid AKShare forecast pilot identifier");
        this.jdbc=jdbc;
        this.collector=collector;
        this.clock=clock;
        this.eligible=Set.copyOf(eligible);
        this.transaction=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    RefreshResult prepare(RefreshRequest request, LocalDate from, MarketCollector.Collected primary) {
        if(request.adminConstraint()!=null || !eligible.contains(request.instrumentId())
                || !("daily-"+request.instrumentId()+"-"+request.targetDate()).equals(request.preparationKey())
                || primary.errorCode()!=null || !confirmedEmpty(request,from,primary.candidate()))return null;

        if(!cached(request)) {
            var result=collector.prepare(request.operationId(),request.instrumentId(),from,request.targetDate());
            if(!"AVAILABLE".equals(result.state()))throw fail(result.state());
            var candidate=result.candidate();
            validate(request,from,candidate);
            return finish(request,candidate);
        }
        return finish(request,null);
    }

    private boolean confirmedEmpty(RefreshRequest request, LocalDate from, MarketCandidate candidate) {
        if(candidate==null || !request.instrumentId().equals(candidate.instrumentId())
                || !request.operationId().equals(candidate.operationId()) || !"baostock".equals(candidate.provider())
                || !"RAW".equals(candidate.priceBasis()) || candidate.bars()==null || !candidate.bars().isEmpty()
                || candidate.calendar()==null)return false;
        var days=from.datesUntil(request.targetDate().plusDays(1)).toList();
        return days.equals(candidate.calendar().stream().map(TradingDay::date).toList())
                &&candidate.calendar().stream().anyMatch(TradingDay::open);
    }

    private boolean cached(RefreshRequest request) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from akshare_watchlist_candidate where instrument_id=? and target_date=?)",
                Boolean.class,request.instrumentId(),request.targetDate()));
    }

    private RefreshResult finish(RefreshRequest request, JsonNode candidate) {
        return transaction.execute(status->{
            var now=clock.instant();
            if(!now.isBefore(request.leaseUntil()))throw fail("ATTEMPT_EXPIRED");
            if(candidate!=null)jdbc.update("""
                    insert into akshare_watchlist_candidate(instrument_id,target_date,operation_id,source_hash,candidate_json,prepared_at,version_id)
                    values(?,?,?,?,?,?,?) on duplicate key update target_date=target_date
                    """,request.instrumentId(),request.targetDate(),request.operationId(),
                    candidate.path("sourcePayloadHash").asText(),candidate.toString(),Timestamp.from(now),UUID.randomUUID().toString());
            int changed=jdbc.update("""
                    update market_refresh_receipt set state='FAILED',error_code=?,finished_at=?
                    where operation_id=? and state='RUNNING' and lease_until>?
                    """,MODEL_UNAVAILABLE,Timestamp.from(now),request.operationId(),Timestamp.from(now));
            if(changed!=1 || !clock.instant().isBefore(request.leaseUntil()))throw fail("ATTEMPT_EXPIRED");
            return new RefreshResult(request.operationId(),"FAILED",null,MODEL_UNAVAILABLE);
        });
    }

    AkshareCandidateVersions.CandidateVersion prepareActual(AkshareCandidateVersions versions, String stock,
                                                           String inputId, LocalDate through, Instant deadline) {
        var original=versions.findInput(stock,inputId).candidate().window();
        var targets=original.path("targetDates");
        if (targets.size()!=5 || through.isBefore(date(targets.get(0))) || through.isAfter(date(targets.get(4)))) {
            throw fail("AKSHARE_CANDIDATE_REFERENCE_INVALID");
        }
        var started=clock.instant();
        if (!started.isBefore(deadline)) throw fail("ATTEMPT_EXPIRED");
        var existing=findActual(versions,stock,through);
        if (existing!=null) return existing;
        var leaseEnd=started.plusSeconds(40).isBefore(deadline)?started.plusSeconds(40):deadline;
        if (!started.plusSeconds(32).isBefore(leaseEnd)) throw fail("ATTEMPT_EXPIRED");

        var operation=UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO akshare_actual_collection(instrument_id,target_date,lease_token,lease_until)
                VALUES (?,?,?,?)
                ON DUPLICATE KEY UPDATE lease_token=IF(lease_until<=?,VALUES(lease_token),lease_token),
                                        lease_until=IF(lease_until<=?,VALUES(lease_until),lease_until)
                """,stock,through,operation,Timestamp.from(leaseEnd),Timestamp.from(started),Timestamp.from(started));
        if (!ownsActualLease(stock,through,operation,false)) throw fail("SOURCE_BUSY");

        try {
            existing=findActual(versions,stock,through);
            if (existing!=null) return existing;
            var from=through.minusDays(180);
            var result=collector.prepare(operation,stock,from,through);
            if (!"AVAILABLE".equals(result.state())) throw fail(result.state());
            var candidate=result.candidate();
            validate(new RefreshRequest(operation,stock,through,leaseEnd),from,candidate);
            var proposed=new AkshareCandidateVersions.CandidateVersion(UUID.randomUUID().toString(),stock,through.toString(),
                    candidate.path("sourcePayloadHash").asText(),candidate);
            versions.verifyPayload(proposed,proposed.sourcePayloadHash());
            return transaction.execute(status->{
                var savedAt=clock.instant();
                if (!savedAt.isBefore(leaseEnd) || !ownsActualLease(stock,through,operation,true)) throw fail("ATTEMPT_EXPIRED");
                jdbc.update("""
                        insert into akshare_watchlist_candidate(instrument_id,target_date,operation_id,source_hash,candidate_json,prepared_at,version_id)
                        values(?,?,?,?,?,?,?) on duplicate key update target_date=target_date
                        """,stock,through,operation,proposed.sourcePayloadHash(),candidate.toString(),Timestamp.from(savedAt),proposed.versionId());
                return versions.actualWindow(stock,through);
            });
        } finally {
            jdbc.update("delete from akshare_actual_collection where instrument_id=? and target_date=? and lease_token=?",
                    stock,through,operation);
        }
    }

    private boolean ownsActualLease(String stock, LocalDate through, String operation, boolean lock) {
        var query="select lease_token from akshare_actual_collection where instrument_id=? and target_date=?";
        return jdbc.queryForList(lock?query+" for update":query,String.class,stock,through).contains(operation);
    }

    private AkshareCandidateVersions.CandidateVersion findActual(AkshareCandidateVersions versions, String stock, LocalDate through) {
        try {
            return versions.actualWindow(stock,through);
        } catch (BusinessException missing) {
            if (Set.of("AKSHARE_CANDIDATE_NOT_CURRENT","AKSHARE_CANDIDATE_NOT_FOUND").contains(missing.code())) return null;
            throw missing;
        }
    }

    private void validate(RefreshRequest request, LocalDate from, JsonNode data) {
        try {
            if(data==null || !request.instrumentId().equals(data.path("instrumentId").asText())
                    || !PROVIDER.equals(data.path("provider").asText()) || !DEFINITION.equals(data.path("definition").asText())
                    || !"RAW".equals(data.path("priceBasis").asText())
                    || !data.path("sourcePayloadHash").asText().matches("[0-9a-f]{64}"))throw fail("SOURCE_INVALID");
            var fetched=Instant.parse(data.path("fetchedAt").asText());
            if(fetched.isBefore(clock.instant().minusSeconds(60))||fetched.isAfter(clock.instant().plusSeconds(5)))
                throw fail("SOURCE_INVALID");
            var raw=data.path("bars");
            var days=data.path("calendar");
            var targets=data.path("targetDates");
            if(!raw.isArray()||raw.size()!=60||!days.isArray()||days.size()>211||!targets.isArray()||targets.size()!=5)
                throw fail("SOURCE_INVALID");
            var first=date(raw.get(0).path("raw").path("date"));
            var last=date(raw.get(59).path("raw").path("date"));
            var limit=request.targetDate().plusDays(30);
            if(first.isBefore(from)||last.isAfter(request.targetDate()))throw fail("SOURCE_INVALID");

            var expected=first;
            var history=new ArrayList<LocalDate>();
            var future=new ArrayList<LocalDate>();
            for(var day:days) {
                if(!expected.equals(date(day.path("date")))||expected.isAfter(limit)||!day.path("open").isBoolean())
                    throw fail("SOURCE_INVALID");
                if(day.path("open").booleanValue()) {
                    if(!expected.isAfter(request.targetDate()))history.add(expected);
                    else if(future.size()<5)future.add(expected);
                }
                expected=expected.plusDays(1);
            }
            if(history.size()!=60||future.size()!=5||!history.get(59).equals(last))throw fail("SOURCE_INVALID");
            for(int i=0;i<60;i++) {
                var bar=raw.get(i);
                var point=bar.path("raw");
                if(!history.get(i).equals(date(point.path("date")))||!point.path("tradeStatus").isIntegralNumber()
                        ||point.path("tradeStatus").intValue()!=1||!point.path("sourceAdjustmentRatio").isNull())
                    throw fail("SOURCE_INVALID");
                checkPrices(point,bar.path("backwardClose"));
            }
            for(int i=0;i<5;i++)if(!future.get(i).equals(date(targets.get(i))))throw fail("SOURCE_INVALID");
        } catch(java.time.DateTimeException|NumberFormatException invalid) {
            throw fail("SOURCE_INVALID");
        }
    }

    private LocalDate date(JsonNode node) {return LocalDate.parse(node.asText());}

    private java.math.BigDecimal positive(JsonNode value) {
        if(!value.isTextual()||!value.textValue().matches("[0-9]{1,18}(\\.[0-9]{1,10})?"))
            throw fail("SOURCE_INVALID");
        var n=new java.math.BigDecimal(value.textValue());
        if(n.signum()<=0)throw fail("SOURCE_INVALID");
        return n;
    }

    private void checkPrices(JsonNode raw,JsonNode adjusted) {
        var open=positive(raw.path("open"));
        var high=positive(raw.path("high"));
        var low=positive(raw.path("low"));
        var close=positive(raw.path("close"));
        var amount=positive(raw.path("amountYuan"));
        var volume=positive(raw.path("volumeShares"));
        positive(adjusted);
        var tick=new java.math.BigDecimal("0.01");
        if(high.compareTo(open.max(low).max(close))<0 || low.compareTo(open.min(close))>0
                || amount.compareTo(low.subtract(tick).multiply(volume))<0
                || amount.compareTo(high.add(tick).multiply(volume))>0)throw fail("SOURCE_INVALID");
    }

    private BusinessException fail(String code) {
        return new BusinessException(code,"AKShare 预测备数未完成",HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
