package com.example.spike.serviceregistry.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExecutionLogRepository extends JpaRepository<ExecutionLogEntity, Long> {
    List<ExecutionLogEntity> findTop100ByTenantIdOrderByCreatedAtDesc(String tenantId);

    long countByTenantIdAndStatus(String tenantId, String status);
}
