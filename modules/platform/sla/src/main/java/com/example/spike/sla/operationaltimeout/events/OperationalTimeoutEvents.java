package com.example.spike.sla.operationaltimeout.events;

import java.time.Instant;

import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;

/**
 * Internal event contract for operational timeouts: the connection
 * point for Service Registry / Channel consumers, which subscribe
 * here instead of reaching into this module's tables. {@code
 * serviceKey}/{@code operationKey} are opaque references to Service
 * Registry definitions (validated by shape only; existence checks
 * stay with the registry's own public contract when a consumer
 * needs them). {@code scopeType}/{@code scopeId} optionally anchor
 * the job to a case/process/task for correlation.
 */
public final class OperationalTimeoutEvents {

    private OperationalTimeoutEvents() {
    }

    public sealed interface Event permits Registered, Started,
            Completed, Failed, TimedOut, RetryScheduled, RetryPromoted,
            DeadLettered {
        String tenantId();

        long timeoutId();

        String jobKey();

        Instant occurredAt();

        default int version() {
            return OperationalTimeoutConstants.EVENT_VERSION;
        }
    }

    public record Registered(String tenantId, long timeoutId,
                             String jobKey, String serviceKey,
                             String operationKey, String scopeType,
                             String scopeId, Instant occurredAt)
            implements Event {
    }

    public record Started(String tenantId, long timeoutId, String jobKey,
                          String workerId, int attempt,
                          Instant occurredAt) implements Event {
    }

    public record Completed(String tenantId, long timeoutId,
                            String jobKey, int attempt,
                            Instant occurredAt) implements Event {
    }

    public record Failed(String tenantId, long timeoutId, String jobKey,
                         int attempt, boolean retryable,
                         Instant occurredAt) implements Event {
    }

    /** reason: SCHEDULE_TO_START / START_TO_CLOSE / HEARTBEAT. */
    public record TimedOut(String tenantId, long timeoutId, String jobKey,
                           int attempt, String reason,
                           Instant occurredAt) implements Event {
    }

    public record RetryScheduled(String tenantId, long timeoutId,
                                 String jobKey, int nextAttempt,
                                 Instant nextRetryAt, String reason,
                                 Instant occurredAt) implements Event {
    }

    /** RETRY_WAIT reached nextRetryAt and became SCHEDULED again
     *  with the attempt incremented (scan promotion, F-09). */
    public record RetryPromoted(String tenantId, long timeoutId,
                                String jobKey, int attempt,
                                Instant startDeadline,
                                Instant occurredAt) implements Event {
    }

    public record DeadLettered(String tenantId, long timeoutId,
                               String jobKey, int attempts,
                               String reason, Instant occurredAt)
            implements Event {
    }
}
