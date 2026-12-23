package com.example.spike.audit.application;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.engineshared.api.AuditPort;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link AuditPort} (step 7c, cluster
 * C): the audit file that references the port. Maps the port
 * record field for field onto the scoped audit entry and calls
 * the trail's record method directly, so its REQUIRES_NEW
 * transaction, log-and-return-null persist failure and
 * malformed-entry {@link IllegalArgumentException} all apply
 * exactly as the port contract states. No catch of its own:
 * audit failure handling stays where it was (trail + caller
 * guard), never a new swallow that could hide a caller bug.
 */
@Component
public class AuditPortAdapter implements AuditPort {

    private final AuditTrail auditTrail;

    public AuditPortAdapter(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    @Override
    public Long recordScoped(AuditRecord record) {
        return auditTrail.recordScoped(record == null ? null
                : new AuditTrail.ScopedAudit(record.tenantId(),
                        record.scopeType(), record.scopeId(),
                        record.subScopeId(), record.scopeDefinitionId(),
                        record.type(), record.subType(), record.content(),
                        record.creationType(), record.creatorId(),
                        record.payload(), record.correlationId()));
    }
}
