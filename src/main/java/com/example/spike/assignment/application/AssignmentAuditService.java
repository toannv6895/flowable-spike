package com.example.spike.assignment.application;

import java.math.BigDecimal;
import java.util.List;

import com.example.spike.assignment.domain.AssignmentDefaults;
import com.example.spike.assignment.infrastructure.persistence.AssignmentAuditEntity;
import com.example.spike.assignment.infrastructure.persistence.AssignmentAuditRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes assignment/authority audit rows in their own transaction, so a
 * denied authority check (which then throws and rolls back the caller's
 * transaction) still leaves its snapshot behind.
 */
@Service
public class AssignmentAuditService {

    private final AssignmentAuditRepository repository;

    public AssignmentAuditService(AssignmentAuditRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordResolve(String tenant, String actor, String targetJson,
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
        return repository.save(row).getId();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordAuthorityCheck(String tenant, String taskId, String completer,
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
        return repository.save(row).getId();
    }

    private String join(List<String> values) {
        return values == null || values.isEmpty() ? null : String.join(",", values);
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }
}
