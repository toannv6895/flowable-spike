package com.example.spike.sla.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SlaInstanceRepository extends JpaRepository<SlaInstanceEntity, Long> {
    Optional<SlaInstanceEntity> findFirstByTaskIdOrderByIdDesc(String taskId);

    Optional<SlaInstanceEntity> findFirstByScopeTypeAndScopeIdOrderByIdDesc(String scopeType, String scopeId);

    List<SlaInstanceEntity> findByTenantIdOrderByIdDesc(String tenantId);

    List<SlaInstanceEntity> findByTenantIdAndStateOrderByIdDesc(String tenantId, String state);

    List<SlaInstanceEntity> findByTenantIdAndScopeIdOrderByIdDesc(String tenantId, String scopeId);

    List<SlaInstanceEntity> findByTaskIdInOrderByIdDesc(List<String> taskIds);
}
