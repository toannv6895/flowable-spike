package com.example.spike.page.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TablePreferenceRepository
        extends JpaRepository<TablePreferenceEntity, Long> {
    Optional<TablePreferenceEntity> findByTenantIdAndUserIdAndScopeKeyAndComponentId(
            String tenantId, String userId, String scopeKey, String componentId);
    Optional<TablePreferenceEntity> findByTenantIdAndUserId(
            String tenantId, String userId);
}
