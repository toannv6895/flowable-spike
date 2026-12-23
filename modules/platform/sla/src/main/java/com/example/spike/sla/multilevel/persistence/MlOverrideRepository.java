package com.example.spike.sla.multilevel.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MlOverrideRepository extends JpaRepository<MlOverrideEntity, Long> {
    Optional<MlOverrideEntity> findByIdAndTenantId(Long id, String tenantId);

    List<MlOverrideEntity> findByTenantIdAndClockIdOrderByIdAsc(String tenantId, Long clockId);

    /** One-pending-per-clock service check (F-5-12). */
    boolean existsByTenantIdAndClockIdAndState(String tenantId, Long clockId,
                                               String state);

    /** Batch pending-override load for clock lists (AG-3, no N+1). */
    List<MlOverrideEntity> findByTenantIdAndClockIdInAndStateOrderByIdAsc(
            String tenantId, Collection<Long> clockIds, String state);
}
