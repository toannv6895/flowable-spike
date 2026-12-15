package com.example.spike.dataobject.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DataObjectDefinitionRepository extends JpaRepository<DataObjectDefinitionEntity, Long> {
    Optional<DataObjectDefinitionEntity> findFirstByTenantIdAndDefinitionKeyOrderByVersionDesc(String tenantId, String definitionKey);
    List<DataObjectDefinitionEntity> findByTenantId(String tenantId);
    void deleteByTenantIdAndDefinitionKey(String tenantId, String definitionKey);
}
