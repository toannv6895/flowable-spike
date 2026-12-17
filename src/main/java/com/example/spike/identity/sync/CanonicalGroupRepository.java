package com.example.spike.identity.sync;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CanonicalGroupRepository
        extends JpaRepository<CanonicalGroup, Long> {
    Optional<CanonicalGroup> findByTenantIdAndKindAndGroupKey(
            String tenantId, String kind, String groupKey);
    List<CanonicalGroup> findByTenantIdAndSource(String tenantId, String source);
    List<CanonicalGroup> findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(
            String tenantId);
    long countByTenantIdAndKindAndActiveTrue(String tenantId, String kind);
}
