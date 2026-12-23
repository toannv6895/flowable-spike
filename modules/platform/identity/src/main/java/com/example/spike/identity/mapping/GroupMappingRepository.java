package com.example.spike.identity.mapping;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GroupMappingRepository extends JpaRepository<GroupMapping, Long> {
    Optional<GroupMapping> findByTenantIdAndSourceAndExternalId(
            String tenantId, String source, String externalId);
    List<GroupMapping> findBySourceAndExternalId(String source, String externalId);
    List<GroupMapping> findByTenantIdOrderBySourceAscGroupKeyAsc(String tenantId);
    List<GroupMapping> findByTenantIdAndSource(String tenantId, String source);
}
