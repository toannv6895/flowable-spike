package com.example.spike.sla.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalRepository;
import com.example.spike.sla.infrastructure.persistence.SlaSignalEffectRepository;
import com.example.spike.sla.multilevel.application.MlEscalationActionListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Safety net for lost afterCommit SLA signals (S5/S6, design §4):
 * polls {@code sla_pending_signal} for PENDING rows past their
 * stale/backoff threshold, claims each with a conditional-update
 * lease (exactly one node replays it; an expired lease is
 * reclaimable so a dead node cannot wedge a signal), and replays
 * through the same handlers the fast path uses.
 *
 * <p>Semantics are at-least-once delivery, stated plainly: a crash
 * after the handler's effect committed but before mark-done
 * replays the handler. The duplicate effect is suppressed, not
 * merely tolerated: the fast path takes this same claim lease
 * before executing (no concurrent fast-path/sweeper execution),
 * and escalation consumers record an effect-ledger row in the
 * same transaction as the database effect (email-queue enqueue,
 * task reassign/complete), so a crash-window replay finds the
 * ledger row and stands down. Completion is idempotent per half
 * (classic and multilevel close independently). The alternative —
 * at-most-once with silent loss — is the bug this net replaces.
 *
 * <p>A replay failure reschedules with exponential backoff (base
 * doubling per attempt, capped); exhausting the attempt budget
 * marks the row FAILED, writes audit (silo + unified mirror)
 * and logs ERROR. DONE rows are kept for a retention window, then
 * deleted; FAILED rows are kept longer (operator requeue window,
 * F-QA-5), then deleted by age — the audit row remains. Backlog
 * counts are logged when there is pending/replayed work or the
 * FAILED count changed since the last sweep, so a standing FAILED
 * backlog is reported once, not re-logged every poll.
 *
 * <p>Defaults: first sweep 1 minute after boot, then every 30s.
 * Tune with {@code sla.pending-signal.*}; set
 * {@code sla.pending-signal.enabled=false} to disable (signals then
 * accumulate PENDING — visible in the table, not lost).
 */
@Component
public class SlaPendingSignalSweeper {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaPendingSignalSweeper.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final SlaPendingSignalRepository signals;
    private final SlaSignalEffectRepository effects;
    private final SlaRuntimeService runtimeService;
    private final MlEscalationActionListener escalationActions;
    private final SlaAuditWriter auditWriter;
    private final Clock wallClock;
    private final boolean enabled;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration claimLease;
    private final Duration backoffBase;
    private final Duration backoffCap;
    private final Duration doneRetention;
    private final Duration failedRetention;
    /** FAILED count at the last backlog log; -1 = never logged. */
    private volatile long lastLoggedFailed = -1;

    @Autowired
    public SlaPendingSignalSweeper(
            SlaPendingSignalRepository signals,
            SlaSignalEffectRepository effects,
            SlaRuntimeService runtimeService,
            MlEscalationActionListener escalationActions,
            SlaAuditWriter auditWriter,
            @Qualifier(SlaClockConfig.BEAN_NAME) Clock wallClock,
            @Value("${sla.pending-signal.enabled:true}") boolean enabled,
            @Value("${sla.pending-signal.batch-size:100}") int batchSize,
            @Value("${sla.pending-signal.max-attempts:10}") int maxAttempts,
            @Value("${sla.pending-signal.claim-lease-seconds:120}")
            long claimLeaseSeconds,
            @Value("${sla.pending-signal.backoff-base-seconds:30}")
            long backoffBaseSeconds,
            @Value("${sla.pending-signal.backoff-cap-seconds:1800}")
            long backoffCapSeconds,
            @Value("${sla.pending-signal.done-retention-days:30}")
            long doneRetentionDays,
            @Value("${sla.pending-signal.failed-retention-days:90}")
            long failedRetentionDays) {
        this.signals = signals;
        this.effects = effects;
        this.runtimeService = runtimeService;
        this.escalationActions = escalationActions;
        this.auditWriter = auditWriter;
        this.wallClock = wallClock;
        this.enabled = enabled;
        this.batchSize = Math.max(1, batchSize);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.claimLease = Duration.ofSeconds(Math.max(1, claimLeaseSeconds));
        this.backoffBase = Duration.ofSeconds(Math.max(1, backoffBaseSeconds));
        this.backoffCap = Duration.ofSeconds(
                Math.max(backoffBaseSeconds, backoffCapSeconds));
        this.doneRetention = Duration.ofDays(Math.max(0, doneRetentionDays));
        this.failedRetention = Duration.ofDays(
                Math.max(0, failedRetentionDays));
    }

    /** Test/legacy constructor without effect-ledger retention. */
    public SlaPendingSignalSweeper(
            SlaPendingSignalRepository signals,
            SlaRuntimeService runtimeService,
            MlEscalationActionListener escalationActions,
            SlaAuditWriter auditWriter, Clock wallClock, boolean enabled,
            int batchSize, int maxAttempts, long claimLeaseSeconds,
            long backoffBaseSeconds, long backoffCapSeconds,
            long doneRetentionDays, long failedRetentionDays) {
        this(signals, null, runtimeService, escalationActions,
                auditWriter, wallClock, enabled, batchSize, maxAttempts,
                claimLeaseSeconds, backoffBaseSeconds, backoffCapSeconds,
                doneRetentionDays, failedRetentionDays);
    }

    @Scheduled(initialDelayString = "${sla.pending-signal.initial-delay-ms:60000}",
            fixedDelayString = "${sla.pending-signal.poll-ms:30000}")
    public void sweep() {
        if (!enabled) {
            return;
        }
        sweepAt(wallClock.instant());
    }

    /**
     * One sweep at an explicit instant (also the test entry point).
     * Returns how many signals were replayed to DONE by this sweep.
     * A failure on one signal never blocks the rest of the batch.
     */
    public int sweepAt(Instant now) {
        List<SlaPendingSignalEntity> due = signals.findDue(
                SlaPendingSignalEntity.STATE_PENDING, now,
                PageRequest.of(0, batchSize));
        int replayed = 0;
        for (SlaPendingSignalEntity signal : due) {
            if (replayClaimed(signal, now)) {
                replayed++;
            }
        }
        cleanupRetention(now);
        logBacklog(replayed);
        return replayed;
    }

    private boolean replayClaimed(SlaPendingSignalEntity signal, Instant now) {
        // Anchor the lease at claim time, not sweep start: a batch
        // that takes longer than the lease would otherwise claim
        // its later rows with an already-expired lease, letting a
        // second node claim and replay the same row concurrently.
        Instant claimNow = wallClock.instant();
        if (claimNow.isBefore(now)) {
            claimNow = now;
        }
        Instant leaseUntil = claimNow.plus(claimLease);
        if (signals.claim(signal.getId(),
                SlaPendingSignalEntity.STATE_PENDING, claimNow,
                leaseUntil) != 1) {
            // Another node (or the fast path) got there first.
            return false;
        }
        try {
            replay(signal);
        } catch (RuntimeException e) {
            handleFailure(signal, leaseUntil, now, e);
            return false;
        }
        int updated = signals.markDoneClaimed(signal.getId(),
                SlaPendingSignalEntity.STATE_PENDING,
                SlaPendingSignalEntity.STATE_DONE, leaseUntil,
                wallClock.instant());
        if (updated != 1) {
            // Lease expired mid-replay and another outcome won; the
            // effect ledger suppressed any duplicate effect, and
            // the winning outcome stands — nothing to repair.
            LOG.warn("Pending signal {} replayed but mark-done lost "
                    + "the claim race kind={} dedupeKey={}",
                    signal.getId(), signal.getKind(), signal.getDedupeKey());
            return false;
        }
        LOG.info("Pending signal replayed id={} kind={} attempts={} "
                + "dedupeKey={}", signal.getId(), signal.getKind(),
                signal.getAttempts(), signal.getDedupeKey());
        return true;
    }

    private void replay(SlaPendingSignalEntity signal) {
        switch (signal.getKind()) {
            case SlaPendingSignalEntity.KIND_COMPLETION ->
                    runtimeService.onScopeCompleted(signal.getScopeType(),
                            signal.getScopeId(), signal.getActor(),
                            signal.getClockLevel(), signal.getClockSubjectId(),
                            signal.getClockScopeKey(), signal.getClockOutcome());
            case SlaPendingSignalEntity.KIND_ESCALATION_ACTION ->
                    escalationActions.execute(new MlEscalationEvents
                            .EscalationActionRequested(signal.getTenantId(),
                                    signal.getClockId() == null
                                            ? 0L : signal.getClockId(),
                                    signal.getClockSubjectId(),
                                    signal.getClockLevel(),
                                    signal.getClockScopeKey(),
                                    signal.getTaskId(), signal.getMilestone(),
                                    signal.getAction(), signal.getRecipient(),
                                    signal.getOccurredAt(),
                                    signal.getWindowKey(),
                                    signal.getDedupeKey()));
            default -> throw new IllegalStateException(
                    "unknown pending signal kind " + signal.getKind());
        }
    }

    private void handleFailure(SlaPendingSignalEntity signal,
                               Instant leaseUntil, Instant now,
                               RuntimeException failure) {
        int attempts = signal.getAttempts() + 1;
        String error = truncate(failure.getClass().getSimpleName()
                + ": " + failure.getMessage());
        if (attempts >= maxAttempts) {
            int updated = signals.markFailedClaimed(signal.getId(),
                    SlaPendingSignalEntity.STATE_PENDING,
                    SlaPendingSignalEntity.STATE_FAILED, leaseUntil,
                    attempts, error, wallClock.instant());
            if (updated == 1) {
                LOG.error("Pending signal FAILED after {} attempts id={} "
                        + "kind={} dedupeKey={}: {}", attempts,
                        signal.getId(), signal.getKind(),
                        signal.getDedupeKey(), error, failure);
                auditFailed(signal, attempts, error);
            }
            return;
        }
        // Backoff runs from the failure, not the sweep start, so a
        // long batch cannot make a row immediately re-claimable.
        Instant failedAt = wallClock.instant();
        if (failedAt.isBefore(now)) {
            failedAt = now;
        }
        Instant nextAttemptAt = failedAt.plus(backoffFor(attempts));
        int updated = signals.rescheduleClaimed(signal.getId(),
                SlaPendingSignalEntity.STATE_PENDING, leaseUntil, attempts,
                nextAttemptAt, error, wallClock.instant());
        if (updated == 1) {
            LOG.warn("Pending signal replay failed id={} kind={} "
                    + "attempt={}/{} nextAttemptAt={}: {}",
                    signal.getId(), signal.getKind(), attempts, maxAttempts,
                    nextAttemptAt, error);
        }
    }

    /** Exponential backoff: base, 2·base, 4·base, … capped. */
    Duration backoffFor(int attempts) {
        long multiplier = 1L << Math.min(attempts - 1, 20);
        Duration backoff = backoffBase.multipliedBy(multiplier);
        return backoff.compareTo(backoffCap) > 0 ? backoffCap : backoff;
    }

    private void auditFailed(SlaPendingSignalEntity signal, int attempts,
                             String error) {
        try {
            // Silo audit row + unified mirror via the module's
            // single audit write point; *_FAILED maps to FAILURE.
            auditWriter.record(new SlaAuditEntity(signal.getTenantId(),
                    null, AuditEventTypes.PENDING_SIGNAL_FAILED, "system",
                    "pendingSignalId=" + signal.getId()
                            + " kind=" + signal.getKind()
                            + " dedupeKey=" + signal.getDedupeKey()
                            + " attempts=" + attempts
                            + " scope=" + signal.getScopeType() + "/"
                            + signal.getScopeId()
                            + " clock=" + signal.getClockId()
                            + " milestone=" + signal.getMilestone()
                            + " error=" + error));
        } catch (RuntimeException e) {
            // The FAILED row + ERROR log remain the durable record.
            LOG.error("Pending signal FAILED audit write failed id={}: {}",
                    signal.getId(), e.getMessage());
        }
    }

    private void cleanupRetention(Instant now) {
        if (!doneRetention.isZero()) {
            try {
                int deleted = signals.deleteDoneBefore(
                        SlaPendingSignalEntity.STATE_DONE,
                        now.minus(doneRetention));
                if (deleted > 0) {
                    LOG.info("Pending signal retention deleted {} DONE "
                            + "rows older than {}", deleted, doneRetention);
                }
            } catch (RuntimeException e) {
                LOG.warn("Pending signal DONE cleanup failed: {}",
                        e.getMessage());
            }
        }
        if (effects != null && !failedRetention.isZero()) {
            // Effect-ledger rows live at least as long as a FAILED
            // signal can be requeued; deleting one earlier would
            // re-open the duplicate-effect window on requeue.
            try {
                int deleted = effects.deleteAppliedBefore(
                        now.minus(failedRetention));
                if (deleted > 0) {
                    LOG.info("Pending signal retention deleted {} "
                            + "effect-ledger rows older than {}",
                            deleted, failedRetention);
                }
            } catch (RuntimeException e) {
                LOG.warn("Pending signal effect-ledger cleanup failed: {}",
                        e.getMessage());
            }
        }
        if (!failedRetention.isZero()) {
            try {
                int deleted = signals.deleteFailedBefore(
                        SlaPendingSignalEntity.STATE_FAILED,
                        now.minus(failedRetention));
                if (deleted > 0) {
                    LOG.info("Pending signal retention deleted {} FAILED "
                            + "rows older than {} (audit rows remain)",
                            deleted, failedRetention);
                }
            } catch (RuntimeException e) {
                LOG.warn("Pending signal FAILED cleanup failed: {}",
                        e.getMessage());
            }
        }
    }

    private void logBacklog(int replayed) {
        try {
            long pending = signals.countByState(
                    SlaPendingSignalEntity.STATE_PENDING);
            long failed = signals.countByState(
                    SlaPendingSignalEntity.STATE_FAILED);
            // A standing FAILED backlog is logged once (and again
            // only when its count changes), not on every poll.
            if (pending > 0 || replayed > 0
                    || (failed != lastLoggedFailed
                            && (failed > 0 || lastLoggedFailed > 0))) {
                LOG.info("Pending signals: replayed={} pending={} failed={}",
                        replayed, pending, failed);
                lastLoggedFailed = failed;
            }
        } catch (RuntimeException e) {
            LOG.warn("Pending signal backlog count failed: {}",
                    e.getMessage());
        }
    }

    private static String truncate(String value) {
        return value.length() > MAX_ERROR_LENGTH
                ? value.substring(0, MAX_ERROR_LENGTH) : value;
    }
}
