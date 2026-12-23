package com.example.spike.dataobject.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DataObjectInstanceRepository extends JpaRepository<DataObjectInstanceEntity, Long> {
    List<DataObjectInstanceEntity> findByTenantIdAndDefinitionKeyOrderByIdAsc(String tenantId, String definitionKey);
    Optional<DataObjectInstanceEntity> findByTenantIdAndDefinitionKeyAndExternalId(String tenantId, String definitionKey, String externalId);
    Optional<DataObjectInstanceEntity> findByTenantIdAndId(String tenantId, Long id);
}
