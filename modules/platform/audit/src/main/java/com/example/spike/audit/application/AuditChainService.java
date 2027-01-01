package com.example.spike.audit.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.audit.api.AuditChainAdmin;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.domain.AuditChainHash;
import com.example.spike.audit.infrastructure.AuditChainCheckpointEntity;
import com.example.spike.audit.infrastructure.AuditChainCheckpointRepository;
import com.example.spike.audit.infrastructure.AuditChainHeadRepository;
import com.example.spike.audit.infrastructure.AuditChainProperties;
import com.example.spike.audit.infrastructure.AuditRetentionConfigEntity;
import com.example.spike.audit.infrastructure.AuditRetentionConfigRepository;
import com.example.spike.audit.infrastructure.ErasureRedactionRepository;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hash-chain verification + retention (see {@link AuditChainAdmin}).
 * Verification recomputes every remaining chained row from the
 * genesis/checkpoint anchor and cross-checks the head table, so
 * edited rows, deleted middle rows, tail truncation and head
 * tampering each surface with the first bad seq. It cannot detect
 * a full rewrite of rows + head + checkpoints by someone with
 * database write access — that needs an external anchor (export
 * the head hash to WORM/object-lock storage; carry-over, noted in
 * docs/audit-hash-chain-status.md).
 */
@Service
public class AuditChainService implements AuditChainAdmin {

    private static final Logger LOG =
            LoggerFactory.getLogger(AuditChainService.class);
    private static final int VERIFY_BATCH = 1000;

    private final UnifiedAuditRepository repository;
    private final AuditChainHeadRepository headRepository;
    private final AuditChainCheckpointRepository checkpointRepository;
    private final AuditRetentionConfigRepository retentionRepository;
    private final AuditChainProperties properties;
    private final AuditTrail auditTrail;
    private final EntityManager entityManager;
    private final ObjectProvider<AuditChainService> self;
    private DataLifecycleService lifecycle;
    private ErasureRedactionRepository redactions;

    /** L42 FIX-QA: registered erasure redactions (optional in
     * unit tests); verify skips their entry-hash recompute. */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    public void setRedactions(
            ErasureRedactionRepository redactions) {
        this.redactions = redactions;
    }

    /** L42: legal-hold gate for purge (optional in unit tests). */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    public void setLifecycle(DataLifecycleService lifecycle) {
        this.lifecycle = lifecycle;
    }

    public AuditChainService(
            UnifiedAuditRepository repository,
            AuditChainHeadRepository headRepository,
            AuditChainCheckpointRepository checkpointRepository,
            AuditRetentionConfigRepository retentionRepository,
            AuditChainProperties properties,
            AuditTrail auditTrail,
            EntityManager entityManager,
            ObjectProvider<AuditChainService> self) {
        this.repository = repository;
        this.headRepository = headRepository;
        this.checkpointRepository = checkpointRepository;
        this.retentionRepository = retentionRepository;
        this.properties = properties;
        this.auditTrail = auditTrail;
        this.entityManager = entityManager;
        this.self = self;
    }

    @Override
    @Transactional(readOnly = true)
    public Head head(String tenantId) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        var head = headRepository.findById(tenant).orElse(null);
        var checkpoint = checkpointRepository
                .findTopByTenantIdOrderByUpToSeqDesc(tenant)
                .orElse(null);
        return new Head(tenant,
                head == null ? 0 : head.getLastSeq(),
                head == null ? null : head.getLastHash(),
                legacyRows(tenant),
                checkpoint == null ? null : checkpoint.getUpToSeq(),
                checkpoint == null ? null : checkpoint.getAnchorHash());
    }

    @Override
    @Transactional(readOnly = true)
    public VerifyResult verify(String tenantId) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        var head = headRepository.findById(tenant).orElse(null);
        long headSeq = head == null ? 0 : head.getLastSeq();
        String headHash = head == null ? null : head.getLastHash();
        var checkpoint = checkpointRepository
                .findTopByTenantIdOrderByUpToSeqDesc(tenant)
                .orElse(null);
        long expectedSeq = checkpoint == null ? 1
                : checkpoint.getUpToSeq() + 1;
        String expectedPrev = checkpoint == null
                ? AuditChainHash.genesis(tenant)
                : checkpoint.getAnchorHash();
        // Rows redacted by an executed erasure (V88 registry):
        // their original content is gone by design, so the
        // entry-hash recompute cannot pass; seq gaplessness,
        // prev-hash linkage and the head check below still bind
        // them into the chain.
        java.util.Set<Long> redactedSeqs = redactions == null
                ? java.util.Set.of()
                : new java.util.HashSet<>(
                        redactions.redactedSeqs(tenant));
        long fromSeq = expectedSeq;
        long checked = 0;
        long lastSeq = expectedSeq - 1;
        String lastHash = expectedPrev;
        while (true) {
            final long after = lastSeq;
            Specification<UnifiedAuditEntity> spec =
                    (root, cq, cb) -> cb.and(
                            cb.equal(root.get("tenantId"), tenant),
                            cb.isNotNull(root.get("seq")),
                            cb.greaterThan(root.get("seq"), after));
            List<UnifiedAuditEntity> batch = repository.findAll(spec,
                    PageRequest.of(0, VERIFY_BATCH,
                            Sort.by(Sort.Direction.ASC, "seq")))
                    .getContent();
            if (batch.isEmpty()) {
                break;
            }
            for (UnifiedAuditEntity row : batch) {
                if (row.getSeq() != expectedSeq) {
                    return bad(tenant, checked, fromSeq, headSeq,
                            headHash, expectedSeq, "SEQ_GAP");
                }
                if (!expectedPrev.equals(row.getPrevHash())) {
                    return bad(tenant, checked, fromSeq, headSeq,
                            headHash, row.getSeq(),
                            "PREV_HASH_MISMATCH");
                }
                String recomputed = redactedSeqs.contains(
                        row.getSeq())
                        ? row.getEntryHash()
                        : AuditChainHash.entryHash(
                                UnifiedAuditService.chainRow(row));
                if (!recomputed.equals(row.getEntryHash())) {
                    return bad(tenant, checked, fromSeq, headSeq,
                            headHash, row.getSeq(),
                            "ENTRY_HASH_MISMATCH");
                }
                expectedPrev = row.getEntryHash();
                lastHash = row.getEntryHash();
                lastSeq = row.getSeq();
                expectedSeq++;
                checked++;
            }
        }
        // Head must agree with the rows: catches tail truncation
        // (rows deleted, head still ahead) and head tampering.
        boolean headAgrees = headSeq == lastSeq
                && (headSeq == 0
                        ? headHash == null
                                || lastHash.equals(headHash)
                        : lastHash.equals(headHash));
        if (!headAgrees) {
            return bad(tenant, checked, fromSeq, headSeq, headHash,
                    Math.min(headSeq, lastSeq) + 1, "HEAD_MISMATCH");
        }
        return new VerifyResult(tenant, true, checked, fromSeq,
                lastSeq, null, null, legacyRows(tenant), headSeq,
                headHash);
    }

    private VerifyResult bad(String tenant, long checked, long fromSeq,
                             long headSeq, String headHash,
                             long firstBadSeq, String reason) {
        return new VerifyResult(tenant, false, checked, fromSeq,
                headSeq, firstBadSeq, reason, legacyRows(tenant),
                headSeq, headHash);
    }

    private long legacyRows(String tenant) {
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) ->
                cb.and(cb.equal(root.get("tenantId"), tenant),
                        cb.isNull(root.get("seq")));
        return repository.count(spec);
    }

    @Override
    @Transactional(readOnly = true)
    public Retention retention(String tenantId) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        var config = retentionRepository.findById(tenant).orElse(null);
        if (config == null) {
            return new Retention(tenant,
                    properties.getRetention().getDefaultDays(),
                    "default", null, null,
                    properties.getRetention().isScheduleEnabled());
        }
        return new Retention(tenant, config.getRetentionDays(),
                "tenant", config.getUpdatedBy(),
                config.getUpdatedAt() == null ? null
                        : config.getUpdatedAt().toString(),
                properties.getRetention().isScheduleEnabled());
    }

    @Override
    @Transactional
    public Retention updateRetention(String tenantId,
                                     int retentionDays, String actor) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        if (retentionDays != 0
                && (retentionDays < AuditDefaults.RETENTION_MIN_DAYS
                        || retentionDays
                                > AuditDefaults.RETENTION_MAX_DAYS)) {
            throw new IllegalArgumentException(
                    "retentionDays must be 0 (keep forever) or "
                            + AuditDefaults.RETENTION_MIN_DAYS + ".."
                            + AuditDefaults.RETENTION_MAX_DAYS);
        }
        Retention before = retention(tenant);
        AuditRetentionConfigEntity config = retentionRepository
                .findById(tenant)
                .orElseGet(AuditRetentionConfigEntity::new);
        config.setTenantId(tenant);
        config.setRetentionDays(retentionDays);
        config.setUpdatedBy(actor);
        config.setUpdatedAt(Instant.now());
        retentionRepository.save(config);
        auditTrail.record(AuditTrail.AuditEvent.user(tenant,
                AuditDefaults.CONFIG, "audit.retention.policy-change",
                actor, "audit-retention", tenant,
                AuditDefaults.SUCCESS,
                "retentionDays " + before.retentionDays() + " -> "
                        + retentionDays)
                .withContext(AuditTrail.Context.of("audit",
                        "hub/audit/retention")
                        .withDiff(Map.of("retentionDays",
                                List.of(before.retentionDays(),
                                        retentionDays)))
                        .withSensitive(true)));
        return retention(tenant);
    }

    @Override
    @Transactional
    public PurgeResult purge(String tenantId, String actor,
                             boolean dryRun) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        int days = retention(tenant).retentionDays();
        if (lifecycle != null && lifecycle.hasActiveHold(tenant)) {
            // L42 legal hold: purge refused fail-closed, audited.
            auditTrail.record(AuditTrail.AuditEvent.user(tenant,
                    AuditDefaults.CONFIG,
                    "audit.retention.purge.blocked", actor,
                    "audit-retention", tenant,
                    AuditDefaults.FAILURE,
                    "legal-hold active; purge refused"));
            return new PurgeResult(tenant, dryRun, days, null, 0,
                    null, null);
        }
        if (days == 0) {
            return new PurgeResult(tenant, dryRun, 0, null, 0, null,
                    null);
        }
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        // Anchor = newest chained row at/before the cutoff.
        Specification<UnifiedAuditEntity> anchorSpec =
                (root, cq, cb) -> cb.and(
                        cb.equal(root.get("tenantId"), tenant),
                        cb.isNotNull(root.get("seq")),
                        cb.lessThan(root.get("createdAt"), cutoff));
        List<UnifiedAuditEntity> anchorRows = repository.findAll(
                anchorSpec, PageRequest.of(0, 1,
                        Sort.by(Sort.Direction.DESC, "seq")))
                .getContent();
        UnifiedAuditEntity anchor = anchorRows.isEmpty() ? null
                : anchorRows.get(0);
        Specification<UnifiedAuditEntity> oldSpec =
                (root, cq, cb) -> cb.and(
                        cb.equal(root.get("tenantId"), tenant),
                        cb.lessThan(root.get("createdAt"), cutoff));
        long oldRows = repository.count(oldSpec);
        if (dryRun || oldRows == 0) {
            return new PurgeResult(tenant, dryRun, days,
                    cutoff.toString(), dryRun ? oldRows : 0,
                    anchor == null ? null : anchor.getSeq(),
                    anchor == null ? null : anchor.getEntryHash());
        }
        if (anchor != null) {
            AuditChainCheckpointEntity checkpoint =
                    new AuditChainCheckpointEntity();
            checkpoint.setTenantId(tenant);
            checkpoint.setUpToSeq(anchor.getSeq());
            checkpoint.setAnchorHash(anchor.getEntryHash());
            checkpoint.setPurgedRows(oldRows);
            checkpoint.setRetentionDays(days);
            checkpoint.setPurgedBy(actor);
            checkpointRepository.save(checkpoint);
        }
        // Outbox first (projection must not resurrect purged rows),
        // then the trail itself behind the purge setting that the
        // append-only trigger checks (PostgreSQL; H2 has none).
        entityManager.createNativeQuery(
                "delete from audit_outbox where tenant_id = ?1"
                        + " and audit_id in (select id from"
                        + " unified_audit where tenant_id = ?1"
                        + " and created_at < ?2)")
                .setParameter(1, tenant)
                .setParameter(2, java.sql.Timestamp.from(cutoff))
                .executeUpdate();
        if (isPostgres()) {
            entityManager.createNativeQuery(
                    "select set_config("
                            + "'spike.audit_retention_purge',"
                            + " 'on', true)")
                    .getSingleResult();
        }
        int deleted = entityManager.createNativeQuery(
                "delete from unified_audit where tenant_id = ?1"
                        + " and created_at < ?2")
                .setParameter(1, tenant)
                .setParameter(2, java.sql.Timestamp.from(cutoff))
                .executeUpdate();
        entityManager.clear();
        auditTrail.record(AuditTrail.AuditEvent.user(tenant,
                AuditDefaults.CONFIG, "audit.retention.purge", actor,
                "audit-retention", tenant, AuditDefaults.SUCCESS,
                "purgedRows=" + deleted + " retentionDays=" + days
                        + " upToSeq=" + (anchor == null ? "-"
                                : anchor.getSeq()))
                .withContext(AuditTrail.Context.of("audit",
                        "hub/audit/retention").withSensitive(true)));
        return new PurgeResult(tenant, false, days, cutoff.toString(),
                deleted, anchor == null ? null : anchor.getSeq(),
                anchor == null ? null : anchor.getEntryHash());
    }

    /**
     * Optional daily purge (off by default): every tenant with a
     * chain head, under its effective retention. Failures are
     * logged per tenant, never abort the whole run.
     */
    @Scheduled(cron = "${spike.audit.retention.cron:0 30 3 * * *}")
    public void scheduledPurge() {
        if (!properties.getRetention().isScheduleEnabled()) {
            return;
        }
        headRepository.findAll().forEach(head -> {
            try {
                PurgeResult result = self.getObject().purge(
                        head.getTenantId(),
                        "system", false);
                if (result.purgedRows() > 0) {
                    LOG.info("Audit retention purge tenant={} rows={}",
                            head.getTenantId(), result.purgedRows());
                }
            } catch (RuntimeException e) {
                LOG.warn("Audit retention purge failed tenant={}: {}",
                        head.getTenantId(), e.getMessage());
            }
        });
    }

    private boolean isPostgres() {
        return entityManager.unwrap(org.hibernate.Session.class)
                .doReturningWork(connection -> connection.getMetaData()
                        .getDatabaseProductName()
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains("postgres"));
    }
}
