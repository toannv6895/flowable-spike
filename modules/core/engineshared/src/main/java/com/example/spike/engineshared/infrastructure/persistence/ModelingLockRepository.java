package com.example.spike.engineshared.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ModelingLockRepository extends JpaRepository<ModelingLockEntity, Long> {

    Optional<ModelingLockEntity> findByTenantIdAndModelTypeAndDefinitionKey(
            String tenantId, String modelType, String definitionKey);
}
