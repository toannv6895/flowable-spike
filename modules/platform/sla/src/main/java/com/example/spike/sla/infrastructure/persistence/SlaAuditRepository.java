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

    /** DB-capped variant for recent-breach reads (AG-3). */
    List<SlaAuditEntity> findByTenantIdAndEventTypeInOrderByIdDesc(
            String tenantId, List<String> eventTypes, Pageable pageable);

    /** Batch suspend/resume intervals for percentile math (F-11). */
    List<SlaAuditEntity>
            findByTenantIdAndSlaInstanceIdInAndEventTypeInOrderByIdAsc(
                    String tenantId, List<Long> slaInstanceIds,
                    List<String> eventTypes);
}
