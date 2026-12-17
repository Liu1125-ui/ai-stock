package com.aistock.market.refresh;

import com.aistock.market.ingestion.CandidateValidator;
import com.aistock.market.ingestion.CandidateRequestFilter;
import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.quotation.TradingDay;
import com.aistock.market.support.MarketDatabaseFixture;
import com.aistock.market.version.MarketVersionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("mysql")
class AkshareWatchlistMysqlTest {
    private static final String STOCK="SZ000002";
    private static final LocalDate TARGET=LocalDate.of(2026,11,30);
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-01T01:00:00Z"),ZoneOffset.UTC);

    @Test void persistsOneCandidateAcrossAttemptReplayServiceRestartAndNewAttempt() {
        var fixture=fixture();
        var sourceCalls=new AtomicInteger();
        AkshareWatchlistCollector source=(op,id,from,to)->{
            sourceCalls.incrementAndGet();
            return new AkshareWatchlistCollector.Result("AVAILABLE",candidate(id,from,to));
        };
        var input=request("first",true);
        var result=service(fixture,AkshareWatchlistMysqlTest::empty,source).refresh(input);
        assertEquals("AKSHARE_FORECAST_MODEL_UNAVAILABLE",result.errorCode());
        assertNull(result.versionId());
        var restarted=service(fixture,AkshareWatchlistMysqlTest::empty,source);
        assertEquals(result,restarted.refresh(input));
        assertEquals(result,new RefreshRepository(fixture.jdbc()).lookup(input.operationId(),CLOCK));
        assertEquals(result.errorCode(),restarted.refresh(request("new-attempt",true)).errorCode());
        assertEquals(1,sourceCalls.get());
        assertEquals(1,fixture.jdbc().queryForObject("select count(*) from akshare_watchlist_candidate",Integer.class));
        assertEquals(0,fixture.jdbc().queryForObject("select count(*) from market_data_version",Integer.class));
    }

    @Test void fixedVersionSurvivesLaterPreparationAndRestart() throws Exception {
        var f=fixture();
        AkshareWatchlistCollector source=(op,id,from,to)->
                new AkshareWatchlistCollector.Result("AVAILABLE",candidate(id,from,to));
        var refresh=service(f,AkshareWatchlistMysqlTest::empty,source);
        refresh.refresh(request("version-first",true));
        var version=new AkshareCandidateVersions(f.jdbc(),new ObjectMapper()).findByTarget(STOCK,TARGET.toString());
        assertNotNull(java.util.UUID.fromString(version.versionId()));
        assertEquals(60,version.window().path("bars").size());
        assertEquals(5,version.window().path("targetDates").size());
        assertEquals("a".repeat(64),version.sourcePayloadHash());

        var next=TARGET.plusDays(1);
        refresh.refresh(new RefreshRequest("version-next",STOCK,next,CLOCK.instant().plusSeconds(90),
                null,"daily-"+STOCK+"-"+next));
        refresh.refresh(request("version-retry",true));

        var restarted=new AkshareCandidateVersions(f.jdbc(),new ObjectMapper());
        assertNotEquals(version.versionId(),restarted.findByTarget(STOCK,next.toString()).versionId());
        assertEquals(version,restarted.findById(STOCK,version.versionId()));
        assertEquals(version,restarted.findByTarget(STOCK,TARGET.toString()));
        assertEquals(version,restarted.findCurrent(STOCK,TARGET));
        assertEquals(restarted.findByTarget(STOCK,next.toString()),restarted.findCurrent(STOCK,next));
        var stale=assertThrows(com.aistock.common.BusinessException.class,
                ()->restarted.findCurrent(STOCK,next.plusDays(1)));
        assertEquals("AKSHARE_CANDIDATE_NOT_CURRENT",stale.code());
        var wrongStock=assertThrows(com.aistock.common.BusinessException.class,
                ()->restarted.findById("SH600030",version.versionId()));
        assertEquals("AKSHARE_CANDIDATE_NOT_FOUND",wrongStock.code());

        var route="/internal/v1/market/akshare-forecast-candidates";
        var mvc=MockMvcBuilders.standaloneSetup(new AkshareCandidateVersionsController(restarted,CLOCK,20,
                        new AkshareWatchlistPreparation(f.jdbc(),source,CLOCK,Set.of(STOCK))))
                .addFilters(new CandidateRequestFilter("fixture-service",1024)).build();
        mvc.perform(get(route+"/"+version.versionId()).param("instrumentId",STOCK))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(route).param("instrumentId",STOCK).param("targetDate",TARGET.toString())
                        .header("X-Service-Token","fixture-service"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionId").value(version.versionId()));
        mvc.perform(get(route+"/current").param("instrumentId",STOCK).header("X-Service-Token","fixture-service"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionId").value(version.versionId()));
        mvc.perform(get(route+"/"+version.versionId()).param("instrumentId",STOCK)
                        .header("X-Service-Token","fixture-service"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.window.bars.length()").value(60))
                .andExpect(jsonPath("$.data.sourcePayloadHash").value(version.sourcePayloadHash()));
        assertEquals(0,f.jdbc().queryForObject("select count(*) from market_data_version",Integer.class));
    }

    @Test void publishesVerifiedInputOnceAndCanReadItAfterTheWindowExpires() throws Exception {
        var fixture = fixture();
        var mapper = new ObjectMapper();
        var versions = new AkshareCandidateVersions(fixture.jdbc(), mapper);
        AkshareWatchlistCollector source = (operation, stock, from, to) -> {
            var window = (com.fasterxml.jackson.databind.node.ObjectNode) candidate(stock, from, to);
            // Generated by Python's AKShare producer for this fixed window.
            window.put("sourcePayloadHash","b10b1e787b93ef390d4e36b8967641af6bc67d85719c831d9b60de3e1d99306b");
            return new AkshareWatchlistCollector.Result("AVAILABLE",window);
        };
        service(fixture,AkshareWatchlistMysqlTest::empty,source).refresh(request("publish-input",true));
        var candidate = versions.findCurrent(STOCK,TARGET);
        var rejected = assertThrows(com.aistock.common.BusinessException.class,
                () -> versions.publishInput(STOCK,candidate.versionId(),"b".repeat(64),TARGET));
        assertEquals("AKSHARE_CANDIDATE_EVIDENCE_INVALID",rejected.code());
        var stale = assertThrows(com.aistock.common.BusinessException.class,
                () -> versions.publishInput(STOCK,candidate.versionId(),candidate.sourcePayloadHash(),TARGET.plusDays(1)));
        assertEquals("AKSHARE_CANDIDATE_NOT_CURRENT",stale.code());

        var input = versions.publishInput(STOCK,candidate.versionId(),candidate.sourcePayloadHash(),TARGET);
        assertNotEquals(candidate.versionId(),input.inputVersionId());
        assertEquals(candidate,input.candidate());

        var restarted = new AkshareCandidateVersions(fixture.jdbc(),mapper);
        assertEquals(input,restarted.publishInput(STOCK,candidate.versionId(),candidate.sourcePayloadHash(),TARGET.plusDays(1)));
        assertEquals(input,restarted.findInput(STOCK,input.inputVersionId()));
        assertEquals("AKSHARE_FORECAST_INPUT_NOT_FOUND",assertThrows(com.aistock.common.BusinessException.class,
                () -> restarted.findInput("SH600030",input.inputVersionId())).code());

        var route = "/internal/v1/market/akshare-forecast-candidates/inputs";
        var mvc = MockMvcBuilders.standaloneSetup(new AkshareCandidateVersionsController(restarted,CLOCK,20,
                        new AkshareWatchlistPreparation(fixture.jdbc(),source,CLOCK,Set.of(STOCK))))
                .addFilters(new CandidateRequestFilter("fixture-service",1024)).build();
        var body = mapper.writeValueAsString(new AkshareCandidateVersionsController.InputPublication(
                STOCK,candidate.versionId(),candidate.sourcePayloadHash()));
        mvc.perform(post(route).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(route).contentType("application/json").content(body).header("X-Service-Token","fixture-service"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.inputVersionId").value(input.inputVersionId()));
        mvc.perform(get(route+"/"+input.inputVersionId()).param("instrumentId",STOCK).header("X-Service-Token","fixture-service"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.candidate.versionId").value(candidate.versionId()));
        mvc.perform(get(route.replace("/inputs","/actual-window")).param("instrumentId",STOCK)
                        .param("through",TARGET.toString()).header("X-Service-Token","fixture-service"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionId").value(candidate.versionId()));
        fixture.jdbc().update("update akshare_watchlist_candidate set candidate_json = json_set(candidate_json, '$.bars[0].raw.close', '99') where version_id = ?",
                candidate.versionId());
        assertEquals("AKSHARE_CANDIDATE_EVIDENCE_INVALID",assertThrows(com.aistock.common.BusinessException.class,
                () -> restarted.findInput(STOCK,input.inputVersionId())).code());
        assertEquals(1,fixture.jdbc().queryForObject("select count(*) from akshare_forecast_input",Integer.class));
        assertEquals(0,fixture.jdbc().queryForObject("select count(*) from market_data_version",Integer.class));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="AISTOCK_AKSHARE_REPLAY_FIXTURE",matches=".+")
    void realWindowsTraverseCollectionAndArchiving(boolean verifyWithoutWatchlist) throws Exception {
        var mapper=new ObjectMapper();
        var replay=mapper.readTree(java.nio.file.Path.of(System.getenv("AISTOCK_AKSHARE_REPLAY_FIXTURE")).toFile());
        var fixture=fixture();
        var jdbc=fixture.jdbc();
        var versions=new AkshareCandidateVersions(jdbc,mapper);
        var original=replay.path("input").path("candidate");
        var stock=original.path("instrumentId").asText();
        var origin=LocalDate.parse(replay.path("snapshot").path("input").path("originDate").asText());
        jdbc.update("insert into instrument(instrument_id,ticker,display_name,demo_only,listing_status,name_verified) values(?,?,?,false,'ACTIVE',true)",
                stock,stock,stock);

        var received=new java.util.concurrent.ConcurrentLinkedQueue<String>();
        var algorithm=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        algorithm.createContext("/internal/v1/market/collect",exchange->{
            try {
                if(!"replay-service".equals(exchange.getRequestHeaders().getFirst("X-Service-Token"))){
                    exchange.sendResponseHeaders(401,-1);
                    return;
                }
                var request=mapper.readTree(exchange.getRequestBody());
                var endDate=request.path("end").asText();
                var reference=endDate.equals(origin.toString())?original:replay.path("actual").path(endDate);
                if(!stock.equals(request.path("instrumentId").asText())
                        || !"akshare-forecast-pilot".equals(request.path("provider").asText())
                        || reference.isMissingNode()){
                    exchange.sendResponseHeaders(422,-1);
                    return;
                }
                var window=(com.fasterxml.jackson.databind.node.ObjectNode)reference.path("window").deepCopy();
                // Replay capture time belongs to the test clock. The digest covers the original market data.
                window.put("fetchedAt",CLOCK.instant().toString());
                var response=mapper.createObjectNode().put("operationId",request.path("operationId").asText())
                        .put("state","AVAILABLE").putNull("errorCode");
                response.set("candidate",window);
                var body=mapper.writeValueAsBytes(response);
                received.add(endDate);
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        algorithm.start();
        try {
            var collector=new AkshareWatchlistCollectorClient(mapper,"http://127.0.0.1:"+algorithm.getAddress().getPort(),"replay-service");
            var refresh=new RefreshService(new RefreshRepository(jdbc),
                    new PublicationService(new MarketVersionRepository(jdbc),new CandidateValidator()),
                    AkshareWatchlistMysqlTest::empty,CLOCK,null,new AkshareWatchlistPreparation(jdbc,collector,CLOCK,Set.of(stock)));
            var first=replayRequest(stock,origin,"replay-origin");
            var ready=refresh.refresh(first);
            assertEquals("AKSHARE_FORECAST_MODEL_UNAVAILABLE",ready.errorCode());
            assertEquals(ready,refresh.refresh(first));
            var stored=versions.findByTarget(stock,origin.toString());
            assertEquals(original.path("sourcePayloadHash").asText(),stored.sourcePayloadHash());
            var registered=versions.publishInput(stock,stored.versionId(),stored.sourcePayloadHash(),origin);
            var exported=mapper.createObjectNode();
            var exportedSnapshot=(com.fasterxml.jackson.databind.node.ObjectNode)replay.path("snapshot").deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode)exportedSnapshot.path("input"))
                    .put("inputVersionId",registered.inputVersionId()).put("akshareCandidateVersionId",stored.versionId());
            exported.set("snapshot",exportedSnapshot);
            exported.set("input",mapper.valueToTree(registered));
            var exportedActual=exported.putObject("actual");

            for(var through : List.of(LocalDate.parse("2026-11-25"),LocalDate.parse("2026-11-30"))) {
                if (verifyWithoutWatchlist) {
                    assertEquals("AKSHARE_CANDIDATE_NOT_CURRENT",
                            assertThrows(com.aistock.common.BusinessException.class,
                                    () -> versions.actualWindow(stock,through)).code());
                    var preparation=new AkshareWatchlistPreparation(jdbc,collector,CLOCK,Set.of());
                    var deadline=CLOCK.instant().plusSeconds(90);
                    jdbc.update("insert into akshare_actual_collection values (?,?,?,?)",stock,through,
                            java.util.UUID.randomUUID().toString(),java.sql.Timestamp.from(CLOCK.instant().plusSeconds(15)));
                    assertEquals("SOURCE_BUSY",assertThrows(com.aistock.common.BusinessException.class,
                            () -> preparation.prepareActual(versions,stock,registered.inputVersionId(),through,deadline)).code());
                    jdbc.update("update akshare_actual_collection set lease_until=? where instrument_id=? and target_date=?",
                            java.sql.Timestamp.from(CLOCK.instant().minusSeconds(1)),stock,through);
                    var controller=new AkshareCandidateVersionsController(versions,CLOCK,20,preparation);
                    var mvc=MockMvcBuilders.standaloneSetup(controller)
                            .addFilters(new CandidateRequestFilter("fixture-service",1024)).build();
                    var body=mapper.createObjectNode().put("instrumentId",stock)
                            .put("inputVersionId",registered.inputVersionId())
                            .put("through",through.toString()).put("leaseUntil",CLOCK.instant().plusSeconds(90).toString());
                    var path="/internal/v1/market/akshare-forecast-candidates/actual-window/prepare";
                    mvc.perform(post(path).contentType("application/json").content(body.toString()))
                            .andExpect(status().isUnauthorized());
                    for (int attempt=0;attempt<2;attempt++) {
                        mvc.perform(post(path).header("X-Service-Token","fixture-service")
                                        .contentType("application/json").content(body.toString()))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.targetDate").value(through.toString()));
                    }
                } else {
                    var receipt=refresh.refresh(replayRequest(stock,through,"replay-"+through));
                    assertEquals("AKSHARE_FORECAST_MODEL_UNAVAILABLE",receipt.errorCode());
                }
                var archived=versions.actualWindow(stock,through);
                assertEquals(replay.path("actual").path(through.toString()).path("sourcePayloadHash").asText(),
                        archived.sourcePayloadHash());
                exportedActual.set(through.toString(),mapper.valueToTree(archived));
            }
            assertEquals(List.of(origin.toString(),"2026-11-25","2026-11-30"),List.copyOf(received));
            assertEquals(registered,versions.findInput(stock,registered.inputVersionId()));
            assertEquals(3,jdbc.queryForObject("select count(*) from akshare_watchlist_candidate",Integer.class));
            assertEquals(verifyWithoutWatchlist?1:3,jdbc.queryForObject("select count(*) from market_refresh_receipt",Integer.class));
            assertEquals(0,jdbc.queryForObject("select count(*) from akshare_actual_collection",Integer.class));
            var output=System.getenv("AISTOCK_AKSHARE_ARCHIVED_FIXTURE");
            if(output!=null&&!output.isBlank()) mapper.writeValue(java.nio.file.Path.of(output).toFile(),exported);
        } finally {
            algorithm.stop(0);
        }
    }

    private static RefreshRequest replayRequest(String stock, LocalDate target, String operation) {
        return new RefreshRequest(operation,stock,target,CLOCK.instant().plusSeconds(90),null,"daily-"+stock+"-"+target);
    }

    @Test void timeoutIncompleteResponseAndOrdinaryRefreshKeepOriginalPath() {
        var fixture=fixture();
        AkshareWatchlistCollector mustNotCall=(op,id,from,to)->{throw new AssertionError("AKShare not eligible");};
        var timeout=service(fixture,(op,id,a,b)->new MarketCollector.Collected(op,"SOURCE_TIMEOUT",null,"SOURCE_TIMEOUT"),mustNotCall);
        assertEquals("SOURCE_TIMEOUT",timeout.refresh(request("timeout",true)).errorCode());
        var incomplete=service(fixture,(op,id,a,b)->empty(op,id,b,b),mustNotCall);
        assertEquals("MARKET_DATA_INCOMPLETE",incomplete.refresh(request("bad-empty",true)).errorCode());
        assertEquals("MARKET_DATA_INCOMPLETE",service(fixture,AkshareWatchlistMysqlTest::empty,mustNotCall)
                .refresh(request("ordinary",false)).errorCode());
        assertEquals(0,fixture.jdbc().queryForObject("select count(*) from akshare_watchlist_candidate",Integer.class));
    }

    private MarketDatabaseFixture fixture() {
        var f=new MarketDatabaseFixture();
        f.jdbc().update("insert into instrument(instrument_id,ticker,display_name,demo_only,listing_status,name_verified) values(?,?,?,false,'ACTIVE',true)",
                STOCK,STOCK,STOCK);
        return f;
    }

    private RefreshRequest request(String operation,boolean auto) {
        return new RefreshRequest(operation,STOCK,TARGET,CLOCK.instant().plusSeconds(90),null,
                auto?"daily-"+STOCK+"-"+TARGET:null);
    }

    private RefreshService service(MarketDatabaseFixture f,MarketCollector source,AkshareWatchlistCollector fallback) {
        var repository=new RefreshRepository(f.jdbc());
        var publisher=new PublicationService(new MarketVersionRepository(f.jdbc()),new CandidateValidator());
        return new RefreshService(repository,publisher,source,CLOCK,null,
                new AkshareWatchlistPreparation(f.jdbc(),fallback,CLOCK,Set.of(STOCK)));
    }

    private static MarketCollector.Collected empty(String op,String id,LocalDate from,LocalDate to) {
        var cal=from.datesUntil(to.plusDays(1)).map(day->new TradingDay(day,day.getDayOfWeek().getValue()<6)).toList();
        return new MarketCollector.Collected(op,"LEGITIMATE_EMPTY",new MarketCandidate(op,id,id,id,false,"UNKNOWN",
                "baostock","RAW",CLOCK.instant(),"source","a".repeat(64),List.of(),cal,null),null);
    }

    private static com.fasterxml.jackson.databind.JsonNode candidate(String id,LocalDate from,LocalDate to) {
        var mapper=new ObjectMapper();
        var node=mapper.createObjectNode().put("instrumentId",id).put("provider","akshare-sina")
                .put("definition","akshare-sina-backward-close-over-raw-v1").put("priceBasis","RAW")
                .put("sourcePayloadHash","a".repeat(64)).put("fetchedAt",CLOCK.instant().toString());
        var sessions=from.datesUntil(to.plusDays(1)).filter(d->d.getDayOfWeek().getValue()<6).toList();
        var history=sessions.subList(sessions.size()-60,sessions.size());
        var future=to.plusDays(1).datesUntil(to.plusDays(11)).filter(d->d.getDayOfWeek().getValue()<6).limit(5).toList();
        var calendar=node.putArray("calendar");
        history.get(0).datesUntil(future.get(4).plusDays(1)).forEach(day->
                calendar.addObject().put("date",day.toString()).put("open",day.getDayOfWeek().getValue()<6));
        var bars=node.putArray("bars");
        for(var day:history)bars.addObject().put("backwardClose","20").putObject("raw")
                .put("date",day.toString()).put("open","10").put("high","11").put("low","9").put("close","10")
                .put("volumeShares","100").put("amountYuan","1000").put("tradeStatus",1).putNull("sourceAdjustmentRatio");
        future.forEach(day->node.withArray("targetDates").add(day.toString()));
        return node;
    }
}
