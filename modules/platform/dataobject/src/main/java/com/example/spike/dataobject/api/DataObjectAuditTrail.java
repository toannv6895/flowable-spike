package com.example.spike.dataobject.api;

import java.time.Instant;
import java.util.List;

/**
 * Public contract for the data object audit trail: the recent-audit
 * read behind the REST audit endpoint, plus the backfill operations
 * the Hub uses to mirror historical silo rows into the unified audit.
 *
 * <p>{@link #auditIdsAfter} and {@link #mirrorAuditById} are a
 * privileged backfill contract: they read and mirror audit rows for
 * the tenant passed in, so the caller is responsible for gating
 * permission and tenant before calling them (as the Hub does with its
 * audit-backfill permission and the identity's effective tenant).
 * They are not a general-purpose mirror API for other modules.
 */
public interface DataObjectAuditTrail {

    /** One published audit row; same fields the REST endpoint returns. */
    record AuditEntry(Long id, String tenantId, String definitionKey,
                      Long instanceId, String action, String actor,
                      String summary, Instant createdAt) {
    }

    /** Newest first, at most 100, in the caller context's tenant. */
    List<AuditEntry> recentAudit();

    /** Ids ascending after the cursor, within the tenant — for backfill. */
    List<Long> auditIdsAfter(String tenantId, long afterId, int pageSize);

    /**
     * Mirrors one already-saved audit row into the unified audit.
     *
     * @return the unified audit row id, or null if the row no longer
     *         exists, does not belong to the tenant, or the unified
     *         write failed
     */
    Long mirrorAuditById(String tenantId, long id, boolean backfill);
}
