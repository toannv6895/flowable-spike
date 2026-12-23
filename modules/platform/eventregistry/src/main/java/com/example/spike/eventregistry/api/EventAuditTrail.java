package com.example.spike.eventregistry.api;

import java.util.List;

/**
 * Backfill operations the hub uses to mirror historical silo
 * audit rows into the unified audit (step 6c, DL-6-9, same shape
 * as DataObjectAuditTrail). Privileged: the caller gates
 * permission and tenant before calling. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (hub only).
 */
public interface EventAuditTrail {

    /** Ids ascending after the cursor, within the tenant. */
    List<Long> auditIdsAfter(String tenantId, long afterId,
                             int pageSize);

    /**
     * Mirrors one already-saved audit row into the unified audit.
     *
     * @return the unified audit row id, or null if the row no
     *         longer exists, does not belong to the tenant, or the
     *         unified write failed
     */
    Long mirrorAuditById(String tenantId, long id, boolean backfill);
}
