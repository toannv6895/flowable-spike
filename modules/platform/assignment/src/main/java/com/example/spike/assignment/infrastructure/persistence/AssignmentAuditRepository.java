package com.example.spike.assignment.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AssignmentAuditRepository
        extends JpaRepository<AssignmentAuditEntity, Long> {
    List<AssignmentAuditEntity> findByTenantIdAndKindOrderByIdDesc(
            String tenantId, String kind);

    List<AssignmentAuditEntity> findByTenantIdAndTaskIdOrderByIdDesc(
            String tenantId, String taskId);
}
