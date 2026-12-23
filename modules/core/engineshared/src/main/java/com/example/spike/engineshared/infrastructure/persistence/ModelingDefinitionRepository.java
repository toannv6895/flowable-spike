package com.example.spike.engineshared.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ModelingDefinitionRepository extends JpaRepository<ModelingDefinitionEntity, Long> {

    Optional<ModelingDefinitionEntity> findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
            String tenantId, String modelType, String definitionKey);

    Optional<ModelingDefinitionEntity> findFirstByModelTypeAndDefinitionKeyOrderByVersionDesc(
            String modelType, String definitionKey);

    List<ModelingDefinitionEntity> findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(
            String tenantId);

    List<ModelingDefinitionEntity> findByTenantIdAndModelTypeOrderByDefinitionKeyAscVersionDesc(
            String tenantId, String modelType);

    List<ModelingDefinitionEntity> findByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
            String tenantId, String modelType, String definitionKey);

    Optional<ModelingDefinitionEntity> findByTenantIdAndModelTypeAndDefinitionKeyAndVersion(
            String tenantId, String modelType, String definitionKey, int version);
}
