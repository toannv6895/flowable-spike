package com.example.spike.search.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Variable-extractor model versions (B2, created by BE-A ahead of
 * B1 — BE-B must not duplicate; see entity javadoc).
 */
public interface VariableExtractorDefinitionRepository
        extends JpaRepository<VariableExtractorDefinitionEntity,
                String> {

    List<VariableExtractorDefinitionEntity>
            findByTenantIdOrderByNameAsc(String tenantId);

    List<VariableExtractorDefinitionEntity>
            findByTenantIdAndExtractorKeyOrderByVersionDesc(
                    String tenantId, String extractorKey);
}
