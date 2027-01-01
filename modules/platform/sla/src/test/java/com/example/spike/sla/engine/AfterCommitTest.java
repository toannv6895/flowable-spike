package com.example.spike.sla.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runtime-1: an SLA completion must only be recorded when the
 * engine transaction commits; a rolled-back completion (gateway
 * condition missing, task still open) records nothing, however
 * many times it is retried (sổ tay §7.2).
 */
class AfterCommitTest {

    @AfterEach
    void clearTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void runsImmediatelyWithoutTransaction() {
        AtomicInteger runs = new AtomicInteger();
        AfterCommit.run(runs::incrementAndGet);
        assertThat(runs).hasValue(1);
    }

    @Test
    void retriesTransientDeadlockThenSucceeds() {
        AtomicInteger runs = new AtomicInteger();
        AfterCommit.run(() -> {
            if (runs.incrementAndGet() < 3) {
                throw new IllegalStateException(
                        "Deadlock detected. The current transaction "
                                + "was rolled back");
            }
        });
        assertThat(runs).hasValue(3);
    }

    @Test
    void defersUntilCommitAndSkipsRollback() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        AfterCommit.run(runs::incrementAndGet);
        assertThat(runs).hasValue(0);
        // Rollback: synchronizations are dropped without afterCommit.
        TransactionSynchronizationManager.clearSynchronization();
        assertThat(runs).hasValue(0);

        TransactionSynchronizationManager.initSynchronization();
        AfterCommit.run(runs::incrementAndGet);
        for (TransactionSynchronization sync
                : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        // After-commit work runs on a bounded executor, not inline
        // in afterCommit (prod-blocker 2026-12-23: inline
        // REQUIRES_NEW there held a second pool connection next to
        // the committed caller connection).
        long deadline = System.currentTimeMillis() + 5000;
        while (runs.get() == 0
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(runs).hasValue(1);
    }

    @Test
    void executorNeverRunsInlineOnCallerThread() throws Exception {
        // ADR-0004: a bounded queue with CallerRuns runs the
        // REQUIRES_NEW completion inline in afterCommit once
        // sustained concurrency fills it, waiting for a second
        // pool connection while the caller connection is held.
        var field = AfterCommit.class.getDeclaredField("EXECUTOR");
        field.setAccessible(true);
        var executor = (java.util.concurrent.ThreadPoolExecutor)
                field.get(null);
        // L74 superseded the unbounded queue with a large bounded
        // one (drop+metric on overflow, sweeper recovers); the
        // invariant that matters is never-inline, asserted below.
        assertThat(executor.getQueue().remainingCapacity())
                .isLessThanOrEqualTo(
                        com.example.spike.kernel.concurrent
                                .BoundedExecutors.AFTER_COMMIT_CAPACITY);
        assertThat(executor.getRejectedExecutionHandler())
                .isNotInstanceOf(java.util.concurrent
                        .ThreadPoolExecutor.CallerRunsPolicy.class);
    }
}
