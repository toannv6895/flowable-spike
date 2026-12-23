package com.example.spike.dashboard.component.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DashboardComponentDefinitionRepository
        extends JpaRepository<DashboardComponentDefinitionEntity, String> {

    List<DashboardComponentDefinitionEntity>
            findByTenantIdOrderByNameAsc(String tenantId);

    List<DashboardComponentDefinitionEntity>
            findByTenantIdAndComponentKeyOrderByVersionDesc(
                    String tenantId, String componentKey);

    boolean existsByTenantIdAndComponentKey(String tenantId,
                                            String componentKey);
}
