package com.example.spike.audit.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.DataLifecycleAdmin;
import com.example.spike.audit.infrastructure.ErasureRedactionEntity;
import com.example.spike.audit.infrastructure.ErasureRedactionRepository;
import com.example.spike.audit.infrastructure.ErasureRequestEntity;
import com.example.spike.audit.infrastructure.ErasureRequestRepository;
import com.example.spike.audit.infrastructure.LegalHoldEntity;
import com.example.spike.audit.infrastructure.LegalHoldRepository;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data lifecycle controls (Robert L42): legal hold + erasure on top
 * of the existing retention (audit retention config + housekeeping).
 * Own-decision defaults, reversible: holds block purge/erasure
 * fail-closed until explicitly released.
 *
 * <p>FIX-QA 2027-01-01 (assurance FAIL): erasure previously ran an
 * UPDATE against the append-only {@code unified_audit} table, which
 * the V56 PostgreSQL trigger always denies, so it could never
 * execute on the postgres profile; there was also no HTTP surface,
 * a BLOCKED_LEGAL_HOLD request could not be retried after release,
 * and {@code subject_id} was retained forever. Now (V88): the
 * trigger allows UPDATE only inside a transaction that sets
 * {@code spike.audit_erasure='on'} (mirroring the retention-purge
 * gate), execution redacts the subject from actor/detail/
 * resource_id/payload_json/diff_json and the pending Quickwit
 * outbox payload, registers every touched row in
 * {@code erasure_redaction} in the same transaction (chain verify
 * skips the entry-hash recompute for registered seqs, linkage and
 * head checks still apply), replaces {@code subject_id} with the
 * tombstone, and a blocked request retries on the same id after
 * release. Trade-offs and the decisions still needing a policy
 * call (already-indexed Quickwit documents, business-record
 * erasure orchestration) are in docs/data-lifecycle.md. Assurance
 * lane: QA re-vote required before L42 counts as closed.
 */
@Service
public class DataLifecycleService implements DataLifecycleAdmin {

    private final LegalHoldRepository holds;
    private final ErasureRequestRepository erasures;
    private final AuditTrail auditTrail;
    private final EntityManager entityManager;
    private ErasureRedactionRepository redactions;

    public DataLifecycleService(LegalHoldRepository holds,
                                ErasureRequestRepository erasures,
                                AuditTrail auditTrail,
                                EntityManager entityManager) {
        this.holds = holds;
        this.erasures = erasures;
        this.auditTrail = auditTrail;
        this.entityManager = entityManager;
    }

    /** Redaction registry (optional in unit tests with mocks). */
    @Autowired(required = false)
    public void setRedactions(
            ErasureRedactionRepository redactions) {
        this.redactions = redactions;
    }

    // ---- Legal hold ----

    @Override
    @Transactional
    public Hold placeHold(String tenantId, String resourceType,
                          String resourceId, String reason,
                          String actor) {
        return view(placeHoldEntity(tenantId, resourceType,
                resourceId, reason, actor));
    }

    /** Entity form kept for existing internal callers/tests. */
    @Transactional
    public LegalHoldEntity placeHoldEntity(String tenantId,
                                           String resourceType,
                                           String resourceId,
                                           String reason,
                                           String actor) {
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

    @Override
    @Transactional
    public Hold releaseHold(String tenantId, String holdId,
                            String actor) {
        return view(releaseHoldEntity(
                AuditDefaults.normalizeTenant(tenantId), holdId,
                actor));
    }

    /** Unfenced internal form; HTTP uses the tenant-fenced one. */
    @Transactional
    public LegalHoldEntity releaseHold(String holdId, String actor) {
        return releaseHoldEntity(null, holdId, actor);
    }

    private LegalHoldEntity releaseHoldEntity(String tenantId,
                                              String holdId,
                                              String actor) {
        LegalHoldEntity hold = holds.findById(holdId)
                .filter(h -> tenantId == null
                        || tenantId.equals(h.getTenantId()))
                .orElseThrow(() -> new NotFoundException(
                        "legal hold not found"));
        if (!hold.isActive()) {
            throw new ConflictException(
                    "legal hold already released");
        }
        hold.setReleasedBy(require(actor, "actor"));
        hold.setReleasedAt(Instant.now());
        holds.save(hold);
        audit(hold.getTenantId(), "legal-hold.release", actor,
                "holdId=" + holdId);
        return hold;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Hold> activeHolds(String tenantId) {
        return holds.findByTenantIdAndReleasedAtIsNull(
                        AuditDefaults.normalizeTenant(tenantId))
                .stream()
                .sorted(Comparator.comparing(
                        LegalHoldEntity::getPlacedAt,
                        Comparator.nullsLast(
                                Comparator.reverseOrder())))
                .map(DataLifecycleService::view)
                .toList();
    }

    /** Fail-closed gate used by retention purge and erasure. */
    @Transactional(readOnly = true)
    public boolean hasActiveHold(String tenantId) {
        return holds.existsByTenantIdAndReleasedAtIsNull(
                AuditDefaults.normalizeTenant(tenantId));
    }

    // ---- Erasure ----

    @Override
    @Transactional
    public Erasure requestErasure(String tenantId, String subjectId,
                                  String reason, String actor) {
        ErasureRequestEntity request = new ErasureRequestEntity();
        request.setId(UUID.randomUUID().toString());
        request.setTenantId(AuditDefaults.normalizeTenant(tenantId));
        request.setSubjectId(require(subjectId, "subjectId"));
        request.setReason(require(reason, "reason"));
        request.setRequestedBy(require(actor, "actor"));
        erasures.save(request);
        audit(request.getTenantId(), "erasure.request", actor,
                "requestId=" + request.getId());
        return view(request);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Erasure> erasures(String tenantId) {
        return erasures.findByTenantIdOrderByRequestedAtDesc(
                        AuditDefaults.normalizeTenant(tenantId))
                .stream().map(DataLifecycleService::view).toList();
    }

    @Override
    @Transactional
    public Erasure executeErasure(String tenantId, String requestId,
                                  String actor) {
        return view(executeErasureEntity(
                AuditDefaults.normalizeTenant(tenantId), requestId,
                actor));
    }

    /** Unfenced internal form; HTTP uses the tenant-fenced one. */
    @Transactional
    public ErasureRequestEntity executeErasure(String requestId,
                                               String actor) {
        return executeErasureEntity(null, requestId, actor);
    }

    /**
     * Execute one erasure request. Blocked (status recorded,
     * nothing anonymised) while a legal hold is active for the
     * tenant; the same request executes after release. An
     * already-EXECUTED request returns unchanged (idempotent
     * retry). Redaction covers every audit field that can carry
     * the subject identifier; the registry row per touched audit
     * row is what lets chain verification tell this apart from
     * tampering (see class doc).
     */
    private ErasureRequestEntity executeErasureEntity(
            String tenantId, String requestId, String actor) {
        require(actor, "actor");
        ErasureRequestEntity request = erasures.findById(requestId)
                .filter(r -> tenantId == null
                        || tenantId.equals(r.getTenantId()))
                .orElseThrow(() -> new NotFoundException(
                        "erasure request not found"));
        if ("EXECUTED".equals(request.getStatus())) {
            return request;
        }
        if (!"REQUESTED".equals(request.getStatus())
                && !"BLOCKED_LEGAL_HOLD".equals(
                        request.getStatus())) {
            throw new ConflictException(
                    "erasure request not executable: "
                            + request.getStatus());
        }
        if (hasActiveHold(request.getTenantId())) {
            request.setStatus("BLOCKED_LEGAL_HOLD");
            erasures.save(request);
            audit(request.getTenantId(), "erasure.blocked", actor,
                    "requestId=" + requestId + " legal-hold active");
            return request;
        }
        String tenant = request.getTenantId();
        String subject = request.getSubjectId();
        String tombstone = "erased:" + request.getId();
        String like = "%" + escapeLike(subject) + "%";
        // Rows carrying the subject in any redactable field.
        @SuppressWarnings("unchecked")
        List<Object[]> touched = entityManager.createNativeQuery(
                "select id, seq from unified_audit"
                        + " where tenant_id = ?1 and (actor = ?2"
                        + " or detail like ?3 escape '\\'"
                        + " or resource_id like ?3 escape '\\'"
                        + " or payload_json like ?3 escape '\\'"
                        + " or diff_json like ?3 escape '\\')")
                .setParameter(1, tenant)
                .setParameter(2, subject)
                .setParameter(3, like)
                .getResultList();
        if (isPostgres()) {
            entityManager.createNativeQuery(
                    "select set_config('spike.audit_erasure',"
                            + " 'on', true)")
                    .getSingleResult();
        }
        entityManager.createNativeQuery(
                "update unified_audit set"
                        + " actor = case when actor = ?2 then ?4"
                        + " else actor end,"
                        + " detail = replace(detail, ?2, ?4),"
                        + " resource_id = replace(resource_id,"
                        + " ?2, ?4),"
                        + " payload_json = replace(payload_json,"
                        + " ?2, ?4),"
                        + " diff_json = replace(diff_json, ?2, ?4)"
                        + " where tenant_id = ?1 and (actor = ?2"
                        + " or detail like ?3 escape '\\'"
                        + " or resource_id like ?3 escape '\\'"
                        + " or payload_json like ?3 escape '\\'"
                        + " or diff_json like ?3 escape '\\')")
                .setParameter(1, tenant)
                .setParameter(2, subject)
                .setParameter(3, like)
                .setParameter(4, tombstone)
                .executeUpdate();
        // Projection payloads still in the outbox (pending or
        // sent) carry the same subject; redact them too so a
        // later (re)index cannot resurrect it. Already-indexed
        // Quickwit documents need a delete-by-query job: policy
        // decision recorded in docs/data-lifecycle.md.
        entityManager.createNativeQuery(
                "update audit_outbox set payload_json ="
                        + " replace(payload_json, ?2, ?3)"
                        + " where tenant_id = ?1"
                        + " and payload_json like ?4 escape '\\'")
                .setParameter(1, tenant)
                .setParameter(2, subject)
                .setParameter(3, tombstone)
                .setParameter(4, like)
                .executeUpdate();
        if (redactions != null) {
            for (Object[] row : touched) {
                ErasureRedactionEntity redaction =
                        new ErasureRedactionEntity();
                redaction.setId(UUID.randomUUID().toString());
                redaction.setTenantId(tenant);
                redaction.setRequestId(request.getId());
                redaction.setAuditId(
                        ((Number) row[0]).longValue());
                redaction.setSeq(row[1] == null ? null
                        : ((Number) row[1]).longValue());
                redactions.save(redaction);
            }
        }
        request.setStatus("EXECUTED");
        request.setExecutedBy(actor.trim());
        request.setExecutedAt(Instant.now());
        request.setAnonymisedRows((long) touched.size());
        // The subject identifier itself is erased, including
        // copies inside the request's own free text.
        request.setSubjectId(tombstone);
        request.setReason(request.getReason() == null ? null
                : request.getReason().replace(subject, tombstone));
        if (subject.equals(request.getRequestedBy())) {
            request.setRequestedBy(tombstone);
        }
        erasures.save(request);
        entityManager.flush();
        // Native updates bypass the persistence context; drop any
        // managed audit rows so later reads in this transaction
        // cannot serve pre-redaction state.
        entityManager.clear();
        audit(tenant, "erasure.execute", actor,
                "requestId=" + requestId
                        + " anonymisedRows=" + touched.size());
        return request;
    }

    private boolean isPostgres() {
        if (entityManager == null) {
            return false;
        }
        org.hibernate.Session session = entityManager
                .unwrap(org.hibernate.Session.class);
        return session != null && session
                .doReturningWork(connection -> connection
                        .getMetaData().getDatabaseProductName()
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains("postgres"));
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%").replace("_", "\\_");
    }

    static Hold view(LegalHoldEntity hold) {
        return new Hold(hold.getId(), hold.getTenantId(),
                hold.getResourceType(), hold.getResourceId(),
                hold.getReason(), hold.getPlacedBy(),
                text(hold.getPlacedAt()), hold.getReleasedBy(),
                text(hold.getReleasedAt()), hold.isActive());
    }

    static Erasure view(ErasureRequestEntity request) {
        return new Erasure(request.getId(), request.getTenantId(),
                request.getSubjectId(), request.getReason(),
                request.getStatus(), request.getRequestedBy(),
                text(request.getRequestedAt()),
                request.getExecutedBy(),
                text(request.getExecutedAt()),
                request.getAnonymisedRows());
    }

    private static String text(Instant value) {
        return value == null ? null : value.toString();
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
