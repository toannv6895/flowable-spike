package com.example.spike.sla.engine;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.example.spike.sla.application.SlaPendingSignalService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ScopeTypes;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.task.service.delegate.DelegateTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * S5 fast-path regressions (design §4.3): the completion intent is
 * recorded synchronously inside the engine transaction (so a
 * rollback leaves no row and a commit leaves a replayable row),
 * execution still waits for afterCommit, success marks the signal
 * DONE, and failure leaves it PENDING for the sweeper instead of
 * losing the completion (F-5-2).
 */
class SlaCompletionPendingSignalTest {

    @AfterEach
    void clearTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private record Fixture(SlaBpmnEventListener listener,
                           SlaRuntimeService runtime,
                           SlaPendingSignalService pending) {
    }

    private Fixture fixture() {
        SlaRuntimeService runtime = mock(SlaRuntimeService.class);
        SlaPendingSignalService pending = mock(SlaPendingSignalService.class);
        when(pending.recordCompletion(any(), any(), any(), any(), any(),
                any(), any(), any())).thenReturn("dedupe-task-1");
        when(pending.claimFastPath("dedupe-task-1")).thenReturn(
                new SlaPendingSignalService.Claim(
                        SlaPendingSignalService.ClaimStatus.CLAIMED,
                        "dedupe-task-1",
                        Instant.parse("2026-12-24T03:02:00Z")));
        SlaBpmnEventListener listener = new SlaBpmnEventListener(
                mock(ProcessEngineConfigurationImpl.class),
                mock(RepositoryService.class), runtime, pending);
        return new Fixture(listener, runtime, pending);
    }

    private FlowableEntityEvent taskCompletedEvent() {
        DelegateTask task = mock(DelegateTask.class);
        when(task.getId()).thenReturn("task-1");
        when(task.getTenantId()).thenReturn("tenant-1");
        when(task.getAssignee()).thenReturn("alice");
        FlowableEntityEvent event = mock(FlowableEntityEvent.class);
        when(event.getType()).thenReturn(FlowableEngineEventType.TASK_COMPLETED);
        when(event.getEntity()).thenReturn(task);
        return event;
    }

    private void fireAfterCommit() {
        for (TransactionSynchronization sync
                : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        // Fast path runs on the AfterCommit executor; give it a
        // bounded window so positive and negative verifies below
        // observe the settled outcome, not the queue.
        try {
            Thread.sleep(400);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void recordsIntentInEngineTransactionThenMarksDoneAfterCommit() {
        Fixture fixture = fixture();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        fixture.listener().onEvent(taskCompletedEvent());

        // Intent recorded synchronously; execution deferred.
        verify(fixture.pending()).recordCompletion(eq("tenant-1"),
                eq(ScopeTypes.TASK), eq("task-1"), eq("alice"),
                eq(null), eq(null), eq(null), eq(null));
        verify(fixture.runtime(), never()).onScopeCompleted(any(), any(),
                any(), any(), any(), any(), any());

        fireAfterCommit();

        InOrder order = inOrder(fixture.runtime(), fixture.pending());
        order.verify(fixture.pending()).claimFastPath("dedupe-task-1");
        order.verify(fixture.runtime()).onScopeCompleted(ScopeTypes.TASK,
                "task-1", "alice", null, null, null, null);
        order.verify(fixture.pending()).markDoneClaimed(any(
                SlaPendingSignalService.Claim.class));
    }

    @Test
    void fastPathFailureLeavesSignalPendingForSweeper() {
        Fixture fixture = fixture();
        doThrow(new IllegalStateException("ml exit wedged"))
                .when(fixture.runtime()).onScopeCompleted(any(), any(),
                        any(), any(), any(), any(), any());
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        fixture.listener().onEvent(taskCompletedEvent());
        fireAfterCommit();

        verify(fixture.pending(), never()).markDoneClaimed(any());
        verify(fixture.pending()).releaseClaim(any(
                SlaPendingSignalService.Claim.class));
    }

    @Test
    void lostClaimStandsDownForSweeperOwner() {
        Fixture fixture = fixture();
        when(fixture.pending().claimFastPath("dedupe-task-1"))
                .thenReturn(new SlaPendingSignalService.Claim(
                        SlaPendingSignalService.ClaimStatus
                                .CLAIMED_BY_OTHER,
                        "dedupe-task-1", null));
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        fixture.listener().onEvent(taskCompletedEvent());
        fireAfterCommit();

        verify(fixture.runtime(), never()).onScopeCompleted(any(), any(),
                any(), any(), any(), any(), any());
        verify(fixture.pending(), never()).markDoneClaimed(any());
    }

    @Test
    void rollbackDropsFastPathAndIntentWithTransaction() {
        Fixture fixture = fixture();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        fixture.listener().onEvent(taskCompletedEvent());
        // Rollback: synchronizations dropped without afterCommit;
        // the intent row, written in the same transaction, rolls
        // back with it (structural — no separate delete exists).
        TransactionSynchronizationManager.clearSynchronization();

        verify(fixture.runtime(), never()).onScopeCompleted(any(), any(),
                any(), any(), any(), any(), any());
        verify(fixture.pending(), never()).markDoneClaimed(any());
        verify(fixture.pending(), never()).claimFastPath(any());
    }
}
