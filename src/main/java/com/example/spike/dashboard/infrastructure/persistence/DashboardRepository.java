package com.example.spike.dashboard.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DashboardRepository extends JpaRepository<DashboardEntity, Long> {
    List<DashboardEntity> findByTenantIdOrderByFavoriteDescUpdatedAtDesc(String tenantId);
    Optional<DashboardEntity> findByTenantIdAndDashboardKey(String tenantId, String dashboardKey);
    boolean existsByTenantIdAndOwnerIdAndDashboardKey(String tenantId, String ownerId, String key);
}
