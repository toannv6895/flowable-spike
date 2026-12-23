package com.example.spike.serviceregistry.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceDefinitionRepository extends JpaRepository<ServiceDefinitionEntity, Long> {
    Optional<ServiceDefinitionEntity> findFirstByTenantIdAndServiceKeyOrderByVersionDesc(String tenantId, String serviceKey);

    Optional<ServiceDefinitionEntity> findByTenantIdAndServiceKeyAndVersion(String tenantId, String serviceKey, int version);

    List<ServiceDefinitionEntity> findByTenantIdOrderByServiceKeyAscVersionDesc(String tenantId);

    void deleteByTenantIdAndServiceKey(String tenantId, String serviceKey);
}
