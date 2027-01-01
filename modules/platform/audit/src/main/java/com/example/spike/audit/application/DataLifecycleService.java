package com.example.spike.audit.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.infrastructure.ErasureRequestEntity;
import com.example.spike.audit.infrastructure.ErasureRequestRepository;
import com.example.spike.audit.infrastructure.LegalHoldEntity;
import com.example.spike.audit.infrastructure.LegalHoldRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data lifecycle controls (Robert L42): legal hold + erasure on top
 * of the existing retention (audit retention config + housekeeping).
 * Own-decision defaults, reversible: holds block purge/erasure
 * fail-closed until explicitly released; erasure anonymises the
 * subject's audit actor identity and records the request lifecycle.
 * Trash/soft-delete remains per record owner (recordstore
 * deletedAt, comments deleted_at) -- inventory in
 * docs/data-lifecycle.md. Assurance lane: QA vote required before
 * L42 counts as closed.
 */
@Service
public class DataLifecycleService {

    private final LegalHoldRepository holds;
    private final ErasureRequestRepository erasures;
    private final AuditTrail auditTrail;
    private final EntityManager entityManager;

    public DataLifecycleService(LegalHoldRepository holds,
                                ErasureRequestRepository erasures,
                                AuditTrail auditTrail,
                                EntityManager entityManager) {
        this.holds = holds;
        this.erasures = erasures;
        this.auditTrail = auditTrail;
        this.entityManager = entityManager;
    }

    @Transactional
    public LegalHoldEntity placeHold(String tenantId,
                                     String resourceType,
                                     String resourceId,
                                     String reason, String actor) {
        require(reason, "reason");
        LegalHoldEntity hold = new LegalHoldEntity();
        hold.setId(UUID.randomUUID().toString());
        hold.setTenantId(AuditDefaults.normalizeTenant(tenantId));
        hold.setResourceType(blankToNull(resourceType));
        hold.setResourceId(blankToNull(resourceId));
        hold.setReason(reason.trim());
        hold.setPlacedBy(require(actor, "actor"));
        holds.save(hold);
        audit(hold.getTenantId(), "legal-hold.place", actor,
                "holdId=" + hold.getId());
        return hold;
    }

    @Transactional
    public LegalHoldEntity releaseHold(String holdId, String actor) {
        LegalHoldEntity hold = holds.findById(holdId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "legal hold not found: " + holdId));
        if (!hold.isActive()) {
            throw new IllegalStateException(
                    "legal hold already released: " + holdId);
        }
        hold.setReleasedBy(require(actor, "actor"));
        hold.setReleasedAt(Instant.now());
        holds.save(hold);
        audit(hold.getTenantId(), "legal-hold.release", actor,
                "holdId=" + holdId);
        return hold;
    }

    @Transactional(readOnly = true)
    public List<LegalHoldEntity> activeHolds(String tenantId) {
        return holds.findByTenantIdAndReleasedAtIsNull(
                AuditDefaults.normalizeTenant(tenantId));
    }

    /** Fail-closed gate used by retention purge and erasure. */
    @Transactional(readOnly = true)
    public boolean hasActiveHold(String tenantId) {
        return holds.existsByTenantIdAndReleasedAtIsNull(
                AuditDefaults.normalizeTenant(tenantId));
    }

    @Transactional
    public ErasureRequestEntity requestErasure(String tenantId,
                                               String subjectId,
                                               String reason,
                                               String actor) {
        ErasureRequestEntity request = new ErasureRequestEntity();
        request.setId(UUID.randomUUID().toString());
        request.setTenantId(AuditDefaults.normalizeTenant(tenantId));
        request.setSubjectId(require(subjectId, "subjectId"));
        request.setReason(require(reason, "reason"));
        request.setRequestedBy(require(actor, "actor"));
        erasures.save(request);
        audit(request.getTenantId(), "erasure.request", actor,
                "requestId=" + request.getId());
        return request;
    }

    /**
     * Execute one erasure request. Blocked (status recorded, nothing
     * anonymised) while a legal hold is active for the tenant.
     * Anonymisation rewrites the audit actor to a tombstone; the
     * hash chain entry hashes cover actor, so anonymised rows will
     * fail chain verification by design -- the erasure record is the
     * explanation, and verification reports the first such seq.
     * Operators must run this knowing that trade-off (documented in
     * docs/data-lifecycle.md, QA vote pending).
     */
    @Transactional
    public ErasureRequestEntity executeErasure(String requestId,
                                               String actor) {
        ErasureRequestEntity request = erasures.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "erasure request not found: " + requestId));
        if (!"REQUESTED".equals(request.getStatus())) {
            throw new IllegalStateException(
                    "erasure request not REQUESTED: "
                            + request.getStatus());
        }
        if (hasActiveHold(request.getTenantId())) {
            request.setStatus("BLOCKED_LEGAL_HOLD");
            erasures.save(request);
            audit(request.getTenantId(), "erasure.blocked", actor,
                    "requestId=" + requestId + " legal-hold active");
            return request;
        }
        int rows = entityManager.createNativeQuery(
                "update unified_audit set actor = ?1"
                        + " where tenant_id = ?2 and actor = ?3")
                .setParameter(1, "erased:" + request.getId())
                .setParameter(2, request.getTenantId())
                .setParameter(3, request.getSubjectId())
                .executeUpdate();
        request.setStatus("EXECUTED");
        request.setExecutedBy(require(actor, "actor"));
        request.setExecutedAt(Instant.now());
        request.setAnonymisedRows((long) rows);
        erasures.save(request);
        audit(request.getTenantId(), "erasure.execute", actor,
                "requestId=" + requestId + " anonymisedRows=" + rows);
        return request;
    }

    private void audit(String tenant, String action, String actor,
                       String detail) {
        if (auditTrail != null) {
            auditTrail.record(AuditTrail.AuditEvent.user(tenant,
                    AuditDefaults.CONFIG, action, actor,
                    "data-lifecycle", tenant,
                    AuditDefaults.SUCCESS, detail));
        }
    }

    private static String require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
