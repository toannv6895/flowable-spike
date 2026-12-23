package com.example.spike.sla.engine;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs a lifecycle side effect only once the engine transaction that
 * produced the event has committed. TASK_COMPLETED fires before the
 * rest of the completion (gateway conditions, form rules) is
 * evaluated; when that later step fails, the transaction rolls back
 * and the task stays open, so an SLA completion recorded eagerly
 * would claim a completion that never happened — and repeat on every
 * retry, because the unified audit write runs in its own transaction
 * and survives the rollback (sổ tay §7.2: a failed action has no
 * side effects). With no active transaction the action runs now.
 *
 * <p>The action runs on a bounded executor submitted from
 * afterCommit, not synchronously in afterCommit: the SLA completion
 * opens a REQUIRES_NEW transaction, and synchronous afterCommit held
 * a second pool connection next to the committed caller connection
 * (it returns to the pool only after the afterCommit
 * synchronizations run), self-deadlocking the pool at pool-size
 * concurrency on task/process completion (prod-blocker 2026-12-23,
 * same shape as the measured process-start deadlock). The clock
 * therefore closes shortly after the completing request returns.
 * CallerRuns is the backpressure last resort when the queue is
 * full, rather than silently dropping a clock closure.
 */
final class AfterCommit {

    private static final java.util.concurrent.ThreadPoolExecutor EXECUTOR =
            new java.util.concurrent.ThreadPoolExecutor(2, 4, 60,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(512),
                    runnable -> {
                        Thread thread = new Thread(runnable,
                                "sla-after-commit");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new java.util.concurrent.ThreadPoolExecutor
                            .CallerRunsPolicy());

    static {
        // Drain queued clock closures on graceful shutdown instead
        // of dropping them with the daemon threads.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            EXECUTOR.shutdown();
            try {
                EXECUTOR.awaitTermination(10,
                        java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "sla-after-commit-drain"));
    }

    private AfterCommit() {
    }

    static void run(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager
                        .isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            EXECUTOR.execute(action);
                        }
                    });
        } else {
            action.run();
        }
    }
}
