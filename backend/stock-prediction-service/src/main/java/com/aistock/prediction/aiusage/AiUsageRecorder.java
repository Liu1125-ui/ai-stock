package com.aistock.prediction.aiusage;

import com.aistock.prediction.aiusage.AiUsageRecords.Event;
import com.aistock.prediction.explanation.MaasClient;
import java.time.Clock;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unified AI usage recorder. Services open an {@link AiUsageAttempt}; the decorated MaasClient reports external calls
 * into that attempt. The attempt emits at most one row: CACHE_HIT (no model call), SUCCESS (external call accepted) or
 * FAILED (external failure, AI_BUSY/AI_NOT_CONFIGURED, or post-processing failure). Recording never changes the
 * business result: all persistence failures are swallowed and logged without request content or secrets.
 */
public final class AiUsageRecorder {
    private static final Logger LOG = LoggerFactory.getLogger(AiUsageRecorder.class);
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z0-9_]{1,64}");
    private static final int MODEL_LIMIT = 128;

    private final AiUsageRepository repository;
    private final Clock clock;
    private final ThreadLocal<AiUsageAttempt> current = new ThreadLocal<>();

    public AiUsageRecorder(AiUsageRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Recorder used by legacy constructors and tests that do not exercise usage statistics. */
    public static AiUsageRecorder noop() {
        return new AiUsageRecorder(null, Clock.systemUTC());
    }

    /** Opens an attempt without touching the model client; external calls fill the model, cache/busy events keep it null. */
    public AiUsageAttempt attempt(String kind) {
        return attempt(kind, null);
    }

    public AiUsageAttempt attempt(String kind, String model) {
        long started = System.nanoTime();
        String safeKind = kind != null && AiUsageRecords.KIND_SET.contains(kind) ? kind : null;
        String safeModel = normalizeModel(model);
        if (repository == null) {
            return new AiUsageAttempt(this, safeKind, safeModel, started, null);
        }
        var attempt = new AiUsageAttempt(this, safeKind, safeModel, started, current.get());
        current.set(attempt);
        return attempt;
    }

    /**
     * Called by {@link AiUsageMaasClient} for every external model call. Inside a service attempt it only feeds the
     * attempt; without one (defensive fallback) it writes an external event immediately.
     */
    public void externalCall(String defaultKind, String model, long durationMs, MaasClient.TokenUsage usage, String errorCode) {
        String safeModel = normalizeModel(model);
        String safeError = normalizeError(errorCode);
        var safeUsage = usage == null ? MaasClient.TokenUsage.UNKNOWN : usage;
        long safeDuration = Math.max(0L, durationMs);
        var attempt = current.get();
        if (attempt != null) {
            attempt.external(new AiUsageAttempt.External(defaultKind, safeModel, safeDuration, safeUsage, safeError));
            return;
        }
        if (repository == null) {
            return;
        }
        if (defaultKind == null || !AiUsageRecords.KIND_SET.contains(defaultKind)) {
            return;
        }
        boolean externalRequest = !AiUsageRecords.AI_NOT_CONFIGURED.equals(safeError);
        String error = safeError;
        String outcome;
        if (error == null && externalRequest) {
            outcome = AiUsageRecords.SUCCESS;
        } else {
            outcome = AiUsageRecords.FAILED;
            if (error == null) {
                error = AiUsageRecords.AI_UNAVAILABLE;
            }
        }
        var tokens = externalRequest ? safeUsage : MaasClient.TokenUsage.UNKNOWN;
        persist(new Event(UUID.randomUUID().toString(), clock.instant(), defaultKind, outcome, externalRequest, false,
                safeDuration, tokens.promptTokens(), tokens.completionTokens(), tokens.totalTokens(), safeModel, error));
    }

    void finish(AiUsageAttempt attempt) {
        if (attempt.closed()) {
            return;
        }
        attempt.markClosed();
        if (current.get() == attempt) {
            if (attempt.previous() == null) {
                current.remove();
            } else {
                current.set(attempt.previous());
            }
        }
        if (repository == null || attempt.kind() == null) {
            return;
        }
        long duration = Math.max(0L, (System.nanoTime() - attempt.startedNanos()) / 1_000_000L);
        try {
            var event = eventFor(attempt, duration);
            if (event != null) {
                persist(event);
            }
        } catch (RuntimeException e) {
            LOG.warn("AI usage event could not be recorded kind={} cause={}", attempt.kind(), e.getClass().getSimpleName());
        }
    }

    private Event eventFor(AiUsageAttempt attempt, long duration) {
        var external = attempt.external();
        if (external != null) {
            boolean externalRequest = external.externalRequest();
            String error = attempt.failureCode() != null ? attempt.failureCode() : external.errorCode();
            if (!externalRequest && error == null) {
                error = AiUsageRecords.AI_UNAVAILABLE;
            }
            boolean success = error == null && externalRequest;
            var tokens = externalRequest ? external.usage() : MaasClient.TokenUsage.UNKNOWN;
            if (tokens == null) {
                tokens = MaasClient.TokenUsage.UNKNOWN;
            }
            String model = external.model() != null ? external.model() : attempt.model();
            return new Event(UUID.randomUUID().toString(), clock.instant(), attempt.kind(),
                    success ? AiUsageRecords.SUCCESS : AiUsageRecords.FAILED, externalRequest, false, duration,
                    tokens.promptTokens(), tokens.completionTokens(), tokens.totalTokens(), model, error);
        }
        if (attempt.cacheHitMarked()) {
            return new Event(UUID.randomUUID().toString(), clock.instant(), attempt.kind(), AiUsageRecords.CACHE_HIT,
                    false, true, duration, null, null, null, attempt.model(), null);
        }
        if (attempt.failureCode() != null && AiUsageAttempt.PRE_CALL_USAGE_FAILURES.contains(attempt.failureCode())) {
            return new Event(UUID.randomUUID().toString(), clock.instant(), attempt.kind(), AiUsageRecords.FAILED,
                    false, false, duration, null, null, null, attempt.model(), attempt.failureCode());
        }
        return null;
    }

    private void persist(Event event) {
        try {
            repository.insert(event);
        } catch (RuntimeException e) {
            LOG.warn("AI usage event could not be recorded kind={} outcome={} cause={}", event.kind(), event.outcome(),
                    e.getClass().getSimpleName());
        }
    }

    static String normalizeError(String code) {
        if (code == null) {
            return null;
        }
        String trimmed = code.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return ERROR_CODE.matcher(trimmed).matches() ? trimmed : AiUsageRecords.AI_UNAVAILABLE;
    }

    static String normalizeModel(String model) {
        if (model == null) {
            return null;
        }
        String trimmed = model.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= MODEL_LIMIT ? trimmed : trimmed.substring(0, MODEL_LIMIT);
    }

    static long elapsedMillis(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }
}
