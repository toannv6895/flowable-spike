package com.example.spike.audit.api;

import java.util.Map;
import java.util.Set;

/**
 * Write contract of the unified audit trail (step 6a): system audit
 * via {@link #record(AuditEvent)} and scoped business audit via
 * {@link #recordScoped(ScopedAudit)}. Failure/denied writes run
 * immediately in their own transaction so a denied action that rolls
 * back still leaves a row. Success-path writes inside a caller
 * transaction join that transaction (same connection, atomic with
 * the work they describe): writing them in a second transaction
 * held a second pool connection next to the caller's and
 * self-deadlocked the pool at pool-size concurrency (prod-blocker
 * 2026-12-23). Audit failures never break the
 * business action (logged instead, null id returned). Entries are
 * immutable: no update/delete path.
 *
 * <p>Consumer allowlist is frozen in the architecture ratchet
 * (PORT_CONSUMERS): the existing writer modules only. A new writer
 * module needs architect review, not a baseline edit.
 */
public interface AuditTrail {

    /**
     * Enrichment context of one audit row (hash-chain đợt 2026-12-24):
     * which module/screen produced it, the caller's session and IP,
     * and the masked field diff. {@code sessionId} and {@code ip} are
     * RAW caller values: the writer stores only a truncated hash of
     * the session ({@code session_ref}) and the truncated network
     * prefix of the IP (IPv4 /24, IPv6 /48) — never the raw values.
     * {@code diff} maps field name to a {@code [before, after]} pair
     * (either side may be null); the writer masks sensitive values
     * and stores mask + hash, never a secret/sensitive raw value.
     * Any field may be null; missing module/screen/session/IP/
     * correlation fall back to {@link AuditRequestContext} (set per
     * HTTP request by the app assembly) when present.
     */
    public record Context(String module, String screen,
                          String sessionId, String ip,
                          Map<String, java.util.List<Object>> diff,
                          Boolean sensitive) {

        public static Context of(String module, String screen) {
            return new Context(module, screen, null, null, null, null);
        }

        public Context withDiff(
                Map<String, java.util.List<Object>> fieldDiff) {
            return new Context(module, screen, sessionId, ip,
                    fieldDiff, sensitive);
        }

        public Context withSensitive(boolean flag) {
            return new Context(module, screen, sessionId, ip, diff,
                    flag);
        }
    }

    /** Scoped-trail placement for an operational audit row. */
    public record Scope(String scopeType, String scopeId,
                        String subScopeId, String auditType,
                        String subType) {
    }

    public record AuditEvent(String tenantId, String category, String action,
                             String actorType, String actor,
                             String resourceType, String resourceId,
                             String outcome, String detail,
                             String correlationId, Scope scope,
                             Context context) {
        /** Pre-correlation constructor; existing callers unchanged. */
        public AuditEvent(String tenantId, String category, String action,
                          String actorType, String actor,
                          String resourceType, String resourceId,
                          String outcome, String detail) {
            this(tenantId, category, action, actorType, actor, resourceType,
                    resourceId, outcome, detail, null, null, null);
        }

        public AuditEvent(String tenantId, String category, String action,
                          String actorType, String actor,
                          String resourceType, String resourceId,
                          String outcome, String detail,
                          String correlationId) {
            this(tenantId, category, action, actorType, actor, resourceType,
                    resourceId, outcome, detail, correlationId, null,
                    null);
        }

        /** Pre-context constructor; existing callers unchanged. */
        public AuditEvent(String tenantId, String category, String action,
                          String actorType, String actor,
                          String resourceType, String resourceId,
                          String outcome, String detail,
                          String correlationId, Scope scope) {
            this(tenantId, category, action, actorType, actor, resourceType,
                    resourceId, outcome, detail, correlationId, scope,
                    null);
        }

        public AuditEvent withCorrelationId(String correlation) {
            return new AuditEvent(tenantId, category, action, actorType,
                    actor, resourceType, resourceId, outcome, detail,
                    correlation, scope, context);
        }

        /** Same row with module/screen/session/IP/diff context. */
        public AuditEvent withContext(Context ctx) {
            return new AuditEvent(tenantId, category, action, actorType,
                    actor, resourceType, resourceId, outcome, detail,
                    correlationId, scope, ctx);
        }

        /** Same row with a masked field diff (before/after pairs). */
        public AuditEvent withDiff(
                Map<String, java.util.List<Object>> fieldDiff) {
            Context base = context == null
                    ? new Context(null, null, null, null, null, null)
                    : context;
            return withContext(base.withDiff(fieldDiff));
        }

        /** Same row, also placed on the instance scoped trail. */
        public AuditEvent withScope(String scopeType, String scopeId,
                                    String subScopeId, String auditType,
                                    String subType) {
            return new AuditEvent(tenantId, category, action, actorType,
                    actor, resourceType, resourceId, outcome, detail,
                    correlationId, scopeType == null || scopeId == null
                            ? null
                            : new Scope(scopeType, scopeId, subScopeId,
                                    auditType, subType), context);
        }

        public static AuditEvent user(String tenant, String category,
                                      String action, String actor,
                                      String resourceType, String resourceId,
                                      String outcome, String detail) {
            return new AuditEvent(tenant, category, action,
                    actor == null || actor.isBlank()
                            ? AuditDefaults.ACTOR_SYSTEM
                            : AuditDefaults.ACTOR_USER,
                    actor, resourceType, resourceId, outcome, detail);
        }

        public static AuditEvent system(String tenant, String category,
                                        String action, String resourceType,
                                        String resourceId, String outcome,
                                        String detail) {
            return new AuditEvent(tenant, category, action,
                    AuditDefaults.ACTOR_SYSTEM, null, resourceType,
                    resourceId, outcome, detail);
        }

        public static AuditEvent async(String tenant, String category,
                                       String action, String resourceType,
                                       String resourceId, String outcome,
                                       String detail) {
            return new AuditEvent(tenant, category, action,
                    AuditDefaults.ACTOR_ASYNC, null, resourceType,
                    resourceId, outcome, detail);
        }
    }

    /**
     * One scoped business audit entry (Enterprise AuditService builder
     * semantics). scopeType/scopeId/type are required; subScopeId,
     * scopeDefinitionId, subType, content, payload and correlationId
     * are optional. creationType is system|user (inferred from
     * creatorId when omitted).
     */
    public record ScopedAudit(String tenantId, String scopeType,
                              String scopeId, String subScopeId,
                              String scopeDefinitionId, String type,
                              String subType, String content,
                              String creationType, String creatorId,
                              Map<String, Object> payload,
                              String correlationId, Context context) {

        /** Pre-context constructor; existing callers unchanged. */
        public ScopedAudit(String tenantId, String scopeType,
                           String scopeId, String subScopeId,
                           String scopeDefinitionId, String type,
                           String subType, String content,
                           String creationType, String creatorId,
                           Map<String, Object> payload,
                           String correlationId) {
            this(tenantId, scopeType, scopeId, subScopeId,
                    scopeDefinitionId, type, subType, content,
                    creationType, creatorId, payload, correlationId,
                    null);
        }
    }

    /** Fluent builder mirroring the Enterprise AuditService builder. */
    public static final class ScopedAuditBuilder {
        private String tenantId;
        private String scopeType;
        private String scopeId;
        private String subScopeId;
        private String scopeDefinitionId;
        private String type;
        private String subType;
        private String content;
        private String creationType;
        private String creatorId;
        private Map<String, Object> payload;
        private String correlationId;
        private Context context;

        private ScopedAuditBuilder() {
        }

        public ScopedAuditBuilder tenantId(String v) { tenantId = v; return this; }
        public ScopedAuditBuilder scopeType(String v) { scopeType = v; return this; }
        public ScopedAuditBuilder scopeId(String v) { scopeId = v; return this; }
        public ScopedAuditBuilder subScopeId(String v) { subScopeId = v; return this; }
        public ScopedAuditBuilder scopeDefinitionId(String v) {
            scopeDefinitionId = v; return this;
        }
        public ScopedAuditBuilder type(String v) { type = v; return this; }
        public ScopedAuditBuilder subType(String v) { subType = v; return this; }
        public ScopedAuditBuilder content(String v) { content = v; return this; }
        public ScopedAuditBuilder creationType(String v) {
            creationType = v; return this;
        }
        public ScopedAuditBuilder creatorId(String v) { creatorId = v; return this; }
        public ScopedAuditBuilder payload(Map<String, Object> v) {
            payload = v; return this;
        }
        public ScopedAuditBuilder correlationId(String v) {
            correlationId = v; return this;
        }
        public ScopedAuditBuilder context(Context v) {
            context = v; return this;
        }

        public ScopedAudit build() {
            return new ScopedAudit(tenantId, scopeType, scopeId, subScopeId,
                    scopeDefinitionId, type, subType, content, creationType,
                    creatorId, payload, correlationId, context);
        }
    }

    public static ScopedAuditBuilder scopedBuilder() {
        return new ScopedAuditBuilder();
    }


    Long record(AuditEvent event);

    /**
     * Records the event in the caller's transaction when one is
     * active (a new transaction otherwise), whatever the outcome.
     * For silo-audit mirrors: the mirror must commit or roll back
     * with the silo row it mirrors, and must not open a second pool
     * connection next to the caller's. Not for denied/failed actions
     * that have to survive the caller's rollback — use
     * {@link #record(AuditEvent)} for those.
     */
    default Long recordInCallerTransaction(AuditEvent event) {
        return record(event);
    }

    /**
     * Records the event immediately in its own transaction,
     * whatever the outcome, and returns only after that write
     * commits. For side effects that cannot roll back with a
     * caller transaction — report bytes/rows handed to a client:
     * joining the caller transaction would let the data leave
     * and a later rollback erase the only audit row (and hold
     * the hash-chain head lock, so a following denied/error
     * REQUIRES_NEW write self-deadlocks on it). Not for the
     * engine hot path, where joining avoids a second pool
     * connection; see {@link #record(AuditEvent)}.
     */
    default Long recordNow(AuditEvent event) {
        return record(event);
    }

    /** Convenience: user/system event in one call. */
    Long record(String tenant, String category, String action,
                String actor, String resourceType, String resourceId,
                String outcome, String detail);

    Long recordScoped(ScopedAudit audit);

    /** Builder convenience: {@code recordScoped(scopedBuilder()...)}. */
    Long recordScoped(ScopedAuditBuilder builder);

    Long recordAgent(String tenantId, String scopeType, String scopeId,
                     String subScopeId, String subType, String content,
                     String creatorId, Map<String, Object> payload,
                     String correlationId);

    /**
     * Silo row ids already mirrored into this tenant's trail for one
     * source (marker {@code source=<silo>#<id>;} at the head of the
     * detail, format unchanged). Backfill idempotency read; replaces
     * the hub reading the audit entity/repository directly.
     */
    Set<Long> mirroredSourceIds(String tenantId, String source);
}
