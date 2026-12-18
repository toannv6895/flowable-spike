package com.example.spike.search.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SearchVariableExtractorRepository
        extends JpaRepository<SearchVariableExtractorEntity, String> {

    List<SearchVariableExtractorEntity> findByTenantIdOrderByItemTypeAscDefinitionKeyAsc(
            String tenantId);

    Optional<SearchVariableExtractorEntity>
            findByTenantIdAndItemTypeAndDefinitionKey(
                    String tenantId, String itemType,
                    String definitionKey);
}
