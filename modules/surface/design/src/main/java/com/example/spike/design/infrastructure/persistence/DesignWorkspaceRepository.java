package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignWorkspaceRepository extends JpaRepository<DesignWorkspaceEntity, Long> {
    List<DesignWorkspaceEntity> findByTenantIdOrderByWorkspaceKeyAscVersionDesc(String tenantId);

    Optional<DesignWorkspaceEntity> findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(
            String tenantId, String workspaceKey);
}
