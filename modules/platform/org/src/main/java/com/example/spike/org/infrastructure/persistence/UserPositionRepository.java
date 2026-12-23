package com.example.spike.org.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserPositionRepository extends JpaRepository<UserPosition, Long> {
    List<UserPosition> findByTenantIdAndUserId(String tenantId, String userId);
    List<UserPosition> findByTenantIdAndPositionCode(String tenantId, String positionCode);
    List<UserPosition> findByTenantId(String tenantId);
    boolean existsByTenantIdAndPositionCode(String tenantId, String positionCode);
    void deleteByTenantIdAndUserId(String tenantId, String userId);
}
