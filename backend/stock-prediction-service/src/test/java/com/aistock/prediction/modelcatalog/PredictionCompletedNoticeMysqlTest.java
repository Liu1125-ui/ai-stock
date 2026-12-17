package com.aistock.prediction.modelcatalog;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class PredictionCompletedNoticeMysqlTest {
    @Test void successfulPredictionEmitsExactlyOneCompletedNoticeAndReplayDoesNotDuplicate() throws Exception {
        var s=new ForecastMysqlTest.Setup();
        var input=s.input();
        var result=s.service.create(ForecastMysqlTest.USER,input);
        assertEquals("SUCCEEDED",result.state());
        var rows=s.f.jdbc.queryForList("select notice_key,kind,request_json,state from prediction_notice_outbox where prediction_id=?",result.predictionId().toString());
        assertEquals(1,rows.size());
        assertEquals("prediction:"+result.predictionId()+":completed",rows.get(0).get("notice_key"));
        assertEquals("PREDICTION_COMPLETED",rows.get(0).get("kind"));
        assertEquals("PENDING",rows.get(0).get("state"));
        var request=ForecastMysqlTest.M.readTree((String)rows.get(0).get("request_json"));
        assertEquals("PREDICTION_COMPLETED",request.path("kind").asText());
        assertEquals(result.predictionId().toString(),request.path("predictionId").asText());
        assertEquals(ForecastMysqlTest.USER.toString(),request.path("ownerId").asText());
        assertEquals("SH600030",request.path("instrumentId").asText());
        assertEquals(5,request.path("details").path("targetDates").size());

        var replay=s.service.create(ForecastMysqlTest.USER,input);
        assertEquals(result.predictionId(),replay.predictionId());
        assertEquals(1,s.f.jdbc.queryForObject("select count(*) from prediction_notice_outbox where prediction_id=?",Integer.class,result.predictionId().toString()));
    }

    @Test void failedPredictionDoesNotEmitNotice() {
        var s=new ForecastMysqlTest.Setup();
        var claim=s.records.claim(ForecastMysqlTest.USER,s.input(),"hash",()->s.model);
        UUID id=claim.record().predictionId();
        s.records.fail(ForecastMysqlTest.USER,id,"TEST_FAILURE");
        assertEquals(0,s.f.jdbc.queryForObject("select count(*) from prediction_notice_outbox where prediction_id=?",Integer.class,id.toString()));
    }
}
