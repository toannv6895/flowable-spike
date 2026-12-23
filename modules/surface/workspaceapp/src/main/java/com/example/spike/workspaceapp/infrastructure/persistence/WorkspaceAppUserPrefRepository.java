package com.example.spike.workspaceapp.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkspaceAppUserPrefRepository extends JpaRepository<WorkspaceAppUserPrefEntity, Long> {
    Optional<WorkspaceAppUserPrefEntity> findByTenantIdAndUserId(String tenantId, String userId);
}
