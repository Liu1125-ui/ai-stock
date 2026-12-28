package com.aistock.prediction.aiusage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.aistock.common.BusinessException;
import com.aistock.prediction.explanation.MaasClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class AiUsageMaasClientTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AiUsageRepository repository = mock(AiUsageRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-16T04:00:00Z"), ZoneOffset.UTC);
    private final AiUsageRecorder recorder = new AiUsageRecorder(repository, clock);

    static final class Fake implements MaasClient {
        boolean enabled = true;
        String model = "model-safe";
        TokenUsage usage = TokenUsage.UNKNOWN;
        RuntimeException error;
        String lastQuestion;
        Map<String, String> lastFacts;

        public boolean enabled() { return enabled; }
        public String model() { return model; }
        public TokenUsage lastTokenUsage() { return usage; }
        public JsonNode generate(Map<String, String> facts) { return handle(facts, null); }
        public JsonNode generateAnalysis(Map<String, String> facts) { return handle(facts, null); }
        public JsonNode generateComparison(Map<String, String> facts) { return handle(facts, null); }
        public JsonNode generateQuestion(String question, Map<String, String> facts) { return handle(facts, question); }
        public JsonNode generatePortfolioQuestion(String question, Map<String, String> facts) { return handle(facts, question); }

        public JsonNode generateStrategyExplanation(Map<String, String> facts) { return handle(facts, null); }

        private JsonNode handle(Map<String, String> facts, String question) {
            lastFacts = facts;
            lastQuestion = question;
            if (error != null) throw error;
            return new ObjectMapper().createObjectNode();
        }
    }

    private List<AiUsageRecords.Event> events(int expected) {
        var captor = ArgumentCaptor.forClass(AiUsageRecords.Event.class);
        verify(repository, times(expected)).insert(captor.capture());
        return captor.getAllValues();
    }

    private static String json(Object value) {
        try {
            return new ObjectMapper().findAndRegisterModules().writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test void mapsEveryEntryToItsKindAndAttachesReportedTokens() {
        var fake = new Fake();
        fake.usage = new MaasClient.TokenUsage(11, 7, 18);
        var client = new AiUsageMaasClient(fake, recorder);
        List<String> kinds = List.of(AiUsageRecords.PREDICTION_EXPLANATION, AiUsageRecords.COMPARISON_EXPLANATION,
                AiUsageRecords.STOCK_ANALYSIS, AiUsageRecords.STOCK_QUESTION, AiUsageRecords.PORTFOLIO_QUESTION, AiUsageRecords.STRATEGY_EXPLANATION);
        List<Runnable> calls = List.of(
                () -> client.generate(Map.of("FACT", "v")),
                () -> client.generateComparison(Map.of("FACT", "v")),
                () -> client.generateAnalysis(Map.of("FACT", "v")),
                () -> client.generateQuestion("question-safe", Map.of("FACT", "v")),
                () -> client.generatePortfolioQuestion("question-safe", Map.of("FACT", "v")),
                () -> client.generateStrategyExplanation(Map.of("FACT", "v")));
        for (int i = 0; i < kinds.size(); i++) {
            try (var attempt = recorder.attempt(kinds.get(i), "model-safe")) {
                calls.get(i).run();
            }
        }
        var captured = events(kinds.size());
        for (int i = 0; i < kinds.size(); i++) {
            var event = captured.get(i);
            assertEquals(kinds.get(i), event.kind());
            assertEquals(AiUsageRecords.SUCCESS, event.outcome());
            assertTrue(event.externalRequest());
            assertFalse(event.cacheHit());
            assertEquals("model-safe", event.model());
            assertNull(event.errorCode());
            assertEquals(11, event.promptTokens());
            assertEquals(7, event.completionTokens());
            assertEquals(18, event.totalTokens());
        }
    }

    @Test void externalFailureKeepsProviderCodeAndNeverLeaksProviderMessage() {
        var fake = new Fake();
        fake.error = new BusinessException("AI_SERVICE_FROZEN", "private provider detail SENTINEL-MESSAGE", HttpStatus.SERVICE_UNAVAILABLE);
        var client = new AiUsageMaasClient(fake, recorder);
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
            var error = assertThrows(BusinessException.class, () -> client.generateAnalysis(Map.of("FACT", "v")));
            assertEquals("AI_SERVICE_FROZEN", error.code());
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.FAILED, event.outcome());
        assertTrue(event.externalRequest());
        assertEquals("AI_SERVICE_FROZEN", event.errorCode());
        assertFalse(json(event).contains("SENTINEL"));
        assertFalse(json(event).contains("private provider"));
    }

    @Test void unexpectedRuntimeFailureIsRecordedAsAiUnavailable() {
        var fake = new Fake();
        fake.error = new IllegalStateException("provider stack with SENTINEL-STACK");
        var client = new AiUsageMaasClient(fake, recorder);
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            assertThrows(IllegalStateException.class, () -> client.generateQuestion("q", Map.of("FACT", "v")));
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.FAILED, event.outcome());
        assertTrue(event.externalRequest());
        assertEquals(AiUsageRecords.AI_UNAVAILABLE, event.errorCode());
        assertFalse(json(event).contains("SENTINEL"));
    }

    @Test void questionAndFactsNeverReachTheUsageEvent() {
        var fake = new Fake();
        var client = new AiUsageMaasClient(fake, recorder);
        var facts = Map.of("STOCK", "SH600030", "ANSWER_TEXT", "SENTINEL-ANSWER-BODY", "EMAIL", "SENTINEL-EMAIL");
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            client.generateQuestion("SENTINEL-QUESTION-BODY", facts);
        }
        assertEquals("SENTINEL-QUESTION-BODY", fake.lastQuestion);
        var event = events(1).get(0);
        String recorded = json(event);
        assertFalse(recorded.contains("SENTINEL"));
        assertFalse(recorded.contains("SH600030"));
        assertEquals(AiUsageRecords.SUCCESS, event.outcome());
    }

    @Test void aiNotConfiguredFromDelegateIsNotCountedAsExternalRequest() {
        var fake = new Fake();
        fake.error = new BusinessException("AI_NOT_CONFIGURED", "private config detail", HttpStatus.SERVICE_UNAVAILABLE);
        var client = new AiUsageMaasClient(fake, recorder);
        try (var attempt = recorder.attempt(AiUsageRecords.PORTFOLIO_QUESTION, "model-safe")) {
            assertThrows(BusinessException.class, () -> client.generatePortfolioQuestion("q", Map.of("FACT", "v")));
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.FAILED, event.outcome());
        assertFalse(event.externalRequest());
        assertEquals(AiUsageRecords.AI_NOT_CONFIGURED, event.errorCode());
    }

    @Test void quickComparisonAttemptOverridesComparisonKind() {
        var fake = new Fake();
        var client = new AiUsageMaasClient(fake, recorder);
        try (var attempt = recorder.attempt(AiUsageRecords.QUICK_COMPARISON, "model-safe")) {
            client.generateComparison(Map.of("FACT", "v"));
        }
        assertEquals(AiUsageRecords.QUICK_COMPARISON, events(1).get(0).kind());
    }

    @Test void decoratedClientWithoutAttemptStillRecordsExternalCall() {
        var fake = new Fake();
        fake.usage = new MaasClient.TokenUsage(2, 3, 5);
        var client = new AiUsageMaasClient(fake, recorder);
        client.generate(Map.of("FACT", "v"));
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.PREDICTION_EXPLANATION, event.kind());
        assertEquals(AiUsageRecords.SUCCESS, event.outcome());
        assertTrue(event.externalRequest());
        assertEquals(2, event.promptTokens());
        assertEquals(5, event.totalTokens());
    }
}
