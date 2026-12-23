package com.example.spike.content.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ContentDefinitionRepository
        extends JpaRepository<ContentDefinitionEntity, String> {

    List<ContentDefinitionEntity> findByTenantIdOrderByNameAsc(String tenantId);

    Optional<ContentDefinitionEntity> findByIdAndTenantId(String id, String tenantId);

    boolean existsByTenantIdAndDefinitionKey(String tenantId, String definitionKey);

    List<ContentDefinitionEntity> findByTenantIdAndDefinitionKeyOrderByVersionDesc(
            String tenantId, String definitionKey);
}
