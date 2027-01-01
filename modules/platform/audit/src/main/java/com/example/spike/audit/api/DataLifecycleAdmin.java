package com.example.spike.audit.api;

import java.util.List;

/**
 * Legal-hold + erasure administration contract (L42, FIX-QA
 * 2027-01-01: the service existed with no HTTP surface, so holds
 * and erasure were unreachable in production). Consumer allowlist:
 * audit itself + the hub operator surface, like
 * {@link AuditChainAdmin}.
 *
 * <p>Every method is tenant-fenced by the caller-supplied tenant
 * (the HTTP layer passes the authenticated identity's tenant,
 * never a body field): an id belonging to another tenant is
 * indistinguishable from a missing id
 * ({@link NotFoundException}, HTTP 404). State conflicts (double
 * release, executing a rejected request) raise
 * {@link ConflictException} (HTTP 409); blank required fields
 * raise IllegalArgumentException (HTTP 400).
 */
public interface DataLifecycleAdmin {

    /** One legal hold. {@code active=false} once released. */
    record Hold(String id, String tenantId, String resourceType,
                String resourceId, String reason, String placedBy,
                String placedAt, String releasedBy,
                String releasedAt, boolean active) {
    }

    /**
     * One erasure request. After execution {@code subjectId} is
     * the tombstone {@code erased:<requestId>}: the subject
     * identifier itself is erased, not retained.
     */
    record Erasure(String id, String tenantId, String subjectId,
                   String reason, String status, String requestedBy,
                   String requestedAt, String executedBy,
                   String executedAt, Long anonymisedRows) {
    }

    /** Id missing or belonging to another tenant (HTTP 404). */
    class NotFoundException extends RuntimeException {
        public NotFoundException(String message) {
            super(message);
        }
    }

    /** Lifecycle state conflict (HTTP 409). */
    class ConflictException extends RuntimeException {
        public ConflictException(String message) {
            super(message);
        }
    }

    Hold placeHold(String tenantId, String resourceType,
                   String resourceId, String reason, String actor);

    Hold releaseHold(String tenantId, String holdId, String actor);

    /** Active holds of the tenant, newest first. */
    List<Hold> activeHolds(String tenantId);

    Erasure requestErasure(String tenantId, String subjectId,
                           String reason, String actor);

    /** Erasure requests of the tenant, newest first. */
    List<Erasure> erasures(String tenantId);

    /**
     * Execute (or retry) one erasure request. While a legal hold
     * is active the request is recorded BLOCKED_LEGAL_HOLD and
     * nothing is anonymised; the same request can be executed
     * again after the hold is released. Re-executing an EXECUTED
     * request is idempotent and returns it unchanged.
     */
    Erasure executeErasure(String tenantId, String requestId,
                           String actor);
}
