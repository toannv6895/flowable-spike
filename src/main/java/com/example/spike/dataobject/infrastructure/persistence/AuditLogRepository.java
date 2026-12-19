package com.example.spike.dataobject.infrastructure.persistence;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {
    List<AuditLogEntity> findTop100ByTenantIdOrderByIdDesc(String tenantId);

    /** Backfill paging: rows after the cursor, oldest first. */
    List<AuditLogEntity> findByTenantIdAndIdGreaterThanOrderByIdAsc(
            String tenantId, Long afterId, Pageable pageable);
}
