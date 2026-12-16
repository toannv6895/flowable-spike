package com.example.spike.eventregistry.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MappingDefinitionRepository extends JpaRepository<MappingDefinitionEntity, Long> {
    Optional<MappingDefinitionEntity> findFirstByTenantIdAndMappingKeyOrderByVersionDesc(String tenantId, String key);

    Optional<MappingDefinitionEntity> findByTenantIdAndMappingKeyAndVersion(String tenantId, String key, int version);

    List<MappingDefinitionEntity> findByTenantIdOrderByMappingKeyAscVersionDesc(String tenantId);

    List<MappingDefinitionEntity> findByTenantIdAndMappingKeyOrderByVersionDesc(String tenantId, String key);

    void deleteByTenantIdAndMappingKey(String tenantId, String key);
}
