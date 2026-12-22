package com.example.spike.work.application;

import com.example.spike.auditmirror.AuditMirror;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.sla.multilevel.domain.MlConstants;
import com.example.spike.sla.multilevel.events.MlEscalationEvents;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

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
 * Tenant safety is fail-closed: the task is looked up in both the
 * BPMN and CMMN task services and only touched when its tenant
 * matches the event tenant (blank engine tenant = default tenant);
 * a cross-tenant task is never modified. Every outcome — executed,
 * no-op, or refused — is written to unified audit. The event is
 * published after the evaluate transaction commits, so failures
 * here are audited, never thrown back into a committed escalation.
 */
@Component
public class SlaAssignmentActionListener {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaAssignmentActionListener.class);
    private static final String DEFAULT_TENANT = "default";

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final UnifiedAuditService unifiedAudit;

    public SlaAssignmentActionListener(TaskService taskService,
                                       CmmnTaskService cmmnTaskService,
                                       UnifiedAuditService unifiedAudit) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.unifiedAudit = unifiedAudit;
    }

    @EventListener
    public void onAssignmentAction(
            MlEscalationEvents.AssignmentActionRequested event) {
        try {
            String detail = execute(event);
            audit(event, AuditDefaults.SUCCESS, detail);
        } catch (RuntimeException e) {
            LOG.warn("SLA assignment action failed clock={} task={} action={}: {}",
                    event.clockId(), event.taskId(), event.action(),
                    e.getMessage());
            audit(event, AuditDefaults.FAILURE,
                    "executionFailed=" + e.getMessage());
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
        unifiedAudit.record(UnifiedAuditService.AuditEvent.system(
                event.tenantId(), AuditMirror.CATEGORY_SLA,
                "sla.multilevel.assignment_"
                        + String.valueOf(event.action()).toLowerCase(),
                "task", event.taskId(), outcome,
                "clock=" + event.clockId() + " subject=" + event.subjectId()
                        + " level=" + event.level() + " scope=" + event.scopeKey()
                        + " milestone=" + event.milestone() + " " + detail)
                .withCorrelationId("case:" + event.subjectId()));
    }

    private record LocatedTask(Task task, boolean cmmn) {
    }
}
