package com.example.spike.query.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface QueryDefinitionRepository
        extends JpaRepository<QueryDefinitionEntity, String> {

    List<QueryDefinitionEntity> findByTenantIdOrderByNameAsc(
            String tenantId);

    List<QueryDefinitionEntity>
            findByTenantIdAndQueryKeyOrderByVersionDesc(
                    String tenantId, String queryKey);

    boolean existsByTenantIdAndQueryKey(String tenantId,
                                         String queryKey);
}
