package com.example.spike.dataobject.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReferenceLinkRepository extends JpaRepository<ReferenceLinkEntity, Long> {
    List<ReferenceLinkEntity> findByTenantIdAndInstanceIdOrderByIdAsc(String tenantId, Long instanceId);
    void deleteByTenantIdAndInstanceId(String tenantId, Long instanceId);
}
