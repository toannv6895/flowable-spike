package com.example.spike.history.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HousekeepingRunRepository
        extends JpaRepository<HousekeepingRunEntity, String> {
    List<HousekeepingRunEntity> findByTenantIdOrderByStartedAtDesc(
            String tenantId, Pageable pageable);

    Optional<HousekeepingRunEntity> findByTenantIdAndId(String tenantId,
                                                        String id);

    boolean existsByTenantIdAndStatus(String tenantId, String status);

    long countByTenantId(String tenantId);

    List<HousekeepingRunEntity>
            findByTenantIdAndStatusOrderByStartedAtDesc(
                    String tenantId, String status, Pageable pageable);

    long countByTenantIdAndStatus(String tenantId, String status);

    List<HousekeepingRunEntity>
            findByTenantIdAndScopeTypeOrderByStartedAtDesc(
                    String tenantId, String scopeType, Pageable pageable);

    long countByTenantIdAndScopeType(String tenantId, String scopeType);

    List<HousekeepingRunEntity>
            findByTenantIdAndStatusAndScopeTypeOrderByStartedAtDesc(
                    String tenantId, String status, String scopeType,
                    Pageable pageable);

    long countByTenantIdAndStatusAndScopeType(String tenantId,
                                              String status,
                                              String scopeType);
}
