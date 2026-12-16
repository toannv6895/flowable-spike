package com.example.spike.sla.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SlaAuditRepository extends JpaRepository<SlaAuditEntity, Long> {
    List<SlaAuditEntity> findBySlaInstanceIdOrderByIdAsc(Long slaInstanceId);

    List<SlaAuditEntity> findByTenantIdOrderByIdDesc(String tenantId);

    List<SlaAuditEntity> findByTenantIdAndEventTypeInOrderByIdDesc(String tenantId,
                                                                    List<String> eventTypes);
}
