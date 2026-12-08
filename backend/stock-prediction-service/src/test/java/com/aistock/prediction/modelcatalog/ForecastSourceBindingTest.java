package com.aistock.prediction.modelcatalog;

import com.aistock.prediction.forecast.ForecastDependencies;
import com.aistock.prediction.forecast.ForecastRecords;
import com.aistock.prediction.forecast.ForecastRepository;
import com.aistock.prediction.forecast.ForecastService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForecastSourceBindingTest {
    @ParameterizedTest
    @CsvSource({
        "provider,akshare-sina",
        "definition,akshare-sina-backward-close-over-raw-v1",
        "priceBasis,BACKWARD",
        "definition,"
    })
    void rejectsMismatchedWindowBeforeInference(String field, String value) {
        var fixture = new Setup();
        var window = (ObjectNode) ForecastMysqlTest.window();
        if (value == null) {
            window.remove(field);
        } else {
            window.put(field, value);
        }
        when(fixture.dependencies.prepare("SH600030", fixture.record.predictionId())).thenReturn(window);

        fixture.run();

        verify(fixture.dependencies, never()).infer(any(), any());
        verify(fixture.records).fail(ForecastMysqlTest.USER, fixture.record.predictionId(), 1L, "MODEL_INPUT_INCOMPATIBLE");
    }

    @Test
    void alignedPublishedModelStillSavesForecast() {
        var fixture = new Setup();
        var window = ForecastMysqlTest.window();
        when(fixture.dependencies.prepare("SH600030", fixture.record.predictionId())).thenReturn(window);
        when(fixture.dependencies.infer(any(), eq(window))).thenReturn(ForecastMysqlTest.result(fixture.model, window));

        fixture.run();

        verify(fixture.records).succeed(eq(ForecastMysqlTest.USER), eq(fixture.record.predictionId()), eq(1L), any());
    }

    @Test
    void publishedAkshareModelSavesTheRegisteredInputAndFiveResults() {
        var fixture = new Setup();
        var definition = "akshare-sina-backward-close-over-raw-v1";
        ((ObjectNode)fixture.record.modelSnapshot().path("manifest")).put("sourceDefinition", definition);
        var reference = new ForecastRecords.AkshareInputReference(UUID.randomUUID().toString(), "a".repeat(64));
        var candidate = ((ObjectNode)ForecastMysqlTest.window()).put("state", "CANDIDATE_READY")
                .put("provider", "akshare-sina").put("definition", definition)
                .put("akshareCandidateVersionId", reference.versionId())
                .put("sourcePayloadHash", reference.sourcePayloadHash());
        var id = fixture.record.predictionId();
        when(fixture.dependencies.prepare(any(ModelRecords.Version.class), eq("SH600030"), eq(id))).thenReturn(candidate);
        var inputId = UUID.randomUUID().toString();
        candidate.remove(java.util.List.of("rawVersionId", "rawContentHash", "inputHash", "calendarHash"));
        when(fixture.dependencies.registerAkshare("SH600030", id, reference)).thenReturn(inputId);
        var expectedWindow=candidate.deepCopy().put("inputVersionId",inputId).put("freshness","FRESH");
        var result=(ObjectNode)ForecastMysqlTest.result(fixture.model,expectedWindow);
        result.put("inputVersionId",inputId).put("sourcePayloadHash",reference.sourcePayloadHash())
                .put("akshareCandidateVersionId",reference.versionId());
        when(fixture.dependencies.infer(any(),eq(expectedWindow))).thenReturn(result);

        fixture.run();

        verify(fixture.dependencies, never()).prepare("SH600030", id);
        verify(fixture.records).bindAkshareInput(ForecastMysqlTest.USER, id, 1L, reference);
        verify(fixture.dependencies).registerAkshare("SH600030", id, reference);
        verify(fixture.records).succeed(eq(ForecastMysqlTest.USER), eq(id), eq(1L), any());
    }

    private static class Setup {
        final ForecastRepository records = mock(ForecastRepository.class);
        final ForecastDependencies dependencies = mock(ForecastDependencies.class);
        final ModelRecords.Version model = new ModelRecords.Version(
            UUID.randomUUID(), "fixture", "a".repeat(64), "b".repeat(64), "PUBLISHED", 1, true,
            "c".repeat(64), ModelCatalogMysqlTest.manifest("fixture"),
            ModelCatalogMysqlTest.candidate(42).evaluation(), ForecastMysqlTest.NOW
        );
        final ForecastRecords.Record record = new ForecastRecords.Record(
            UUID.randomUUID(), UUID.randomUUID(), model.modelId(), "SH600030", 5, "RUNNING", null,
            ForecastMysqlTest.M.valueToTree(model), null, false, ForecastMysqlTest.NOW, ForecastMysqlTest.NOW.plusSeconds(180)
        );

        void run() {
            when(records.claim(eq(ForecastMysqlTest.USER), any(), any(), any()))
                .thenReturn(new ForecastRecords.Claim(record, true));
            var service = new ForecastService(records, mock(ModelRepository.class), dependencies,
                ForecastMysqlTest.M, Clock.fixed(ForecastMysqlTest.NOW, ZoneOffset.UTC));
            service.create(ForecastMysqlTest.USER,
                new ForecastRecords.Input(record.operationId().toString(), model.modelId().toString(), "SH600030", 5));
        }
    }
}
