package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Prod-blocker 2026-12-23: success-path audit written REQUIRES_NEW
 * inside the engine/SLA transaction held a second pool connection
 * next to the caller's and self-deadlocked the pool once concurrency
 * reached the pool size (10 concurrent starts, pool 10, 100% 30 s
 * timeouts; thread dump: every request waiting in Hikari
 * getConnection under SlaAuditWriter.mirror). Deferring the write to
 * afterCommit did not fix it either, because the committed caller
 * connection returns to the pool only after the afterCommit
 * synchronizations run (measured: notification trigger waiting in
 * afterCommit, PostgreSQL showing all 10 connections idle).
 *
 * <p>Success/allow writes therefore join the caller transaction
 * (same connection, atomic). Failure/denied writes stay immediate
 * REQUIRES_NEW so they survive the caller's rollback. Without a
 * caller transaction, or inside a read-only one, writes use their
 * own transaction. The join decision itself is what this unit test
 * pins; the connection behaviour is measured against PostgreSQL.
 */
class UnifiedAuditJoinTest {

    private UnifiedAuditRepository repository;
    private UnifiedAuditService audit;

    @BeforeEach
    void setUp() {
        repository = mock(UnifiedAuditRepository.class);
        when(repository.save(any(UnifiedAuditEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        QuickwitProperties quickwit = new QuickwitProperties();
        quickwit.setCaptureEnabled(false);
        audit = new UnifiedAuditService(repository,
                mock(AuditOutboxRepository.class), quickwit,
                mock(AuditEventDocument.class));
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager
                .setActualTransactionActive(false);
        TransactionSynchronizationManager
                .setCurrentTransactionReadOnly(false);
    }

    private AuditTrail.AuditEvent event(String outcome) {
        return AuditTrail.AuditEvent.user("default",
                AuditDefaults.CONFIG, "test.action", "olivia",
                "thing", "1", outcome, "detail");
    }

    @Test
    void joinableOutcomesAreSuccessAndAllowOnly() {
        assertThat(UnifiedAuditService.joinable("SUCCESS")).isTrue();
        assertThat(UnifiedAuditService.joinable("allow")).isTrue();
        assertThat(UnifiedAuditService.joinable("OK")).isTrue();
        assertThat(UnifiedAuditService.joinable("FAILURE")).isFalse();
        assertThat(UnifiedAuditService.joinable("DENY")).isFalse();
        assertThat(UnifiedAuditService.joinable("DENIED")).isFalse();
        assertThat(UnifiedAuditService.joinable(null)).isFalse();
    }

    @Test
    void callerTransactionWritableNeedsActiveWritableTransaction() {
        assertThat(UnifiedAuditService.callerTransactionWritable())
                .isFalse();
        TransactionSynchronizationManager
                .setActualTransactionActive(true);
        assertThat(UnifiedAuditService.callerTransactionWritable())
                .isTrue();
        TransactionSynchronizationManager
                .setCurrentTransactionReadOnly(true);
        assertThat(UnifiedAuditService.callerTransactionWritable())
                .isFalse();
    }

    @Test
    void successInsideCallerTransactionWritesInThatTransaction() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);
        audit.record(event(AuditDefaults.SUCCESS));
        verify(repository, times(1)).save(any());
    }

    @Test
    void failureInsideCallerTransactionStillWritesImmediately() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);
        audit.record(event(AuditDefaults.FAILURE));
        verify(repository, times(1)).save(any());
    }

    @Test
    void scopedInsideCallerTransactionWritesInThatTransaction() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId("default").scopeType("bpmn")
                .scopeId("instance-1").type("process")
                .subType("created").creatorId("olivia"));
        verify(repository, times(1)).save(any());
    }

    @Test
    void recordInCallerTransactionWritesWhateverTheOutcome() {
        TransactionSynchronizationManager
                .setActualTransactionActive(true);
        audit.recordInCallerTransaction(event(AuditDefaults.DENY));
        verify(repository, times(1)).save(any());
    }
}
