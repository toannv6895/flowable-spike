package com.example.spike.decisionservice.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DecisionServiceDefinitionRepository
        extends JpaRepository<DecisionServiceDefinitionEntity, String> {

    List<DecisionServiceDefinitionEntity>
            findByTenantIdOrderByNameAsc(String tenantId);

    List<DecisionServiceDefinitionEntity>
            findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                    String tenantId, String decisionServiceKey);

    boolean existsByTenantIdAndDecisionServiceKey(String tenantId,
                                            String decisionServiceKey);
}
