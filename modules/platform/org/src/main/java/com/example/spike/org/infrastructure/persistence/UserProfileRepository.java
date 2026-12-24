package com.example.spike.org.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {
    List<UserProfile> findByTenantIdOrderByUserIdAsc(String tenantId);
    Optional<UserProfile> findByTenantIdAndUserId(String tenantId, String userId);
    Optional<UserProfile> findByTenantIdAndId(String tenantId, Long id);
    List<UserProfile> findByTenantIdAndOrgUnitId(String tenantId, Long orgUnitId);
    boolean existsByTenantIdAndOrgUnitId(String tenantId, Long orgUnitId);
    boolean existsByTenantIdAndManagerUserId(String tenantId, String managerUserId);
    Optional<UserProfile> findByTenantIdAndExternalId(String tenantId, String externalId);
    List<UserProfile> findByTenantIdAndSource(String tenantId, String source);
    Optional<UserProfile> findByTenantIdAndEmployeeId(String tenantId, String employeeId);
}
