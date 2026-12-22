package com.example.spike.sla.phase1.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.auditmirror.AuditMirror;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.phase1.domain.Phase1Constants;
import com.example.spike.sla.phase1.domain.UrgencyScorer;
import com.example.spike.sla.phase1.events.SlaPhase1Events;
import com.example.spike.sla.phase1.infrastructure.persistence.SlaRiskDedupeEntity;
import com.example.spike.sla.phase1.infrastructure.persistence.SlaRiskDedupeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * At-risk / breach event publication with dedupe (phase-1 residual).
 *
 * <p>Detection runs over already-loaded instances (the overview's
 * single load, or the explicit risk-scan endpoint) — it never queries
 * or writes SLA runtime state. Each newly detected
 * (tenant, instance, milestone, window) publishes one Spring
 * {@link SlaPhase1Events} application event and one unified-audit row
 * (which carries the transactional outbox entry for the Quickwit
 * projection, see {@link UnifiedAuditService}); repeats inside the
 * window are counted as deduped and publish nothing, so opening the
 * overview in a loop cannot spam consumers or audit.
 *
 * <p>Windows: at-risk re-notifies once per
 * {@link Phase1Constants#RISK_DEDUPE_WINDOW_MINUTES} bucket while the
 * instance stays at risk; breach-observed fires once per
 * instance+milestone per process lifetime (the core runtime already
 * audits the breach itself; this is the phase-1 observed signal for
 * consumers that only listen to the phase-1 contract). The dedupe
 * store is in-memory: after a restart an at-risk/breached instance
 * may publish once more — bounded, never a flood, and stated here
 * rather than hidden.
 *
 * <p>Only ACTIVE instances are considered: suspended clocks are
 * frozen and completed instances are history, so neither is
 * "at risk" nor newly breached.
 */
@Service
public class SlaRiskEventDetector {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaRiskEventDetector.class);
    private static final String RESOURCE_TYPE = "slaInstance";
    private static final String ACTOR_SYSTEM = "system";
    private static final String DUE_REACTION = "REACTION";
    private static final String DUE_COMPLETION = "COMPLETION";

    private final ApplicationEventPublisher eventPublisher;
    private final UnifiedAuditService auditService;
    private final SlaRiskDedupeRepository dedupeRepository;
    private final TransactionTemplate newTransaction;

    /** Fallback dedupe key -> bucket, only without a repository. */
    private final ConcurrentHashMap<String, Long> published =
            new ConcurrentHashMap<>();

    @Autowired
    public SlaRiskEventDetector(ApplicationEventPublisher eventPublisher,
                                UnifiedAuditService auditService,
                                SlaRiskDedupeRepository dedupeRepository,
                                PlatformTransactionManager txManager) {
        this.eventPublisher = eventPublisher;
        this.auditService = auditService;
        this.dedupeRepository = dedupeRepository;
        this.newTransaction = new TransactionTemplate(txManager);
        this.newTransaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Embedder/unit-test constructor: in-memory dedupe fallback. */
    public SlaRiskEventDetector(ApplicationEventPublisher eventPublisher,
                                UnifiedAuditService auditService) {
        this.eventPublisher = eventPublisher;
        this.auditService = auditService;
        this.dedupeRepository = null;
        this.newTransaction = null;
    }

    /** Outcome of one detection pass; counts are exact, not sampled. */
    public record ScanResult(int atRiskDetected, int breachesDetected,
                             int eventsPublished, int eventsDeduped) {
    }

    public ScanResult detect(String tenantId,
                             List<SlaInstanceEntity> instances,
                             int atRiskWithinHours, Instant now) {
        Duration window = Duration.ofHours(atRiskWithinHours);
        Instant horizon = now.plus(window);
        long bucket = now.getEpochSecond()
                / (Phase1Constants.RISK_DEDUPE_WINDOW_MINUTES * 60);
        prune(bucket);
        int atRisk = 0;
        int breaches = 0;
        int sent = 0;
        int deduped = 0;
        for (SlaInstanceEntity instance : instances) {
            if (!InstanceStates.ACTIVE.equals(instance.getState())) {
                continue;
            }
            // Breach milestones (once per instance+kind).
            if (instance.isReactionBreached()) {
                breaches++;
                if (publishBreach(tenantId, instance, DUE_REACTION,
                        Phase1Constants.MILESTONE_BREACHED_REACTION,
                        now)) {
                    sent++;
                } else {
                    deduped++;
                }
            }
            if (instance.isCompletionBreached()) {
                breaches++;
                if (publishBreach(tenantId, instance, DUE_COMPLETION,
                        Phase1Constants.MILESTONE_BREACHED_COMPLETION,
                        now)) {
                    sent++;
                } else {
                    deduped++;
                }
            }
            // At-risk milestones: pending due inside (now, horizon],
            // not already breached for that kind.
            if (!instance.isReactionBreached()
                    && instance.getReactionActual() == null
                    && inWindow(instance.getReactionDue(), now, horizon)) {
                atRisk++;
                if (publishAtRisk(tenantId, instance, DUE_REACTION,
                        Phase1Constants.MILESTONE_AT_RISK_REACTION,
                        instance.getReactionDue(), window, bucket, now)) {
                    sent++;
                } else {
                    deduped++;
                }
            }
            if (!instance.isCompletionBreached()
                    && instance.getCompletionActual() == null
                    && inWindow(instance.getCompletionDue(), now,
                            horizon)) {
                atRisk++;
                if (publishAtRisk(tenantId, instance, DUE_COMPLETION,
                        Phase1Constants.MILESTONE_AT_RISK_COMPLETION,
                        instance.getCompletionDue(), window, bucket,
                        now)) {
                    sent++;
                } else {
                    deduped++;
                }
            }
        }
        return new ScanResult(atRisk, breaches, sent, deduped);
    }

    private boolean publishAtRisk(String tenantId,
                                  SlaInstanceEntity instance,
                                  String dueKind, String milestone,
                                  Instant dueAt, Duration window,
                                  long bucket, Instant now) {
        if (!claim(tenantId, instance.getId(), milestone, bucket,
                now)) {
            return false;
        }
        int urgency = UrgencyScorer.score(
                SlaOverviewService.snapshotOf(instance), now, window)
                .total();
        eventPublisher.publishEvent(new SlaPhase1Events.SlaAtRiskDetected(
                tenantId, instance.getId(), instance.getScopeType(),
                instance.getScopeId(), dueAt, urgency, now));
        audit(tenantId, Phase1Constants.AUDIT_ACTION_AT_RISK, instance,
                AuditDefaults.SUCCESS,
                "milestone=" + milestone + "; dueKind=" + dueKind
                        + "; dueAt=" + dueAt + "; urgency=" + urgency);
        return true;
    }

    private boolean publishBreach(String tenantId,
                                  SlaInstanceEntity instance,
                                  String dueKind, String milestone,
                                  Instant now) {
        // Bucket -1 = once ever, never pruned.
        if (!claim(tenantId, instance.getId(), milestone, -1L, now)) {
            return false;
        }
        eventPublisher.publishEvent(
                new SlaPhase1Events.SlaBreachedObserved(tenantId,
                        instance.getId(), instance.getScopeType(),
                        instance.getScopeId(), dueKind, now));
        audit(tenantId, Phase1Constants.AUDIT_ACTION_BREACH_OBSERVED,
                instance, AuditDefaults.FAILURE,
                "milestone=" + milestone + "; dueKind=" + dueKind);
        return true;
    }

    /**
     * Atomically claim a dedupe slot; false when already published.
     * Durable path: insert the slot in its own transaction — the
     * unique constraint decides races and restarts (F-12).
     */
    private boolean claim(String tenantId, long instanceId,
                          String milestone, long bucket, Instant now) {
        if (dedupeRepository == null) {
            String key = tenantId + '|' + instanceId + '|' + milestone;
            Long previous = published.putIfAbsent(key, bucket);
            if (previous == null) {
                return true;
            }
            if (previous == bucket) {
                return false;
            }
            return published.replace(key, previous, bucket);
        }
        try {
            newTransaction.executeWithoutResult(status ->
                    dedupeRepository.saveAndFlush(
                            new SlaRiskDedupeEntity(tenantId,
                                    instanceId, milestone, bucket,
                                    now)));
            return true;
        } catch (DataIntegrityViolationException alreadyPublished) {
            return false;
        }
    }

    /** Bound storage: drop at-risk buckets older than two windows. */
    private void prune(long currentBucket) {
        if (dedupeRepository == null) {
            published.entrySet().removeIf(e -> e.getValue() >= 0
                    && e.getValue() < currentBucket - 1);
            return;
        }
        try {
            newTransaction.executeWithoutResult(status ->
                    dedupeRepository.deleteBucketsBefore(
                            currentBucket - 1));
        } catch (RuntimeException e) {
            LOG.debug("Risk dedupe prune failed: {}", e.getMessage());
        }
    }

    private void audit(String tenantId, String action,
                       SlaInstanceEntity instance, String outcome,
                       String detail) {
        try {
            auditService.record(UnifiedAuditService.AuditEvent.user(
                    tenantId, AuditMirror.CATEGORY_SLA, action,
                    ACTOR_SYSTEM, RESOURCE_TYPE,
                    String.valueOf(instance.getId()), outcome, detail));
        } catch (RuntimeException e) {
            // Audit is secondary to the event; never sink detection.
            LOG.warn("SLA risk audit write failed action={} instance={}: {}",
                    action, instance.getId(), e.getMessage());
        }
    }

    private static boolean inWindow(Instant due, Instant now,
                                    Instant horizon) {
        return due != null && due.isAfter(now) && !due.isAfter(horizon);
    }
}
