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
}
