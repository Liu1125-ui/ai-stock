package com.aistock.prediction.aiusage;

import com.aistock.prediction.explanation.MaasClient;
import java.util.Set;

/**
 * One AI attempt scope. Services open it with {@link AiUsageRecorder#attempt(String, String)} and mark cache hits,
 * pre-call failures or post-processing failures; the MaasClient decorator feeds external call details into it.
 * Exactly one event is persisted when the scope closes, and any recording failure is swallowed.
 */
public final class AiUsageAttempt implements AutoCloseable {
    static final Set<String> PRE_CALL_USAGE_FAILURES = Set.of(AiUsageRecords.AI_BUSY, AiUsageRecords.AI_NOT_CONFIGURED);

    record External(String kind, String model, long durationMs, MaasClient.TokenUsage usage, String errorCode) {
        /** AI_NOT_CONFIGURED means no request was sent to the provider. */
        boolean externalRequest() {
            return !AiUsageRecords.AI_NOT_CONFIGURED.equals(errorCode);
        }
    }

    private final AiUsageRecorder owner;
    private final String kind;
    private final String model;
    private final long startedNanos;
    private final AiUsageAttempt previous;
    private External external;
    private boolean cacheHit;
    private String failure;
    private boolean closed;

    AiUsageAttempt(AiUsageRecorder owner, String kind, String model, long startedNanos, AiUsageAttempt previous) {
        this.owner = owner;
        this.kind = kind;
        this.model = model;
        this.startedNanos = startedNanos;
        this.previous = previous;
    }

    /** Reused an already saved result without calling the model. */
    public void cacheHit() {
        if (!closed) {
            this.cacheHit = true;
        }
    }

    /** Final error code; a post-processing failure overrides the external call outcome but keeps its token usage. */
    public void failure(String errorCode) {
        if (!closed) {
            this.failure = AiUsageRecorder.normalizeError(errorCode);
        }
    }

    void external(External external) {
        if (!closed) {
            this.external = external;
        }
    }

    @Override
    public void close() {
        owner.finish(this);
    }

    String kind() {
        return kind;
    }

    String model() {
        return model;
    }

    long startedNanos() {
        return startedNanos;
    }

    AiUsageAttempt previous() {
        return previous;
    }

    External external() {
        return external;
    }

    boolean cacheHitMarked() {
        return cacheHit;
    }

    String failureCode() {
        return failure;
    }

    boolean closed() {
        return closed;
    }

    void markClosed() {
        this.closed = true;
    }
}
