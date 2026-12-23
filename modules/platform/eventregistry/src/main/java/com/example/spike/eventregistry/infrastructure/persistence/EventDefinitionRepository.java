package com.example.spike.eventregistry.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EventDefinitionRepository extends JpaRepository<EventDefinitionEntity, Long> {
    Optional<EventDefinitionEntity> findFirstByTenantIdAndEventKeyOrderByVersionDesc(String tenantId, String key);

    Optional<EventDefinitionEntity> findByTenantIdAndEventKeyAndVersion(String tenantId, String key, int version);

    List<EventDefinitionEntity> findByTenantIdOrderByEventKeyAscVersionDesc(String tenantId);

    List<EventDefinitionEntity> findByTenantIdAndEventKeyOrderByVersionDesc(String tenantId, String key);

    void deleteByTenantIdAndEventKey(String tenantId, String key);
}
