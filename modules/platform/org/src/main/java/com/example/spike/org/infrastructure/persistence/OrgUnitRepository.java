package com.example.spike.org.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OrgUnitRepository extends JpaRepository<OrgUnit, Long> {
    List<OrgUnit> findByTenantIdOrderBySortOrderAscNameAsc(String tenantId);
    Optional<OrgUnit> findByTenantIdAndCode(String tenantId, String code);
    Optional<OrgUnit> findByTenantIdAndId(String tenantId, Long id);
    List<OrgUnit> findByTenantIdAndParentId(String tenantId, Long parentId);
    boolean existsByTenantIdAndParentId(String tenantId, Long parentId);
}
