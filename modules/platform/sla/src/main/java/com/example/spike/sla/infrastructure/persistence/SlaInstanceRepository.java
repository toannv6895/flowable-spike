package com.example.spike.sla.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SlaInstanceRepository extends JpaRepository<SlaInstanceEntity, Long> {
    Optional<SlaInstanceEntity> findFirstByTaskIdOrderByIdDesc(String taskId);

    Optional<SlaInstanceEntity> findFirstByScopeTypeAndScopeIdOrderByIdDesc(String scopeType, String scopeId);

    List<SlaInstanceEntity> findByTenantIdOrderByIdDesc(String tenantId);

    /** DB-capped variant for overview scans (AG-3). */
    List<SlaInstanceEntity> findByTenantIdOrderByIdDesc(String tenantId,
                                                        Pageable pageable);

    /** Open instances, earliest completion due first, DB-capped. */
    List<SlaInstanceEntity>
            findByTenantIdAndStateInOrderByCompletionDueAscIdDesc(
                    String tenantId, List<String> states,
                    Pageable pageable);

    List<SlaInstanceEntity> findByTenantIdAndStateOrderByIdDesc(String tenantId, String state);

    List<SlaInstanceEntity> findByTenantIdAndScopeIdOrderByIdDesc(String tenantId, String scopeId);

    List<SlaInstanceEntity> findByTaskIdInOrderByIdDesc(List<String> taskIds);

    /** Stage instances of one case (multilevel STAGE pairing). */
    List<SlaInstanceEntity>
            findByTenantIdAndScopeTypeAndCaseInstanceIdOrderByIdDesc(
                    String tenantId, String scopeType,
                    String caseInstanceId);
}
