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
 */
final class AfterCommit {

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
                            action.run();
                        }
                    });
        } else {
            action.run();
        }
    }
}
