package com.example.spike.audit.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Audit search contract (step 6a): the Quickwit projection with
 * PostgreSQL fallback. PostgreSQL is the source of truth; the
 * projection is rebuildable and its absence degrades, never sinks,
 * the read. Consumer allowlist is frozen in the architecture
 * ratchet (PORT_CONSUMERS): audit, hub, sla.
 */
public interface AuditSearch {

    String SOURCE_QUICKWIT = "quickwit";
    String SOURCE_POSTGRES = "postgres";

    public record Filters(String category, String action, String actor,
                          String resourceType, String resourceId,
                          String outcome, String q,
                          Instant from, Instant to,
                          int limit, int offset,
                          String scopeType, String scopeId,
                          String auditType, String subType,
                          String module, String screen,
                          String sessionRef, String correlationId,
                          Boolean sensitive) {
        /** Pre-scoped-audit constructor; existing callers unchanged. */
        public Filters(String category, String action, String actor,
                       String resourceType, String resourceId,
                       String outcome, String q, Instant from, Instant to,
                       int limit, int offset) {
            this(category, action, actor, resourceType, resourceId,
                    outcome, q, from, to, limit, offset,
                    null, null, null, null);
        }

        /** Pre-scope-filter constructor; existing callers unchanged. */
        public Filters(String category, String action, String actor,
                       String resourceType, String resourceId,
                       String outcome, String q, Instant from, Instant to,
                       int limit, int offset, String scopeType,
                       String scopeId, String auditType, String subType) {
            this(category, action, actor, resourceType, resourceId,
                    outcome, q, from, to, limit, offset, scopeType,
                    scopeId, auditType, subType, null, null, null, null,
                    null);
        }

        /** True when a filter only PostgreSQL can answer is set
         * (the Quickwit projection has no module/screen/session/
         * sensitive fields yet — index v3 carry-over). */
        public boolean postgresOnly() {
            return module != null || screen != null
                    || sessionRef != null || sensitive != null;
        }
        public int cappedLimit() {
            return limit <= 0 ? 100
                    : Math.min(limit, AuditDefaults.MAX_LIMIT);
        }

        public int cappedOffset() {
            return Math.max(0, Math.min(offset, 9900));
        }
    }

    public record SearchResult(List<Map<String, Object>> items,
                               String source, boolean degraded,
                               boolean hasMore) {
    }

    public record Bucket(String key, long count) {
    }

    public record AggregationsResult(String source, boolean degraded,
                                     List<Bucket> byDay,
                                     List<Bucket> byAction,
                                     List<Bucket> byOutcome) {
    }


    SearchResult search(String tenantId, Filters filters);

    AggregationsResult aggregations(String tenantId, Filters filters);

    /** Exact KPI counts from PostgreSQL, never from the projection. */
    Map<String, Object> statsExact(String tenantId, Filters filters);

    /** Whether the search projection is switched on. */
    boolean enabled();
}
