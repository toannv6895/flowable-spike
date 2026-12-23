package com.example.spike.content.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TemplateDefinitionRepository
        extends JpaRepository<TemplateDefinitionEntity, String> {

    List<TemplateDefinitionEntity> findByTenantIdOrderByNameAsc(String tenantId);

    List<TemplateDefinitionEntity>
            findByTenantIdAndTemplateKeyOrderByVersionDesc(
                    String tenantId, String templateKey);

    boolean existsByTenantIdAndTemplateKey(String tenantId, String templateKey);
}
