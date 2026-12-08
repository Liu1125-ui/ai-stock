package com.aistock.prediction.verification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AkshareVerificationEvidenceTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final LocalDate origin = LocalDate.of(2026,11,23);
    private final String digest = "a".repeat(64);
    private final String candidateId = UUID.randomUUID().toString();
    private final String inputId = UUID.randomUUID().toString();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"),ZoneOffset.UTC);

    @Test void preservesFrozenTargetsAndProducesPartialThenFullEvidence() {
        var input = window(origin);
        input.put("inputVersionId",inputId).put("akshareCandidateVersionId",candidateId)
             .put("originDate",origin.toString()).put("originRawClose","10");
        var targets = input.putArray("targetDates");
        origin.plusDays(1).datesUntil(origin.plusDays(8)).filter(this::open).forEach(day->targets.add(day.toString()));
        var original = outer(candidateId,input);
        var registered = mapper.createObjectNode().put("inputVersionId",inputId);
        registered.set("candidate",original);

        var two = request(origin.plusDays(2));
        var partial = AkshareVerificationEvidence.prepare(mapper,two,input,registered,outer(UUID.randomUUID().toString(),window(two.dueThrough())));
        var parsed = VerificationEvidence.read(mapper,partial,two,clock);
        assertEquals(2,parsed.observations().size());
        assertEquals(5,parsed.targetDates().size());
        assertEquals("akshare-sina",parsed.provider());
        var snapshot=mapper.createObjectNode();
        snapshot.set("input",input);
        var prediction=snapshot.putObject("prediction").put("formalInference",true).put("validationOnly",false)
                .put("referenceBasis","ORIGIN_SHARE_BASIS").put("instrumentId","SH600030")
                .put("originDate",origin.toString()).put("originRawClose","10");
        var points=prediction.putArray("points");
        for (int i=0;i<targets.size();i++) {
            points.addObject().put("step",i+1).put("targetDate",targets.get(i).asText()).put("referencePrice","10");
        }
        var calculator=new VerificationCalculator();
        assertEquals("PARTIAL",calculator.calculate(snapshot,parsed).state());

        var complete = request(origin.plusDays(7));
        var actual = outer(UUID.randomUUID().toString(),window(complete.dueThrough()));
        var finished = AkshareVerificationEvidence.prepare(mapper,complete,input,registered,actual);
        var completeEvidence=VerificationEvidence.read(mapper,finished,complete,clock);
        assertEquals(5,completeEvidence.observations().size());
        assertEquals("COMPLETE",calculator.calculate(snapshot,completeEvidence).state());
        assertEquals(partial.path("observations").get(0),finished.path("observations").get(0));
        assertEquals(finished,AkshareVerificationEvidence.prepare(mapper,complete,input,registered,actual));
        ((ObjectNode)actual.path("window").path("bars").get(0)).put("backwardClose","11");
        assertThrows(com.aistock.common.BusinessException.class,
             ()->AkshareVerificationEvidence.prepare(mapper,complete,input,registered,actual));
    }

    private VerificationRequest request(LocalDate through){
        return new VerificationRequest(UUID.randomUUID(),through,clock.instant().plusSeconds(60));
    }

    private boolean open(LocalDate day){return day.getDayOfWeek().getValue()<=5;}

    private ObjectNode window(LocalDate through) {
        var value = mapper.createObjectNode().put("provider","akshare-sina")
            .put("definition","akshare-sina-backward-close-over-raw-v1")
            .put("instrumentId","SH600030").put("sourcePayloadHash",digest).put("priceBasis","RAW")
            .put("fetchedAt","2026-11-30T12:00:00Z");
        var bars=value.putArray("bars");
        var calendar=value.putArray("calendar");
        origin.datesUntil(origin.plusDays(12)).forEach(day->{
            calendar.addObject().put("date",day.toString()).put("open",open(day));
            if(open(day)&&!day.isAfter(through)){
                bars.addObject().put("backwardClose","20").putObject("raw").put("date",day.toString())
                    .put("tradeStatus",1).put("close","10");
            }
        });
        return value;
    }

    private ObjectNode outer(String id,ObjectNode window){
        var candidate=mapper.createObjectNode().put("versionId",id).put("sourcePayloadHash",digest).put("instrumentId","SH600030");
        candidate.set("window",window);
        return candidate;
    }
}
