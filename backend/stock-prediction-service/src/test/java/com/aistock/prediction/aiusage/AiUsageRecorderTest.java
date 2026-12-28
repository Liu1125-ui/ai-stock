package com.aistock.prediction.aiusage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.aistock.prediction.explanation.MaasClient;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AiUsageRecorderTest {
    private final AiUsageRepository repository = mock(AiUsageRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-16T04:00:00Z"), ZoneOffset.UTC);
    private final AiUsageRecorder recorder = new AiUsageRecorder(repository, clock);

    private static MaasClient.TokenUsage usage(Integer prompt, Integer completion, Integer total) {
        return new MaasClient.TokenUsage(prompt, completion, total);
    }

    private List<AiUsageRecords.Event> events(int expected) {
        var captor = ArgumentCaptor.forClass(AiUsageRecords.Event.class);
        verify(repository, times(expected)).insert(captor.capture());
        return captor.getAllValues();
    }

    @Test void successfulExternalCallRecordsDurationModelAndReportedTokens() {
        try (var attempt = recorder.attempt(AiUsageRecords.COMPARISON_EXPLANATION, "model-safe")) {
            recorder.externalCall(AiUsageRecords.COMPARISON_EXPLANATION, "model-safe", 25, usage(11, 7, 18), null);
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.COMPARISON_EXPLANATION, event.kind());
        assertEquals(AiUsageRecords.SUCCESS, event.outcome());
        assertTrue(event.externalRequest());
        assertFalse(event.cacheHit());
        assertEquals("model-safe", event.model());
        assertNull(event.errorCode());
        assertEquals(11, event.promptTokens());
        assertEquals(7, event.completionTokens());
        assertEquals(18, event.totalTokens());
        assertTrue(event.durationMs() >= 0);
        assertEquals(clock.instant(), event.occurredAt());
        assertNotNull(UUID.fromString(event.eventId()));
    }

    @Test void cacheHitHasNoExternalRequestAndNoTokens() {
        try (var attempt = recorder.attempt(AiUsageRecords.PORTFOLIO_QUESTION, "model-safe")) {
            attempt.cacheHit();
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.CACHE_HIT, event.outcome());
        assertFalse(event.externalRequest());
        assertTrue(event.cacheHit());
        assertNull(event.errorCode());
        assertNull(event.promptTokens());
        assertNull(event.completionTokens());
        assertNull(event.totalTokens());
        assertEquals("model-safe", event.model());
    }

    @Test void busyAndNotConfiguredAreFailedEventsWithoutExternalRequest() {
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
            attempt.failure(AiUsageRecords.AI_BUSY);
        }
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            attempt.failure(AiUsageRecords.AI_NOT_CONFIGURED);
        }
        var captured = events(2);
        assertEquals(AiUsageRecords.FAILED, captured.get(0).outcome());
        assertFalse(captured.get(0).externalRequest());
        assertEquals(AiUsageRecords.AI_BUSY, captured.get(0).errorCode());
        assertEquals(AiUsageRecords.STOCK_ANALYSIS, captured.get(0).kind());
        assertEquals(AiUsageRecords.FAILED, captured.get(1).outcome());
        assertFalse(captured.get(1).externalRequest());
        assertEquals(AiUsageRecords.AI_NOT_CONFIGURED, captured.get(1).errorCode());
    }

    @Test void externalFailureKeepsErrorCodeAndCountsExternalRequest() {
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
            recorder.externalCall(AiUsageRecords.STOCK_ANALYSIS, "model-safe", 30, MaasClient.TokenUsage.UNKNOWN, "AI_RATE_LIMITED");
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.FAILED, event.outcome());
        assertTrue(event.externalRequest());
        assertEquals("AI_RATE_LIMITED", event.errorCode());
        assertNull(event.promptTokens());
        assertNull(event.completionTokens());
        assertNull(event.totalTokens());
    }

    @Test void postProcessingFailureOverridesSuccessAndKeepsExternalTokens() {
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            recorder.externalCall(AiUsageRecords.STOCK_QUESTION, "model-safe", 40, usage(9, 4, 13), null);
            attempt.failure("AI_OUTPUT_INVALID");
        }
        var event = events(1).get(0);
        assertEquals(AiUsageRecords.FAILED, event.outcome());
        assertTrue(event.externalRequest());
        assertEquals("AI_OUTPUT_INVALID", event.errorCode());
        assertEquals(9, event.promptTokens());
        assertEquals(4, event.completionTokens());
        assertEquals(13, event.totalTokens());
    }

    @Test void validationAndPreconditionFailuresAreNotUsageEvents() {
        try (var attempt = recorder.attempt(AiUsageRecords.COMPARISON_EXPLANATION, "model-safe")) {
            attempt.failure("AI_REQUEST_INVALID");
        }
        try (var attempt = recorder.attempt(AiUsageRecords.PORTFOLIO_QUESTION, "model-safe")) {
            attempt.failure("AI_DISCLOSURE_REQUIRED");
        }
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            attempt.failure("AI_REQUEST_CONFLICT");
        }
        verifyNoInteractions(repository);
    }

    @Test void missingUsageIsStoredAsNullNotZero() {
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
            recorder.externalCall(AiUsageRecords.STOCK_ANALYSIS, "model-safe", 5, MaasClient.TokenUsage.UNKNOWN, null);
        }
        try (var attempt = recorder.attempt(AiUsageRecords.STOCK_QUESTION, "model-safe")) {
            recorder.externalCall(AiUsageRecords.STOCK_QUESTION, "model-safe", 5, usage(5, null, null), null);
        }
        var captured = events(2);
        assertNull(captured.get(0).promptTokens());
        assertNull(captured.get(0).completionTokens());
        assertNull(captured.get(0).totalTokens());
        assertEquals(5, captured.get(1).promptTokens());
        assertNull(captured.get(1).completionTokens());
        assertNull(captured.get(1).totalTokens());
    }

    @Test void recordingFailureNeverThrowsAndNeverChangesBusinessOutcome() {
        doThrow(new IllegalStateException("private database detail")).when(repository).insert(any());
        assertDoesNotThrow(() -> {
            try (var attempt = recorder.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
                recorder.externalCall(AiUsageRecords.STOCK_ANALYSIS, "model-safe", 5, usage(1, 1, 2), null);
            }
        });
        assertDoesNotThrow(() -> {
            try (var attempt = recorder.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
                attempt.failure(AiUsageRecords.AI_BUSY);
            }
        });
        verify(repository, times(2)).insert(any());
    }

    @Test void fallbackWithoutAttemptStillRecordsExternalCall() {
        recorder.externalCall(AiUsageRecords.STOCK_ANALYSIS, "model-safe", 12, usage(3, 2, 5), null);
        recorder.externalCall(AiUsageRecords.STOCK_QUESTION, "model-safe", 13, MaasClient.TokenUsage.UNKNOWN, "AI_UNAVAILABLE");
        var captured = events(2);
        assertEquals(AiUsageRecords.SUCCESS, captured.get(0).outcome());
        assertTrue(captured.get(0).externalRequest());
        assertEquals(3, captured.get(0).promptTokens());
        assertEquals(AiUsageRecords.FAILED, captured.get(1).outcome());
        assertTrue(captured.get(1).externalRequest());
        assertEquals("AI_UNAVAILABLE", captured.get(1).errorCode());
    }

    @Test void attemptKindOverridesDecoratorDefaultKindForQuickComparison() {
        try (var attempt = recorder.attempt(AiUsageRecords.QUICK_COMPARISON, "model-safe")) {
            recorder.externalCall(AiUsageRecords.COMPARISON_EXPLANATION, "model-safe", 8, usage(1, 1, 2), null);
        }
        assertEquals(AiUsageRecords.QUICK_COMPARISON, events(1).get(0).kind());
    }

    @Test void noopRecorderNeverWrites() {
        var noop = AiUsageRecorder.noop();
        assertDoesNotThrow(() -> {
            try (var attempt = noop.attempt(AiUsageRecords.STOCK_ANALYSIS, "model-safe")) {
                noop.externalCall(AiUsageRecords.STOCK_ANALYSIS, "model-safe", 1, usage(1, 1, 2), null);
                attempt.cacheHit();
                attempt.failure(AiUsageRecords.AI_BUSY);
            }
        });
        verifyNoInteractions(repository);
    }
}

