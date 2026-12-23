package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignPackageRepository
        extends JpaRepository<DesignPackageEntity, Long> {
    List<DesignPackageEntity>
            findByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                    String tenantId, String workspaceKey, String appKey);

    Optional<DesignPackageEntity>
            findFirstByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                    String tenantId, String workspaceKey, String appKey);

    Optional<DesignPackageEntity>
            findByTenantIdAndWorkspaceKeyAndAppKeyAndVersion(
                    String tenantId, String workspaceKey, String appKey, int version);
}
