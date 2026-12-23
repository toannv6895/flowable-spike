package com.example.spike.sla.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SlaDefinitionRepository extends JpaRepository<SlaDefinitionEntity, Long> {
    Optional<SlaDefinitionEntity> findFirstByTenantIdAndSlaKeyOrderByVersionDesc(String tenantId, String slaKey);

    Optional<SlaDefinitionEntity> findByTenantIdAndSlaKeyAndVersion(String tenantId, String slaKey, int version);

    List<SlaDefinitionEntity> findByTenantIdOrderBySlaKeyAscVersionDesc(String tenantId);

    List<SlaDefinitionEntity> findByTenantIdAndSlaKeyOrderByVersionDesc(String tenantId, String slaKey);

    void deleteByTenantIdAndSlaKey(String tenantId, String slaKey);
}
