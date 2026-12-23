package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Prod-blocker integrator QA (2026-12-23): the audit join contract
 * against a real transaction manager, not mocks. Success-path audit
 * joins the caller transaction (commit keeps it, rollback drops it —
 * no phantom row); failure/denied audit writes REQUIRES_NEW and
 * survives the caller's rollback. This is the property that lets a
 * process start hold one pool connection instead of two without
 * losing failure audit.
 */
@SpringBootTest
class AuditJoinTransactionTest {

    @Autowired private AuditTrail audit;
    @Autowired private UnifiedAuditRepository repository;
    @Autowired private PlatformTransactionManager transactionManager;

    private AuditTrail.AuditEvent event(String action, String outcome) {
        return AuditTrail.AuditEvent.user("default",
                AuditDefaults.CONFIG, action, "olivia", "thing", "1",
                outcome, "integrator-qa");
    }

    private long countByAction(String action) {
        return repository.findAll().stream()
                .filter(row -> action.equals(row.getAction()))
                .count();
    }

    @Test
    void successAuditJoinsCallerTransactionCommitAndRollback() {
        String committed = "qa.join.commit." + System.nanoTime();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status ->
                        audit.record(event(committed,
                                AuditDefaults.SUCCESS)));
        assertThat(countByAction(committed)).isEqualTo(1);

        String rolledBack = "qa.join.rollback." + System.nanoTime();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    audit.record(event(rolledBack,
                            AuditDefaults.SUCCESS));
                    status.setRollbackOnly();
                });
        assertThat(countByAction(rolledBack)).isZero();
    }

    @Test
    void failureAuditSurvivesCallerRollback() {
        String failure = "qa.failure.rollback." + System.nanoTime();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    audit.record(event(failure,
                            AuditDefaults.FAILURE));
                    status.setRollbackOnly();
                });
        assertThat(countByAction(failure)).isEqualTo(1);

        String denied = "qa.denied.rollback." + System.nanoTime();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    audit.record(event(denied, AuditDefaults.DENY));
                    status.setRollbackOnly();
                });
        assertThat(countByAction(denied)).isEqualTo(1);
    }

    @Test
    void scopedAuditJoinsCallerTransaction() {
        String scopeId = "qa-scope-" + System.nanoTime();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    audit.recordScoped(AuditTrail.scopedBuilder()
                            .tenantId("default").scopeType("bpmn")
                            .scopeId(scopeId).type("process")
                            .subType("created").creatorId("olivia"));
                    status.setRollbackOnly();
                });
        assertThat(repository
                .existsByTenantIdAndScopeTypeAndScopeId("default",
                        "bpmn", scopeId)).isFalse();

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status ->
                        audit.recordScoped(AuditTrail.scopedBuilder()
                                .tenantId("default").scopeType("bpmn")
                                .scopeId(scopeId).type("process")
                                .subType("created")
                                .creatorId("olivia")));
        assertThat(repository
                .existsByTenantIdAndScopeTypeAndScopeId("default",
                        "bpmn", scopeId)).isTrue();
    }
}
