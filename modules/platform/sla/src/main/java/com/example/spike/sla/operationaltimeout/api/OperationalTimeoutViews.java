package com.example.spike.sla.operationaltimeout.api;

import java.time.Instant;
import java.util.List;

/**
 * Public contract for operational timeouts. Registration is
 * idempotent per (tenant, jobKey): re-registering the same job with
 * the same timeout configuration returns the existing row; a
 * different configuration or a terminal jobKey is a 409, never a
 * silent overwrite. {@code expectedVersion} on heartbeat/complete/
 * fail is optional optimistic locking: when present and stale the
 * call is a 409 and nothing changes.
 */
public final class OperationalTimeoutViews {

    private OperationalTimeoutViews() {
    }

    public record RegisterRequest(String jobKey, String serviceKey,
                                  String operationKey, String scopeType,
                                  String scopeId,
                                  Long scheduleToStartSeconds,
                                  Long startToCloseSeconds,
                                  Long heartbeatTimeoutSeconds,
                                  Integer maxAttempts,
                                  Long retryBackoffSeconds) {
    }

    public record HeartbeatRequest(String workerId,
                                   Long expectedVersion) {
    }

    public record CompleteRequest(String workerId,
                                  Long expectedVersion) {
    }

    public record FailRequest(String workerId, Boolean retryable,
                              String error, Long expectedVersion) {
    }

    public record TimeoutView(long id, String tenantId, String jobKey,
                              String serviceKey, String operationKey,
                              String scopeType, String scopeId,
                              String state, int attempt, int maxAttempts,
                              long scheduleToStartSeconds,
                              long startToCloseSeconds,
                              Long heartbeatTimeoutSeconds,
                              long retryBackoffSeconds,
                              Instant scheduledAt, Instant startedAt,
                              Instant lastHeartbeatAt,
                              Instant startDeadline, Instant closeDeadline,
                              Instant heartbeatDeadline,
                              Instant nextRetryAt, String workerId,
                              String lastErrorReason, String lastError,
                              Instant createdAt, Instant updatedAt,
                              Instant completedAt, long version) {
    }

    public record TimeoutList(String tenantId, String state, int limit,
                              boolean hasMore, List<TimeoutView> items) {
    }

    /** One transition the scan performed. */
    public record ScanTransition(long id, String jobKey, String fromState,
                                 String toState, String reason,
                                 int attempt, Instant nextRetryAt) {
    }

    public record ScanResult(String tenantId, Instant scannedAt,
                             int scanned, int timedOut, int retriesPromoted,
                             int deadLettered,
                             List<ScanTransition> transitions) {
    }
}
