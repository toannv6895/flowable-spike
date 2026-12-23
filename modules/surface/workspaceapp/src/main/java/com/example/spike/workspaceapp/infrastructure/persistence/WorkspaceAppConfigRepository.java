package com.example.spike.workspaceapp.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkspaceAppConfigRepository extends JpaRepository<WorkspaceAppConfigEntity, Long> {
    Optional<WorkspaceAppConfigEntity> findByTenantIdAndAppKey(String tenantId, String appKey);

    Optional<WorkspaceAppConfigEntity> findByTenantIdAndUrlSegment(String tenantId, String urlSegment);

    List<WorkspaceAppConfigEntity> findByTenantIdAndEnabledTrueOrderBySortOrderAscUrlSegmentAsc(
            String tenantId);

    void deleteByTenantIdAndAppKey(String tenantId, String appKey);
}
