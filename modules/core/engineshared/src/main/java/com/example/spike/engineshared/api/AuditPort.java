package com.example.spike.engineshared.api;

import java.util.Map;

/**
 * Driven port (step 7c outbound inversion): the CMMN runtime
 * writes scoped business audit without depending on the
 * platform audit module. Only the owning module (modeling) and
 * the adapter module (audit) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist. Temporary
 * home is {@code engineshared.api} since the step 7d physical split.
 *
 * <p>{@link AuditRecord} carries every field of the scoped
 * audit entry the runtime writes today, null distinctions
 * preserved. Failure semantics are the wrapped trail's: the
 * write runs in its own REQUIRES_NEW transaction, a persist
 * failure is logged and returns null instead of breaking the
 * business action, and a malformed entry (missing
 * scopeType/scopeId/type) still throws
 * {@link IllegalArgumentException} before any write — the
 * caller's existing guard keeps swallowing that exactly as
 * before. Synchronous, no outbox. The tenant is passed
 * verbatim (the caller already applied its effective-tenant
 * rule, as today).
 */
public interface AuditPort {

    /** Scope type of case-instance audit rows (frozen string). */
    String SCOPE_CMMN = "cmmn";

    /** One scoped audit entry, field for field. */
    record AuditRecord(String tenantId, String scopeType,
                       String scopeId, String subScopeId,
                       String scopeDefinitionId, String type,
                       String subType, String content,
                       String creationType, String creatorId,
                       Map<String, Object> payload,
                       String correlationId) {
    }

    /** Writes one scoped entry; returns the row id or null. */
    Long recordScoped(AuditRecord record);
}
