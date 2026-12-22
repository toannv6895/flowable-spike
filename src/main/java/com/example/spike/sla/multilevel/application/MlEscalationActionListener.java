package com.example.spike.sla.multilevel.application;

import java.util.List;

import com.example.spike.auditmirror.AuditMirror;
import com.example.spike.org.application.OrgDirectoryService;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.sla.application.SlaNotificationSender;
import com.example.spike.sla.multilevel.domain.MlConstants;
import com.example.spike.sla.multilevel.events.MlEscalationEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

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
 */
@Component
public class MlEscalationActionListener {

    private static final Logger LOG =
            LoggerFactory.getLogger(MlEscalationActionListener.class);

    private final SlaNotificationSender notificationSender;
    private final UnifiedAuditService unifiedAudit;
    private final OrgDirectoryService orgDirectory;
    private final ApplicationEventPublisher eventPublisher;

    public MlEscalationActionListener(SlaNotificationSender notificationSender,
                                      UnifiedAuditService unifiedAudit,
                                      OrgDirectoryService orgDirectory,
                                      ApplicationEventPublisher eventPublisher) {
        this.notificationSender = notificationSender;
        this.unifiedAudit = unifiedAudit;
        this.orgDirectory = orgDirectory;
        this.eventPublisher = eventPublisher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEscalationAction(
            MlEscalationEvents.EscalationActionRequested event) {
        try {
            if (MlConstants.ACTION_NOTIFY.equals(event.action())) {
                notifyRecipient(event);
            } else {
                eventPublisher.publishEvent(
                        new MlEscalationEvents.AssignmentActionRequested(
                                event.tenantId(), event.clockId(),
                                event.subjectId(), event.level(),
                                event.scopeKey(), event.taskId(),
                                event.milestone(), event.action(),
                                event.recipient(), event.occurredAt()));
                audit(event, AuditDefaults.SUCCESS,
                        "assignmentActionRequested=" + event.action());
            }
        } catch (RuntimeException e) {
            // Post-commit: the dedupe ledger already committed, so a
            // failed execution must be visible, never retried blindly
            // (that would double-notify). Audit the failure.
            LOG.warn("Multilevel escalation action failed clock={} action={}: {}",
                    event.clockId(), event.action(), e.getMessage());
            audit(event, AuditDefaults.FAILURE,
                    "executionFailed=" + e.getMessage());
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
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void audit(MlEscalationEvents.EscalationActionRequested event,
                       String outcome, String detail) {
        unifiedAudit.record(UnifiedAuditService.AuditEvent.system(
                event.tenantId(), AuditMirror.CATEGORY_SLA,
                "sla.multilevel.escalation_" + event.action().toLowerCase(),
                "slaMlClock", String.valueOf(event.clockId()), outcome,
                "subject=" + event.subjectId() + " level=" + event.level()
                        + " scope=" + event.scopeKey()
                        + " milestone=" + event.milestone() + " " + detail)
                .withCorrelationId("case:" + event.subjectId()));
    }
}
