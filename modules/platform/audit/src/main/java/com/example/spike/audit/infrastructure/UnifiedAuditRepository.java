package com.example.spike.audit.infrastructure;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UnifiedAuditRepository
        extends JpaRepository<UnifiedAuditEntity, Long>,
        JpaSpecificationExecutor<UnifiedAuditEntity> {

    boolean existsByTenantIdAndScopeTypeAndScopeId(String tenantId,
                                                   String scopeType,
                                                   String scopeId);

    /** Task events recorded as sub-scope of the parent trail. */
    boolean existsByTenantIdAndSubScopeId(String tenantId,
                                          String subScopeId);

    boolean existsBySubScopeId(String subScopeId);

    /**
     * Scope existence in any tenant. Used only to answer 404 (not
     * 403/empty) when the scope belongs to another tenant; no row
     * content ever crosses the tenant boundary.
     */
    boolean existsByScopeTypeAndScopeId(String scopeType, String scopeId);

    /** Distinct type/subType pairs of one scope (audit-trail-type-info). */
    @Query("select a.auditType, a.subType, count(a) "
            + "from UnifiedAuditEntity a "
            + "where a.tenantId = :tenantId and a.scopeType = :scopeType "
            + "and a.scopeId = :scopeId and a.auditType is not null "
            + "group by a.auditType, a.subType "
            + "order by a.auditType, a.subType")
    List<Object[]> scopedTypeCounts(
            @Param("tenantId") String tenantId,
            @Param("scopeType") String scopeType,
            @Param("scopeId") String scopeId);

    /** Type counts for a task trail: own rows + sub-scope rows. */
    @Query("select a.auditType, a.subType, count(a) "
            + "from UnifiedAuditEntity a "
            + "where a.tenantId = :tenantId and a.auditType is not null "
            + "and ((a.scopeType = 'task' and a.scopeId = :scopeId) "
            + "or a.subScopeId = :scopeId) "
            + "group by a.auditType, a.subType "
            + "order by a.auditType, a.subType")
    List<Object[]> taskScopedTypeCounts(
            @Param("tenantId") String tenantId,
            @Param("scopeId") String scopeId);
}
