package com.aistock.prediction.verification;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class VerificationNoticeMysqlTest {
    private String requestJson(VerificationMysqlTest d,String key) throws Exception {
        return d.f.jdbc.queryForObject("select request_json from prediction_notice_outbox where notice_key=?",String.class,key);
    }
    private int outboxCount(VerificationMysqlTest d,UUID prediction){
        return d.f.jdbc.queryForObject("select count(*) from prediction_notice_outbox where prediction_id=?",Integer.class,prediction.toString());
    }

    @Test void currentVersionUpdatesEmitEventsWhileReplayAndOlderCutoffDoNot() throws Exception {
        var d=new VerificationMysqlTest();
        UUID id=d.forecast("SUCCEEDED",false);
        var service=d.service((r,p)->d.evidence(r.dueThrough(),UUID.randomUUID().toString(),"102"));
        var request=d.request(VerificationMysqlTest.TARGETS.get(0));
        var first=service.verify(id,request);
        assertEquals("AVAILABLE",first.state());
        assertEquals(1,outboxCount(d,id));
        String firstKey="verification:"+id+":"+first.versionId();
        var firstEvent=VerificationMysqlTest.MAPPER.readTree(requestJson(d,firstKey));
        assertEquals("VERIFICATION_UPDATED",firstEvent.path("kind").asText());
        assertEquals(id.toString(),firstEvent.path("predictionId").asText());
        assertEquals("SH600030",firstEvent.path("instrumentId").asText());
        assertEquals(1,firstEvent.path("details").path("verifiedCount").asInt());
        assertEquals(1,firstEvent.path("details").path("dueCount").asInt());

        assertEquals(first,service.verify(id,request));
        assertEquals(1,outboxCount(d,id));

        var second=service.verify(id,d.request(VerificationMysqlTest.TARGETS.get(1)));
        assertEquals("AVAILABLE",second.state());
        assertEquals(2,outboxCount(d,id));
        var secondEvent=VerificationMysqlTest.MAPPER.readTree(requestJson(d,"verification:"+id+":"+second.versionId()));
        assertEquals(2,secondEvent.path("details").path("verifiedCount").asInt());
        assertEquals(2,secondEvent.path("details").path("dueCount").asInt());

        assertEquals("AVAILABLE",service.verify(id,d.request(VerificationMysqlTest.TARGETS.get(0))).state());
        assertEquals(2,outboxCount(d,id));
    }

    @Test void failedVerificationDoesNotEmitNotice() {
        var d=new VerificationMysqlTest();
        UUID id=d.forecast("SUCCEEDED",false);
        var failed=d.service((r,p)->{throw new IllegalStateException("offline");});
        assertEquals("FAILED",failed.verify(id,d.request(VerificationMysqlTest.TARGETS.get(0))).state());
        assertEquals(0,outboxCount(d,id));
    }
}
