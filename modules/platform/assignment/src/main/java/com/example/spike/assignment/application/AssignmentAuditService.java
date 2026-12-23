package com.example.spike.assignment.application;

import java.math.BigDecimal;
import java.util.List;

import com.example.spike.assignment.domain.AssignmentDefaults;
import com.example.spike.assignment.infrastructure.persistence.AssignmentAuditEntity;
import com.example.spike.assignment.infrastructure.persistence.AssignmentAuditRepository;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.example.spike.audit.api.AuditTrail;

/**
 * Writes assignment/authority audit rows in their own transaction, so a
 * denied authority check (which then throws and rolls back the caller's
 * transaction) still leaves its snapshot behind.
 *
 * <p>Success-path rows (a resolve, an allowed authority check) join
 * the caller transaction instead of opening a second one inline:
 * inline REQUIRES_NEW held a second pool connection next to the
 * caller's (engine transaction during task creation) and
 * self-deadlocked the pool at pool-size concurrency (prod-blocker
 * 2026-12-23); deferring to afterCommit did not help, because the
 * committed caller connection returns to the pool only after the
 * afterCommit synchronizations run. A denied authority check still
 * writes immediately, in its own transaction, before the caller
 * rolls back.
 */
@Service
public class AssignmentAuditService {

    private final AssignmentAuditRepository repository;
    private final AuditTrail unifiedAudit;
    private final ObjectProvider<AssignmentAuditService> self;

    @Autowired
    public AssignmentAuditService(AssignmentAuditRepository repository,
                                  AuditTrail unifiedAudit,
                                  ObjectProvider<AssignmentAuditService> self) {
        this.repository = repository;
        this.unifiedAudit = unifiedAudit;
        this.self = self;
    }

    /** Unit-test constructor: no proxy, writes run inline. */
    public AssignmentAuditService(AssignmentAuditRepository repository,
                                  AuditTrail unifiedAudit) {
        this(repository, unifiedAudit, null);
    }

    public Long recordResolve(String tenant, String actor, String targetJson,
                              String assignee, List<String> candidateUsers,
                              List<String> candidateGroups, List<String> warnings,
                              boolean empty) {
        return callerTransactionWritable()
                ? self().recordResolveJoined(tenant, actor, targetJson,
                        assignee, candidateUsers, candidateGroups,
                        warnings, empty)
                : self().recordResolveNow(tenant, actor, targetJson,
                        assignee, candidateUsers, candidateGroups,
                        warnings, empty);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public Long recordResolveJoined(String tenant, String actor,
                                    String targetJson, String assignee,
                                    List<String> candidateUsers,
                                    List<String> candidateGroups,
                                    List<String> warnings, boolean empty) {
        return writeResolve(tenant, actor, targetJson, assignee,
                candidateUsers, candidateGroups, warnings, empty);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordResolveNow(String tenant, String actor,
                                 String targetJson, String assignee,
                                 List<String> candidateUsers,
                                 List<String> candidateGroups,
                                 List<String> warnings, boolean empty) {
        return writeResolve(tenant, actor, targetJson, assignee,
                candidateUsers, candidateGroups, warnings, empty);
    }

    private Long writeResolve(String tenant, String actor, String targetJson,
                              String assignee, List<String> candidateUsers,
                              List<String> candidateGroups, List<String> warnings,
                              boolean empty) {
        AssignmentAuditEntity row = new AssignmentAuditEntity();
        row.setTenantId(AssignmentDefaults.normalizeTenant(tenant));
        row.setKind(AssignmentDefaults.AUDIT_RESOLVE);
        row.setActor(actor);
        row.setTargetJson(truncate(targetJson, 4000));
        row.setAssignee(assignee);
        row.setCandidateUsers(join(candidateUsers));
        row.setCandidateGroups(join(candidateGroups));
        row.setWarnings(truncate(join(warnings), 2000));
        row.setEmptyResult(empty);
        Long id = repository.save(row).getId();
        // Mirror joins this transaction (see AuditTrail): it must
        // commit/roll back with the silo row, empty-result FAILURE
        // outcome included, and must not open a second connection.
        unifiedAudit.recordInCallerTransaction(
                AuditTrail.AuditEvent.user(tenant, AuditDefaults.RESOLVE,
                        "assignment.resolve", actor, "assignmentTarget",
                        null,
                        empty ? AuditDefaults.FAILURE
                                : AuditDefaults.SUCCESS,
                        "assignee=" + assignee + " candidateGroups="
                                + join(candidateGroups)
                                + " empty=" + empty));
        return id;
    }

    public Long recordAuthorityCheck(String tenant, String taskId,
                                     String completer, String initiator,
                                     BigDecimal amount, BigDecimal limit,
                                     boolean allowed, String reason) {
        // Allowed checks join the caller transaction like other
        // success audit; a denied check writes immediately in its
        // own transaction so it survives the rollback the caller is
        // about to throw.
        if (allowed && callerTransactionWritable()) {
            return self().recordAuthorityCheckJoined(tenant, taskId,
                    completer, initiator, amount, limit, allowed,
                    reason);
        }
        return self().recordAuthorityCheckNow(tenant, taskId, completer,
                initiator, amount, limit, allowed, reason);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public Long recordAuthorityCheckJoined(String tenant, String taskId,
                                           String completer,
                                           String initiator,
                                           BigDecimal amount,
                                           BigDecimal limit,
                                           boolean allowed,
                                           String reason) {
        return writeAuthorityCheck(tenant, taskId, completer, initiator,
                amount, limit, allowed, reason);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordAuthorityCheckNow(String tenant, String taskId,
                                        String completer,
                                        String initiator,
                                        BigDecimal amount,
                                        BigDecimal limit,
                                        boolean allowed, String reason) {
        return writeAuthorityCheck(tenant, taskId, completer, initiator,
                amount, limit, allowed, reason);
    }

    private Long writeAuthorityCheck(String tenant, String taskId, String completer,
                                     String initiator, BigDecimal amount,
                                     BigDecimal limit, boolean allowed, String reason) {
        AssignmentAuditEntity row = new AssignmentAuditEntity();
        row.setTenantId(AssignmentDefaults.normalizeTenant(tenant));
        row.setKind(AssignmentDefaults.AUDIT_AUTHORITY_CHECK);
        row.setActor(completer);
        row.setTaskId(taskId);
        row.setCompleter(completer);
        row.setInitiator(initiator);
        row.setAmount(amount);
        row.setAuthorityLimit(limit);
        row.setAllowed(allowed);
        row.setEmptyResult(!allowed);
        row.setReason(truncate(reason, 2000));
        Long id = repository.save(row).getId();
        // Mirror joins this transaction (see AuditTrail), denied
        // checks included: this transaction is the REQUIRES_NEW one
        // that survives the caller's rollback.
        unifiedAudit.recordInCallerTransaction(
                AuditTrail.AuditEvent.user(tenant, AuditDefaults.AUTHORITY,
                        "authority.complete-check", completer, "task",
                        taskId,
                        allowed ? AuditDefaults.ALLOW
                                : AuditDefaults.DENY,
                        "initiator=" + initiator + " amount=" + amount
                                + " limit=" + limit + " " + reason));
        return id;
    }

    private AssignmentAuditService self() {
        return self == null ? this : self.getObject();
    }

    /** Same join contract as the unified audit. */
    static boolean callerTransactionWritable() {
        return TransactionSynchronizationManager
                .isActualTransactionActive()
                && !TransactionSynchronizationManager
                        .isCurrentTransactionReadOnly();
    }

    private String join(List<String> values) {
        return values == null || values.isEmpty() ? null : String.join(",", values);
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }
}
