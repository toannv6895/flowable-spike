package com.example.spike.sla.multilevel.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MlEventRepository extends JpaRepository<MlEventEntity, Long> {
    List<MlEventEntity> findByTenantIdAndClockIdOrderByIdAsc(String tenantId, Long clockId);

    Optional<MlEventEntity> findFirstByTenantIdAndClockIdOrderByOccurredAtDescIdDesc(
            String tenantId, Long clockId);
}
