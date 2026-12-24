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
 * The queue is unbounded and submission never runs inline
 * (ADR-0004): a bounded queue with CallerRuns reintroduces
 * exactly the inline second-connection wait once sustained
 * concurrency fills it, because the executor threads are
 * themselves starved of pool connections by the request
 * threads holding theirs in afterCommit.
 */
final class AfterCommit {

    // Single-threaded on purpose: TASK and PROCESS completions
    // of one process close multilevel clock rows in opposite
    // lock order and deadlock each other when run concurrently
    // (measured 2026-12-24, retry alone did not converge).
    // Completions are short transactions; the queue absorbs
    // bursts; the queue is unbounded so afterCommit submission
    // never blocks or runs inline holding the caller connection
    // (ADR-0004). Cross-node contention still falls to retry +
    // sweeper.
    private static final java.util.concurrent.ThreadPoolExecutor EXECUTOR =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 60,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(),
                    runnable -> {
                        Thread thread = new Thread(runnable,
                                "sla-after-commit");
                        thread.setDaemon(true);
                        return thread;
                    });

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

    private static final System.Logger LOG =
            System.getLogger(AfterCommit.class.getName());

    static void run(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager
                        .isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            EXECUTOR.execute(() -> runWithRetry(action));
                        }
                    });
        } else {
            runWithRetry(action);
        }
    }

    /**
     * TASK and PROCESS completions of one process land on the
     * executor concurrently and can deadlock on the multilevel
     * clock rows (measured 2026-12-24: PROCESS clock stayed
     * RUNNING until the pending-signal sweeper replay ~60s
     * later). The completion handler is idempotent per half, so
     * a transient lock/deadlock failure retries with backoff on
     * the fast path; anything else, or exhausting the retries,
     * propagates and the pending signal stays for the sweeper.
     */
    static void runWithRetry(Runnable action) {
        long[] backoffMillis = {50, 150, 450};
        for (int attempt = 0; ; attempt++) {
            try {
                action.run();
                return;
            } catch (RuntimeException e) {
                if (attempt >= backoffMillis.length
                        || !isTransientLockFailure(e)) {
                    throw e;
                }
                LOG.log(System.Logger.Level.WARNING,
                        "SLA after-commit completion hit a transient "
                                + "lock failure, retrying: {0}",
                        e.getMessage());
                try {
                    Thread.sleep(backoffMillis[attempt]);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static boolean isTransientLockFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null;
                cause = cause.getCause()) {
            String type = cause.getClass().getSimpleName();
            String message = cause.getMessage() == null ? ""
                    : cause.getMessage().toLowerCase(
                            java.util.Locale.ROOT);
            if (type.contains("Deadlock")
                    || type.contains("CannotAcquireLock")
                    || type.contains("LockTimeout")
                    || type.contains("PessimisticLock")
                    || message.contains("deadlock")
                    || message.contains("lock timeout")
                    || message.contains("timeout trying to lock")) {
                return true;
            }
        }
        return false;
    }
}
