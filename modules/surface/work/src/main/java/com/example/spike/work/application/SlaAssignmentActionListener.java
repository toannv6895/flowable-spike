package com.example.spike.work.application;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.api.SlaSignalEffectLedger;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import com.example.spike.audit.api.AuditTrail;

/**
 * Work-side consumer of multilevel SLA assignment actions (AG-1):
 * executes REASSIGN / RESOLVE against the real task instead of the
 * request only landing in the audit ledger.
 *
 * <ul>
 *   <li>REASSIGN sets the assignee to the event recipient (the
 *       escalation target configured on the SLA definition, carried
 *       as the clock recipient). Reassigning to the current
 *       assignee is an idempotent no-op.</li>
 *   <li>RESOLVE completes the task; a task that is already gone is
 *       an idempotent no-op (the goal state already holds).</li>
 * </ul>
 *
 * Duplicate delivery (fast path + sweeper replay, crash after the
 * effect committed but before the pending signal was marked DONE)
 * is suppressed by the effect ledger: the ledger row and the
 * Flowable effect commit in one transaction, so a replay audits
 * {@code duplicateSuppressed} instead of re-assigning /
 * re-completing. A concurrent executor that loses the Flowable
 * race but finds the goal state already holding (assignee already
 * the recipient, task already gone) likewise converges to a
 * duplicate-suppressed success instead of a spurious FAILURE +
 * retry cycle.
 *
 * <p>Tenant safety is fail-closed: the task is looked up in both the
 * BPMN and CMMN task services and only touched when its tenant
 * matches the event tenant (blank engine tenant = default tenant);
 * a cross-tenant task is never modified. Every outcome — executed,
 * no-op, or refused — is written to unified audit. Failures are
 * rethrown after the audit (F-QA-1): the caller is the pending-
 * signal fast path / sweeper, which must see the failure to keep
 * the signal PENDING for replay instead of marking it DONE. A
 * RESOLVE whose task is already gone stays a no-op success (the
 * goal state holds); terminal failures (task not found for
 * REASSIGN, tenant mismatch, bad recipient) retry through the
 * attempt budget and end FAILED, visible, not silently dropped.
 */
@Component
public class SlaAssignmentActionListener {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaAssignmentActionListener.class);
    private static final String DEFAULT_TENANT = "default";

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final AuditTrail unifiedAudit;
    private final SlaSignalEffectLedger effectLedger;

    @Autowired
    public SlaAssignmentActionListener(TaskService taskService,
                                       CmmnTaskService cmmnTaskService,
                                       AuditTrail unifiedAudit,
                                       SlaSignalEffectLedger effectLedger) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.unifiedAudit = unifiedAudit;
        this.effectLedger = effectLedger;
    }

    /** Test/legacy constructor: effects run without a ledger. */
    public SlaAssignmentActionListener(TaskService taskService,
                                       CmmnTaskService cmmnTaskService,
                                       AuditTrail unifiedAudit) {
        this(taskService, cmmnTaskService, unifiedAudit,
                (tenantId, dedupeKey, action, effect) -> {
                    effect.run();
                    return true;
                });
    }

    @EventListener
    public void onAssignmentAction(
            MlEscalationEvents.AssignmentActionRequested event) {
        try {
            String[] detail = new String[1];
            boolean applied = effectLedger.executeOnce(event.tenantId(),
                    event.dedupeKey(), event.action(),
                    () -> detail[0] = execute(event));
            audit(event, AuditDefaults.SUCCESS, applied
                    ? detail[0]
                    : "duplicateSuppressed effectAlreadyApplied task="
                            + event.taskId());
        } catch (RuntimeException e) {
            String converged = convergedDetail(event);
            if (converged != null) {
                // Lost a concurrent-execution race, but the goal
                // state already holds: record the ledger row so
                // later replays suppress, and audit the outcome
                // honestly instead of FAILURE + retry.
                effectLedger.executeOnce(event.tenantId(),
                        event.dedupeKey(), event.action(), () -> {
                        });
                audit(event, AuditDefaults.SUCCESS,
                        "duplicateSuppressed " + converged);
                return;
            }
            LOG.warn("SLA assignment action failed clock={} task={} action={}: {}",
                    event.clockId(), event.taskId(), event.action(),
                    e.getMessage());
            try {
                audit(event, AuditDefaults.FAILURE,
                        "executionFailed=" + e.getMessage());
            } catch (RuntimeException auditFailure) {
                e.addSuppressed(auditFailure);
            }
            throw e;
        }
    }

    private String execute(MlEscalationEvents.AssignmentActionRequested event) {
        if (event.taskId() == null || event.taskId().isBlank()) {
            throw new IllegalArgumentException(
                    "assignment action without taskId level=" + event.level());
        }
        LocatedTask located = locate(event);
        if (located == null) {
            if (MlConstants.ACTION_RESOLVE.equals(event.action())) {
                return "taskAlreadyGone task=" + event.taskId();
            }
            throw new IllegalStateException("task not found: " + event.taskId());
        }
        if (!effectiveTenant(event.tenantId())
                .equals(effectiveTenant(located.task().getTenantId()))) {
            throw new IllegalStateException("tenant mismatch for task "
                    + event.taskId() + ": event tenant " + event.tenantId());
        }
        return switch (event.action()) {
            case MlConstants.ACTION_REASSIGN -> reassign(event, located);
            case MlConstants.ACTION_RESOLVE -> resolve(event, located);
            default -> throw new IllegalArgumentException(
                    "unknown assignment action " + event.action());
        };
    }

    private String reassign(MlEscalationEvents.AssignmentActionRequested event,
                            LocatedTask located) {
        String recipient = event.recipient();
        if (recipient == null || recipient.isBlank() || recipient.contains("@")) {
            throw new IllegalArgumentException(
                    "reassign recipient is not a user id: " + recipient);
        }
        String previous = located.task().getAssignee();
        if (recipient.equals(previous)) {
            return "alreadyAssignee=" + recipient + " task=" + event.taskId();
        }
        if (located.cmmn()) {
            cmmnTaskService.setAssignee(event.taskId(), recipient);
        } else {
            taskService.setAssignee(event.taskId(), recipient);
        }
        return "reassigned task=" + event.taskId() + " from=" + previous
                + " to=" + recipient;
    }

    private String resolve(MlEscalationEvents.AssignmentActionRequested event,
                           LocatedTask located) {
        String assignee = located.task().getAssignee();
        if (located.cmmn()) {
            cmmnTaskService.complete(event.taskId());
        } else {
            taskService.complete(event.taskId());
        }
        return "resolved task=" + event.taskId() + " assignee=" + assignee;
    }

    /**
     * Goal-state check after a failed execution: non-null when the
     * effect's goal already holds (a concurrent executor or an
     * earlier crash-window execution applied it), so the failure
     * is a lost race, not a lost effect. Tenant safety still
     * applies when the task exists.
     */
    private String convergedDetail(
            MlEscalationEvents.AssignmentActionRequested event) {
        try {
            if (event.taskId() == null || event.taskId().isBlank()) {
                return null;
            }
            LocatedTask located = locate(event);
            if (located == null) {
                return MlConstants.ACTION_RESOLVE.equals(event.action())
                        ? "taskAlreadyGone task=" + event.taskId() : null;
            }
            if (!effectiveTenant(event.tenantId())
                    .equals(effectiveTenant(located.task().getTenantId()))) {
                return null;
            }
            if (MlConstants.ACTION_REASSIGN.equals(event.action())
                    && event.recipient() != null
                    && event.recipient()
                            .equals(located.task().getAssignee())) {
                return "alreadyAssignee=" + event.recipient()
                        + " task=" + event.taskId();
            }
            return null;
        } catch (RuntimeException lookupFailure) {
            return null;
        }
    }

    private LocatedTask locate(MlEscalationEvents.AssignmentActionRequested event) {
        Task bpmn = taskService.createTaskQuery().taskId(event.taskId())
                .singleResult();
        if (bpmn != null) {
            return new LocatedTask(bpmn, false);
        }
        Task cmmn = cmmnTaskService.createTaskQuery().taskId(event.taskId())
                .singleResult();
        return cmmn == null ? null : new LocatedTask(cmmn, true);
    }

    private static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
    }

    private void audit(MlEscalationEvents.AssignmentActionRequested event,
                       String outcome, String detail) {
        unifiedAudit.record(AuditTrail.AuditEvent.system(
                event.tenantId(), AuditMirror.CATEGORY_SLA,
                "sla.multilevel.assignment_"
                        + String.valueOf(event.action()).toLowerCase(),
                "task", event.taskId(), outcome,
                "clock=" + event.clockId() + " subject=" + event.subjectId()
                        + " level=" + event.level() + " scope=" + event.scopeKey()
                        + " milestone=" + event.milestone()
                        + " dedupeKey=" + event.dedupeKey()
                        + " " + detail)
                .withCorrelationId("case:" + event.subjectId()));
    }

    private record LocatedTask(Task task, boolean cmmn) {
    }
}
