package com.example.spike;

import com.example.spike.work.application.SlaAssignmentActionListener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.api.SlaSignalEffectLedger;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * REASSIGN/RESOLVE consumer idempotency: ledger-suppressed replay
 * never touches the task again, goal-state no-ops stay success,
 * a lost concurrent race converges to duplicate-suppressed, and
 * tenant mismatch still fails closed.
 */
class SlaAssignmentActionListenerTest {

    private static final Instant NOW =
            Instant.parse("2026-12-24T03:00:00Z");

    private record Fixture(SlaAssignmentActionListener listener,
                           TaskService tasks, AuditTrail audit,
                           List<String> ledgerActions) {
    }

    /** Ledger stub: applies unless the dedupe key was seen before. */
    private Fixture fixture(boolean alreadyApplied) {
        TaskService tasks = mock(TaskService.class);
        CmmnTaskService cmmn = mock(CmmnTaskService.class);
        TaskQuery cmmnQuery = mock(TaskQuery.class);
        when(cmmn.createTaskQuery()).thenReturn(cmmnQuery);
        when(cmmnQuery.taskId(anyString())).thenReturn(cmmnQuery);
        when(cmmnQuery.singleResult()).thenReturn(null);
        AuditTrail audit = mock(AuditTrail.class);
        List<String> seen = new ArrayList<>();
        SlaSignalEffectLedger ledger = (tenantId, dedupeKey, action,
                                        effect) -> {
            if (alreadyApplied || seen.contains(dedupeKey)) {
                return false;
            }
            seen.add(dedupeKey);
            effect.run();
            return true;
        };
        return new Fixture(new SlaAssignmentActionListener(tasks, cmmn,
                audit, ledger), tasks, audit, seen);
    }

    private Task task(String assignee, String tenantId) {
        Task task = mock(Task.class);
        when(task.getAssignee()).thenReturn(assignee);
        when(task.getTenantId()).thenReturn(tenantId);
        return task;
    }

    private void locateReturns(Fixture fixture, Task task) {
        TaskQuery query = mock(TaskQuery.class);
        when(fixture.tasks().createTaskQuery()).thenReturn(query);
        when(query.taskId(anyString())).thenReturn(query);
        when(query.singleResult()).thenReturn(task);
    }

    private MlEscalationEvents.AssignmentActionRequested event(
            String action, String recipient) {
        return new MlEscalationEvents.AssignmentActionRequested(
                "tenant-1", 7L, "case-1", MlConstants.LEVEL_STEP,
                "step:task-1", "task-1", MlConstants.MILESTONE_DEADLINE,
                action, recipient, NOW, "dedupe-1");
    }

    private String auditedDetail(Fixture fixture) {
        ArgumentCaptor<AuditTrail.AuditEvent> captor =
                ArgumentCaptor.forClass(AuditTrail.AuditEvent.class);
        verify(fixture.audit()).record(captor.capture());
        return captor.getValue().detail();
    }

    @Test
    void reassignAppliesOnceAndAuditsDedupeKey() {
        Fixture fixture = fixture(false);
        locateReturns(fixture, task("alice", "tenant-1"));

        fixture.listener().onAssignmentAction(
                event(MlConstants.ACTION_REASSIGN, "lead-1"));

        verify(fixture.tasks()).setAssignee("task-1", "lead-1");
        assertThat(auditedDetail(fixture))
                .contains("reassigned").contains("dedupeKey=dedupe-1");
    }

    @Test
    void replaySuppressesSecondReassign() {
        Fixture fixture = fixture(true);
        locateReturns(fixture, task("alice", "tenant-1"));

        fixture.listener().onAssignmentAction(
                event(MlConstants.ACTION_REASSIGN, "lead-1"));

        verify(fixture.tasks(), never()).setAssignee(anyString(),
                anyString());
        assertThat(auditedDetail(fixture))
                .contains("duplicateSuppressed");
    }

    @Test
    void resolveAlreadyGoneTaskIsNoOpSuccess() {
        Fixture fixture = fixture(false);
        locateReturns(fixture, null);
        fixture.listener().onAssignmentAction(
                event(MlConstants.ACTION_RESOLVE, "lead-1"));

        verify(fixture.tasks(), never()).complete(anyString());
        assertThat(auditedDetail(fixture)).contains("taskAlreadyGone");
    }

    @Test
    void lostResolveRaceConvergesToDuplicateSuppressed() {
        Fixture fixture = fixture(false);
        Task task = task("alice", "tenant-1");
        TaskQuery query = mock(TaskQuery.class);
        when(fixture.tasks().createTaskQuery()).thenReturn(query);
        when(query.taskId(anyString())).thenReturn(query);
        // First locate finds the task; complete loses the race;
        // convergence re-locate finds it gone.
        when(query.singleResult()).thenReturn(task, (Task) null);
        doThrow(new IllegalStateException("task already completed"))
                .when(fixture.tasks()).complete("task-1");

        fixture.listener().onAssignmentAction(
                event(MlConstants.ACTION_RESOLVE, "lead-1"));

        assertThat(auditedDetail(fixture))
                .contains("duplicateSuppressed")
                .contains("taskAlreadyGone");
    }

    @Test
    void tenantMismatchStillFailsClosed() {
        Fixture fixture = fixture(false);
        locateReturns(fixture, task("alice", "other-tenant"));

        assertThatThrownBy(() -> fixture.listener().onAssignmentAction(
                event(MlConstants.ACTION_REASSIGN, "lead-1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenant mismatch");
        verify(fixture.tasks(), never()).setAssignee(anyString(),
                anyString());
    }
}
