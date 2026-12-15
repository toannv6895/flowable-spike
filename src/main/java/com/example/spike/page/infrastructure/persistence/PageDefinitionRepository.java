package com.example.spike.page.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PageDefinitionRepository extends JpaRepository<PageDefinitionEntity, Long> {
    Optional<PageDefinitionEntity> findFirstByTenantIdAndPageKeyOrderByVersionDesc(String tenantId,
                                                                                    String pageKey);

    Optional<PageDefinitionEntity> findByTenantIdAndPageKeyAndVersion(String tenantId, String pageKey,
                                                                       int version);

    List<PageDefinitionEntity> findByTenantIdOrderByPageKeyAscVersionDesc(String tenantId);

    List<PageDefinitionEntity> findByTenantIdAndPageKeyOrderByVersionDesc(String tenantId, String pageKey);

    void deleteByTenantIdAndPageKey(String tenantId, String pageKey);
}
