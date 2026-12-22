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
    void defersUntilCommitAndSkipsRollback() {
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
        assertThat(runs).hasValue(1);
    }
}
