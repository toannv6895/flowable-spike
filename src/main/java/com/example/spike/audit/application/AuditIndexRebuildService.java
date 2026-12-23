package com.example.spike.audit.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.spike.audit.api.AuditIndexAdmin;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.AuditOutboxEntity;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitConstants;

/**
 * Requeues a tenant's audit history into the outbox — the recovery
 * path for a lost/recreated Quickwit index and the backfill for rows
 * written before capture existed (V16 deliberately has no SQL
 * backfill; payloads are built by {@link AuditEventDocument}).
 *
 * <p>Scope is the caller's tenant only: rebuild is a Hub operation,
 * and one tenant's operator must not be able to requeue (or probe
 * the size of) another tenant's trail. Rows already PENDING/SENDING
 * are left alone; SENT/FAILED rows reset to PENDING with a rebuilt
 * payload. Re-ingesting creates duplicates in Quickwit by design —
 * reads dedupe on event_id.
 */
@Service
public class AuditIndexRebuildService {

    static final int BATCH_SIZE = 1000;


    private final UnifiedAuditRepository auditRepository;
    private final AuditOutboxRepository outboxRepository;
    private final AuditEventDocument document;
    private final TransactionTemplate transactions;
    private final QuickwitProperties properties;

    public AuditIndexRebuildService(UnifiedAuditRepository auditRepository,
                                    AuditOutboxRepository outboxRepository,
                                    AuditEventDocument document,
                                    PlatformTransactionManager txManager,
                                    QuickwitProperties properties) {
        this.auditRepository = auditRepository;
        this.outboxRepository = outboxRepository;
        this.document = document;
        this.transactions = new TransactionTemplate(txManager);
        this.properties = properties;
    }

    /** Rebuild only makes sense while the index and its relay are
     * on; otherwise queued rows would never drain (runtime-3). */
    public boolean isAvailable() {
        return properties.isEnabled() && properties.isRelayEnabled();
    }

    public AuditIndexAdmin.RebuildResult rebuild(String tenantId) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        long scanned = 0;
        long queued = 0;
        long cursor = 0;
        while (true) {
            long after = cursor;
            List<UnifiedAuditEntity> batch = transactions.execute(status ->
                    auditRepository.findAll(specification(tenant, after),
                            PageRequest.of(0, BATCH_SIZE,
                                    Sort.by(Sort.Direction.ASC, "id")))
                            .getContent());
            if (batch == null || batch.isEmpty()) {
                break;
            }
            scanned += batch.size();
            cursor = batch.get(batch.size() - 1).getId();
            queued += transactions.execute(
                    status -> queueBatch(batch));
            if (batch.size() < BATCH_SIZE) {
                break;
            }
        }
        return new AuditIndexAdmin.RebuildResult(tenant, scanned, queued);
    }

    private long queueBatch(List<UnifiedAuditEntity> batch) {
        List<Long> auditIds = batch.stream()
                .map(UnifiedAuditEntity::getId).toList();
        Map<Long, AuditOutboxEntity> existing = outboxRepository
                .findByAuditIdIn(auditIds).stream()
                .collect(Collectors.toMap(AuditOutboxEntity::getAuditId,
                        Function.identity()));
        Instant now = Instant.now();
        long queued = 0;
        for (UnifiedAuditEntity row : batch) {
            AuditOutboxEntity outbox = existing.get(row.getId());
            if (outbox == null) {
                outboxRepository.save(document.newOutboxRow(row));
                queued++;
            } else if (QuickwitConstants.SENT.equals(outbox.getStatus())
                    || QuickwitConstants.FAILED.equals(outbox.getStatus())) {
                outbox.setPayloadJson(document.toJson(row));
                outbox.setStatus(QuickwitConstants.PENDING);
                outbox.setAttempts(0);
                outbox.setNextAttemptAt(now);
                outbox.setLockedAt(null);
                outbox.setSentAt(null);
                outbox.setLastError(null);
                outbox.setUpdatedAt(now);
                outboxRepository.save(outbox);
                queued++;
            } else {
                // Already PENDING/SENDING: it will relay, so it is
                // part of the queued total the operator sees.
                queued++;
            }
        }
        return queued;
    }

    private Specification<UnifiedAuditEntity> specification(String tenant,
                                                            long afterId) {
        return (root, cq, cb) -> {
            List<Predicate> predicates = List.of(
                    cb.equal(root.get("tenantId"), tenant),
                    cb.greaterThan(root.get("id"), afterId));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
