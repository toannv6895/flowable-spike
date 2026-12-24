package com.example.spike.sla.multilevel.application;

import java.util.List;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.org.api.OrgException;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.sla.application.SlaNotificationSender;
import com.example.spike.sla.application.SlaPendingSignalService;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.api.SlaSignalEffectLedger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.example.spike.audit.api.AuditTrail;

/**
 * Executes multilevel escalation actions after the evaluate
 * transaction commits (AG-1: actions are executed, not just booked).
 *
 * <ul>
 *   <li>NOTIFY — resolved to an email (recipient as address, or the
 *       org-directory user of that id in the tenant) and sent through
 *       the platform notification module via
 *       {@link SlaNotificationSender}; a recipient with no resolvable
 *       email is recorded in unified audit as undeliverable instead
 *       of being silently dropped.</li>
 *   <li>REASSIGN / RESOLVE — written to unified audit and
 *       re-published as {@link MlEscalationEvents.AssignmentActionRequested}
 *       for the Work/assignment module. That consumer is outside the
 *       multilevel ownership; until it lands, the audit row is the
 *       durable record of the request (documented seam, not a silent
 *       no-op).</li>
 * </ul>
 * Every executed action also lands in unified audit (outbox-backed),
 * so Hub/Audit sees multilevel escalation next to core SLA events.
 *
 * <p>Reliability (S6/F-5-4): the evaluate transaction records a
 * pending-signal intent for every action; this listener is the
 * fast path, claims the signal's lease before executing (so a
 * slow fast path and a sweeper replay never execute concurrently)
 * and marks it DONE under that lease on success. A failure (or a
 * crash before this listener runs) leaves the signal PENDING for
 * {@code SlaPendingSignalSweeper} to replay through
 * {@link #execute}. Delivery is at-least-once, but the duplicate
 * database effect is suppressed by the consumer effect ledger
 * (NOTIFY enqueue here, REASSIGN/RESOLVE in the Work consumer):
 * a crash after the effect committed and before mark-done
 * replays into a ledger hit, audited as duplicate-suppressed,
 * instead of a second email / assignment.
 * An undeliverable recipient is a terminal outcome (audited
 * FAILURE, marked DONE): replaying cannot invent an email address.
 * Only not-found / inactive recipients are terminal (F-QA-3); an
 * org-directory infrastructure failure propagates so the pending
 * signal stays PENDING and the sweeper retries instead of the
 * notification being stamped undeliverable forever.
 */
@Component
public class MlEscalationActionListener {

    private static final Logger LOG =
            LoggerFactory.getLogger(MlEscalationActionListener.class);

    private final SlaNotificationSender notificationSender;
    private final AuditTrail unifiedAudit;
    private final OrgDirectory orgDirectory;
    private final ApplicationEventPublisher eventPublisher;
    private final SlaPendingSignalService pendingSignals;
    private final SlaSignalEffectLedger effectLedger;

    @Autowired
    public MlEscalationActionListener(SlaNotificationSender notificationSender,
                                      AuditTrail unifiedAudit,
                                      OrgDirectory orgDirectory,
                                      ApplicationEventPublisher eventPublisher,
                                      SlaPendingSignalService pendingSignals,
                                      SlaSignalEffectLedger effectLedger) {
        this.notificationSender = notificationSender;
        this.unifiedAudit = unifiedAudit;
        this.orgDirectory = orgDirectory;
        this.eventPublisher = eventPublisher;
        this.pendingSignals = pendingSignals;
        this.effectLedger = effectLedger;
    }

    /** Test/legacy constructor: effects run without a ledger. */
    public MlEscalationActionListener(SlaNotificationSender notificationSender,
                                      AuditTrail unifiedAudit,
                                      OrgDirectory orgDirectory,
                                      ApplicationEventPublisher eventPublisher,
                                      SlaPendingSignalService pendingSignals) {
        this(notificationSender, unifiedAudit, orgDirectory,
                eventPublisher, pendingSignals,
                (tenantId, dedupeKey, action, effect) -> {
                    effect.run();
                    return true;
                });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEscalationAction(
            MlEscalationEvents.EscalationActionRequested event) {
        SlaPendingSignalService.Claim claim = null;
        try {
            // Claim before the effect: a fast path slower than the
            // stale threshold must not execute next to a sweeper
            // replay of the same signal.
            claim = pendingSignals.claimFastPath(event.dedupeKey());
            if (!claim.mayExecute()) {
                audit(event, AuditDefaults.SUCCESS,
                        "duplicateSuppressed claimStatus=" + claim.status());
                return;
            }
            execute(event);
            pendingSignals.markDoneClaimed(claim);
        } catch (RuntimeException e) {
            pendingSignals.releaseClaim(claim);
            // Post-commit: the dedupe ledger already committed. The
            // pending signal stays PENDING for sweeper replay
            // (at-least-once); audit this failed attempt so the
            // failure is visible even before the replay.
            LOG.warn("Multilevel escalation action failed clock={} action={} "
                    + "(pending signal kept for sweeper replay): {}",
                    event.clockId(), event.action(), e.getMessage());
            audit(event, AuditDefaults.FAILURE,
                    "executionFailed=" + e.getMessage());
        }
    }

    /**
     * Execute one escalation action; throws on failure so the
     * caller (fast path or pending sweeper) knows the signal is
     * not done. Shared by both paths so replay semantics cannot
     * drift from fast-path semantics.
     */
    public void execute(MlEscalationEvents.EscalationActionRequested event) {
        if (MlConstants.ACTION_NOTIFY.equals(event.action())) {
            // Ledger row + email-queue enqueue commit atomically;
            // a crash-window replay suppresses the second enqueue.
            boolean applied = effectLedger.executeOnce(event.tenantId(),
                    event.dedupeKey(), event.action(),
                    () -> notifyRecipient(event));
            if (!applied) {
                audit(event, AuditDefaults.SUCCESS,
                        "duplicateSuppressed effectAlreadyApplied");
            }
        } else {
            eventPublisher.publishEvent(
                    new MlEscalationEvents.AssignmentActionRequested(
                            event.tenantId(), event.clockId(),
                            event.subjectId(), event.level(),
                            event.scopeKey(), event.taskId(),
                            event.milestone(), event.action(),
                            event.recipient(), event.occurredAt(),
                            event.dedupeKey()));
            audit(event, AuditDefaults.SUCCESS,
                    "assignmentActionRequested=" + event.action()
                            + " dedupeKey=" + event.dedupeKey());
        }
    }

    private void notifyRecipient(
            MlEscalationEvents.EscalationActionRequested event) {
        String email = resolveEmail(event.tenantId(), event.recipient());
        if (email == null) {
            audit(event, AuditDefaults.FAILURE,
                    "notifyUndeliverable recipient=" + event.recipient());
            return;
        }
        notificationSender.sendEmail(event.tenantId(), null, List.of(email),
                List.of(),
                "[SLA] " + event.level() + " " + event.milestone()
                        + " — " + event.subjectId() + "/" + event.scopeKey(),
                "SLA milestone " + event.milestone() + " crossed for "
                        + event.level() + " clock " + event.scopeKey()
                        + " of " + event.subjectId() + " at "
                        + event.occurredAt() + ".",
                "text/plain");
        audit(event, AuditDefaults.SUCCESS, "notified=" + email);
    }

    private String resolveEmail(String tenantId, String recipient) {
        if (recipient == null || recipient.isBlank()) {
            return null;
        }
        if (recipient.contains("@")) {
            return recipient;
        }
        try {
            var user = orgDirectory.getUser(tenantId, recipient);
            return user.active() ? user.email() : null;
        } catch (OrgException e) {
            // Not-found is a property of the recipient, not of the
            // directory's health: terminal. Any other org failure
            // (and any non-org runtime failure, which is not caught
            // here at all) is treated as transient and propagates
            // for pending-signal replay.
            if (e.getStatus() == 404) {
                return null;
            }
            throw e;
        }
    }

    private void audit(MlEscalationEvents.EscalationActionRequested event,
                       String outcome, String detail) {
        unifiedAudit.record(AuditTrail.AuditEvent.system(
                event.tenantId(), AuditMirror.CATEGORY_SLA,
                "sla.multilevel.escalation_" + event.action().toLowerCase(),
                "slaMlClock", String.valueOf(event.clockId()), outcome,
                "subject=" + event.subjectId() + " level=" + event.level()
                        + " scope=" + event.scopeKey()
                        + " milestone=" + event.milestone()
                        + " dedupeKey=" + event.dedupeKey()
                        + " " + detail)
                .withCorrelationId("case:" + event.subjectId()));
    }
}
