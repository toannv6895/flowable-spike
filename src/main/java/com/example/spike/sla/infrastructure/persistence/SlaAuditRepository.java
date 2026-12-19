package com.example.spike.sla.infrastructure.persistence;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SlaAuditRepository extends JpaRepository<SlaAuditEntity, Long> {
    List<SlaAuditEntity> findBySlaInstanceIdOrderByIdAsc(Long slaInstanceId);

    /** Backfill paging: rows after the cursor, oldest first. */
    List<SlaAuditEntity> findByTenantIdAndIdGreaterThanOrderByIdAsc(
            String tenantId, Long afterId, Pageable pageable);

    List<SlaAuditEntity> findByTenantIdOrderByIdDesc(String tenantId);

    List<SlaAuditEntity> findByTenantIdAndEventTypeInOrderByIdDesc(String tenantId,
                                                                    List<String> eventTypes);
}
