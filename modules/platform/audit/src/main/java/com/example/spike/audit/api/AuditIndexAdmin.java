package com.example.spike.audit.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Audit index administration contract (step 6a): index status,
 * rebuild (requeue a tenant's history into the outbox) and app-log
 * search for the hub operator surface. Consumer allowlist is frozen
 * in the architecture ratchet (PORT_CONSUMERS): audit, hub.
 */
public interface AuditIndexAdmin {

    record RebuildResult(String tenantId, long scanned, long queued) {
    }

    public record AppLogFilters(String level, String logger, String q,
                          String tenantId, String correlationId,
                          Instant from, Instant to,
                          int limit, int offset) {
        public int cappedLimit() {
            return limit <= 0 ? 100 : Math.min(limit, 500);
        }

        public int cappedOffset() {
            return Math.max(0, Math.min(offset, 9900));
        }
    }


    public record AppLogResult(List<Map<String, Object>> items, String source,
                         boolean degraded, boolean hasMore,
                         Map<String, Object> capture) {
    }

    Map<String, Object> indexStatus(String tenantId);

    /** Rebuild only makes sense while index and relay are on. */
    boolean rebuildAvailable();

    RebuildResult rebuild(String tenantId);

    AppLogResult appLogSearch(AppLogFilters filters);
}
