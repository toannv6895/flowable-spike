package com.example.spike.org.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PositionRepository extends JpaRepository<Position, Long> {
    List<Position> findByTenantIdOrderByLevelAscCodeAsc(String tenantId);
    Optional<Position> findByTenantIdAndCode(String tenantId, String code);
    Optional<Position> findByTenantIdAndId(String tenantId, Long id);
    boolean existsByTenantIdAndOrgUnitId(String tenantId, Long orgUnitId);
}
