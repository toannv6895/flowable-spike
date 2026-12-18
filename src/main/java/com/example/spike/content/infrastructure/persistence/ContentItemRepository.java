package com.example.spike.content.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ContentItemRepository extends JpaRepository<ContentItemEntity, String> {

    Optional<ContentItemEntity> findByIdAndTenantId(String id, String tenantId);

    List<ContentItemEntity> findByTenantId(String tenantId);

    List<ContentItemEntity> findByTenantIdAndParentFolderId(String tenantId,
                                                             String parentFolderId);

    List<ContentItemEntity> findByTenantIdAndVersionParentIdOrderByVersionDesc(
            String tenantId, String versionParentId);

    List<ContentItemEntity> findByTenantIdAndScopeTypeAndScopeIdAndSpecialTrue(
            String tenantId, String scopeType, String scopeId);

    List<ContentItemEntity> findByTenantIdAndTaskId(String tenantId, String taskId);

    List<ContentItemEntity> findByTenantIdAndOriginOrderByCreatedAtDescIdDesc(
            String tenantId, String origin);

    Optional<ContentItemEntity> findByTenantIdAndLegacyId(String tenantId, String legacyId);

    boolean existsByTenantIdAndLegacyId(String tenantId, String legacyId);

    long countByTenantIdAndDefinitionIdIn(String tenantId,
                                          Collection<String> definitionIds);
}
