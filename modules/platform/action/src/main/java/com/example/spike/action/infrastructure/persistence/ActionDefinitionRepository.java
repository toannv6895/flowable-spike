package com.example.spike.action.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ActionDefinitionRepository
        extends JpaRepository<ActionDefinitionEntity, String> {

    List<ActionDefinitionEntity> findByTenantIdOrderByNameAsc(
            String tenantId);

    List<ActionDefinitionEntity>
            findByTenantIdAndActionKeyOrderByVersionDesc(
                    String tenantId, String actionKey);

    boolean existsByTenantIdAndActionKey(String tenantId,
                                         String actionKey);
}
