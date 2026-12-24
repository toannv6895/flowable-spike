package com.example.spike.audit.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Read contract of the unified audit trail (step 6a), split from the
 * write contract so read capability is granted separately. Scoped
 * reads are always tenant-bound; {@link #scopedExistsAnyTenant} is
 * the single cross-tenant existence probe (404-vs-403 distinction,
 * no row content crosses the tenant boundary) and exists for the
 * hub scoped-trail surface. Consumer allowlist is frozen in the
 * architecture ratchet (PORT_CONSUMERS).
 */
public interface AuditTrailReader {

    public record AuditView(Long id, String tenantId, String category,
                            String action, String actorType, String actor,
                            String resourceType, String resourceId,
                            String outcome, String detail,
                            String scopeType, String scopeId,
                            String subScopeId, String scopeDefinitionId,
                            String auditType, String subType,
                            String correlationId, String createdAt,
                            Long seq, String prevHash, String entryHash,
                            String sourceModule, String screen,
                            String sessionRef, String ipPrefix,
                            String diffJson, String diffHash,
                            boolean sensitive) {

        /** Pre-hash-chain constructor; existing callers unchanged. */
        public AuditView(Long id, String tenantId, String category,
                         String action, String actorType, String actor,
                         String resourceType, String resourceId,
                         String outcome, String detail,
                         String scopeType, String scopeId,
                         String subScopeId, String scopeDefinitionId,
                         String auditType, String subType,
                         String correlationId, String createdAt) {
            this(id, tenantId, category, action, actorType, actor,
                    resourceType, resourceId, outcome, detail, scopeType,
                    scopeId, subScopeId, scopeDefinitionId, auditType,
                    subType, correlationId, createdAt, null, null, null,
                    null, null, null, null, null, null, false);
        }
    }

    /** One audit-trail entry in the Enterprise field shape. */
    public record ScopedAuditView(String id, Long auditId, String scopeId,
                                  String scopeType, String subScopeId,
                                  String scopeDefinitionId, String type,
                                  String subType, String content,
                                  String creationTime, String creationType,
                                  String creatorId, String outcome,
                                  String correlationId,
                                  Map<String, Object> payload) {
    }

    public record ScopedTrailPage(List<ScopedAuditView> items, long total,
                                  int page, int size) {
    }

    public record TypeInfo(String type, List<String> subTypes, long count) {
    }

    public record Query(String category, String actor, String action,
                        String resourceType, String resourceId,
                        String outcome, Instant from, Instant to,
                        int limit, int offset, String q,
                        String module, String screen, String sessionRef,
                        String correlationId, Boolean sensitive,
                        Long seqFrom, Long seqTo) {
        public Query(String category, String actor, String action,
                     String resourceType, String resourceId,
                     String outcome, Instant from, Instant to,
                     int limit, int offset) {
            this(category, actor, action, resourceType, resourceId,
                    outcome, from, to, limit, offset, null);
        }

        /** Pre-scope-filter constructor; existing callers unchanged. */
        public Query(String category, String actor, String action,
                     String resourceType, String resourceId,
                     String outcome, Instant from, Instant to,
                     int limit, int offset, String q) {
            this(category, actor, action, resourceType, resourceId,
                    outcome, from, to, limit, offset, q, null, null, null,
                    null, null, null, null);
        }
    }

    ScopedTrailPage scopedTrail(String tenantId, String scopeType,
                                String scopeId, String type,
                                String subType, boolean includePayload,
                                int page, int size, boolean ascending);

    List<TypeInfo> scopedTypeInfo(String tenantId, String scopeType,
                                  String scopeId);

    boolean scopedExistsInTenant(String tenantId, String scopeType,
                                 String scopeId);

    boolean scopedExistsAnyTenant(String scopeType, String scopeId);

    ScopedAuditView scopedById(String tenantId, Long id,
                               boolean includePayload);

    List<AuditView> query(String tenantId, Query query);
}
