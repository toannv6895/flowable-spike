package com.example.spike.history.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DecisionAuditRepository
        extends JpaRepository<DecisionAuditEntity, String>,
        JpaSpecificationExecutor<DecisionAuditEntity> {

    Optional<DecisionAuditEntity> findByTenantIdAndId(String tenantId,
                                                      String id);

    List<DecisionAuditEntity> findByTenantIdAndProcessInstanceId(
            String tenantId, String processInstanceId);

    long countByTenantIdAndProcessInstanceId(String tenantId,
                                             String processInstanceId);

    long countByTenantIdAndCaseInstanceId(String tenantId,
                                          String caseInstanceId);

    @Modifying
    @Query("delete from DecisionAuditEntity d where d.tenantId = :tenant"
            + " and d.processInstanceId = :instanceId")
    int deleteByProcessInstance(@Param("tenant") String tenantId,
                                @Param("instanceId") String instanceId);

    @Modifying
    @Query("delete from DecisionAuditEntity d where d.tenantId = :tenant"
            + " and d.caseInstanceId = :instanceId")
    int deleteByCaseInstance(@Param("tenant") String tenantId,
                             @Param("instanceId") String instanceId);
}
