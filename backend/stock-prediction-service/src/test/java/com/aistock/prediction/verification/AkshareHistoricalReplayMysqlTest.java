package com.aistock.prediction.verification;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
@EnabledIfEnvironmentVariable(named="AISTOCK_AKSHARE_REPLAY_FIXTURE",matches=".+")
class AkshareHistoricalReplayMysqlTest {
    @Test void archivedSourceFlowsFromDueScanToOwnedVerificationHistory() throws Exception {
        var mapper=VerificationMysqlTest.MAPPER;
        var source=mapper.readTree(Path.of(System.getenv("AISTOCK_AKSHARE_REPLAY_FIXTURE")).toFile());
        var snapshot=source.path("snapshot");
        var input=snapshot.path("input");
        var stock=input.path("instrumentId").asText();
        var inputId=input.path("inputVersionId").asText();
        var prediction=UUID.randomUUID();
        var owner=UUID.randomUUID();
        var clock=Clock.systemUTC();
        var jdbc=new VerificationDatabaseFixture().jdbc;
        jdbc.update("""
                insert into forecast_request(prediction_id,user_id,operation_id,request_hash,model_id,
                    instrument_id,horizon,state,model_json,snapshot_json,hidden,created_at,expires_at)
                values(?,?,?,?,?,?,5,'SUCCEEDED','{}',?,false,?,?)
                """,prediction.toString(),owner.toString(),UUID.randomUUID().toString(),"a".repeat(64),
                UUID.randomUUID().toString(),stock,snapshot.toString(),Timestamp.from(clock.instant()),Timestamp.from(clock.instant()));
        String original=jdbc.queryForObject("select snapshot_json from forecast_request where prediction_id=?",String.class,prediction.toString());

        var calls=new AtomicInteger();
        var preparations=new AtomicInteger();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var route="/internal/v1/market/akshare-forecast-candidates";
        server.createContext(route,exchange->{
            try {
                var uri=exchange.getRequestURI();
                if(!"replay-service".equals(exchange.getRequestHeaders().getFirst("X-Service-Token"))){
                    exchange.sendResponseHeaders(401,-1);
                    return;
                }
                JsonNode data;
                if (uri.getPath().equals(route+"/inputs/"+inputId)) {
                    data=source.path("input");
                } else if ("POST".equals(exchange.getRequestMethod()) && uri.getPath().equals(route+"/actual-window/prepare")) {
                    var body=mapper.readTree(exchange.getRequestBody());
                    if (!stock.equals(body.path("instrumentId").asText()) || !inputId.equals(body.path("inputVersionId").asText())
                            || !"2026-11-25".equals(body.path("through").asText())) {
                        exchange.sendResponseHeaders(422,-1);
                        return;
                    }
                    preparations.incrementAndGet();
                    data=source.path("actual").path("2026-11-25");
                } else {
                    var through=uri.getQuery().replace("instrumentId="+stock+"&through=","");
                    if ("2026-11-25".equals(through)) {
                        var unavailable=mapper.writeValueAsBytes(mapper.createObjectNode().put("code","AKSHARE_CANDIDATE_NOT_CURRENT"));
                        exchange.sendResponseHeaders(404,unavailable.length);
                        exchange.getResponseBody().write(unavailable);
                        return;
                    }
                    data=source.path("actual").path(through);
                }
                if(data.isMissingNode()){
                    exchange.sendResponseHeaders(404,-1);
                    return;
                }
                calls.incrementAndGet();
                var envelope=mapper.createObjectNode().put("code","OK");
                envelope.set("data",data);
                var bytes=mapper.writeValueAsBytes(envelope);
                exchange.sendResponseHeaders(200,bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var repo=new VerificationRepository(jdbc,mapper,clock);
            var market=new HttpVerificationMarketClient("http://127.0.0.1:"+server.getAddress().getPort(),"replay-service",mapper);
            var service=new VerificationService(repo,market,new VerificationCalculator(),mapper,clock,20);
            var due=new VerificationDueRepository(jdbc,mapper,clock,20);
            var query=new VerificationQueryRepository(jdbc,mapper,clock,20);
            UUID partialVersion=null;
            for (var through : new LocalDate[]{LocalDate.parse("2026-11-25"),LocalDate.parse("2026-12-01")}) {
                int expected=through.getDayOfMonth()==25?2:5;
                var scanned=due.due(through,null,50);
                assertEquals(1,scanned.items().size());
                assertEquals(prediction,scanned.items().get(0).predictionId());
                var request=new VerificationRequest(UUID.randomUUID(),scanned.items().get(0).dueThrough(),clock.instant().plusSeconds(60));
                var receipt=service.verify(prediction,request);
                assertEquals("AVAILABLE",receipt.state(),receipt.errorCode());
                assertEquals(receipt,service.verify(prediction,request));
                var owned=query.list(owner,prediction,1);
                assertEquals(expected,owned.path("current").path("result").path("verifiedCount").asInt());
                if(expected==2) partialVersion=UUID.fromString(receipt.versionId());
            }
            assertEquals(4,calls.get());
            assertEquals(1,preparations.get());
            assertTrue(due.due(LocalDate.parse("2026-11-30"),null,50).items().isEmpty());
            assertEquals(2,query.list(owner,prediction,1).path("total").asInt());
            assertEquals(2,query.detail(owner,prediction,partialVersion).path("result").path("verifiedCount").asInt());
            assertEquals("RESOURCE_NOT_FOUND",assertThrows(BusinessException.class,
                    ()->query.list(UUID.randomUUID(),prediction,1)).code());
            assertEquals(original,jdbc.queryForObject("select snapshot_json from forecast_request where prediction_id=?",String.class,prediction.toString()));
        } finally {
            server.stop(0);
        }
    }
}
