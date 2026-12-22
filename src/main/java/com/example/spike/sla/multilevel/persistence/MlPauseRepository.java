package com.example.spike.sla.multilevel.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MlPauseRepository extends JpaRepository<MlPauseEntity, Long> {
    List<MlPauseEntity> findByTenantIdAndClockIdOrderByIdAsc(String tenantId, Long clockId);

    List<MlPauseEntity> findByTenantIdAndClockIdInOrderByIdAsc(
            String tenantId, Collection<Long> clockIds);

    Optional<MlPauseEntity> findFirstByTenantIdAndClockIdAndEndedAtIsNullOrderByIdDesc(
            String tenantId, Long clockId);

    List<MlPauseEntity> findByTenantIdAndPropagatedFromClockIdAndEndedAtIsNullOrderByIdAsc(
            String tenantId, Long propagatedFromClockId);
}
