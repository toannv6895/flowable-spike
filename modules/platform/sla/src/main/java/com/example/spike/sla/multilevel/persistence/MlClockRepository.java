package com.example.spike.sla.multilevel.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import java.time.Instant;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MlClockRepository extends JpaRepository<MlClockEntity, Long> {
    Optional<MlClockEntity> findByIdAndTenantId(Long id, String tenantId);

    List<MlClockEntity> findByTenantIdOrderByIdAsc(String tenantId);

    /** DB-capped variant for tenant-wide list/report scans (AG-3). */
    List<MlClockEntity> findByTenantIdOrderByIdAsc(String tenantId,
                                                   Pageable pageable);

    List<MlClockEntity> findByTenantIdAndSubjectIdOrderByIdAsc(String tenantId, String subjectId);

    List<MlClockEntity> findByTenantIdAndSubjectIdAndLevelAndScopeKeyOrderByRunNumberDesc(
            String tenantId, String subjectId, String level, String scopeKey);

    List<MlClockEntity> findByTenantIdAndSubjectIdAndLevelInAndStateInOrderByIdAsc(
            String tenantId, String subjectId, Collection<String> levels,
            Collection<String> states);

    List<MlClockEntity> findByTenantIdAndSubjectIdAndTaskIdAndLevelAndStateInOrderByIdAsc(
            String tenantId, String subjectId, String taskId, String level,
            Collection<String> states);

    Optional<MlClockEntity> findFirstByTenantIdAndSubjectIdAndLevelOrderByRunNumberDesc(
            String tenantId, String subjectId, String level);

    /** Active clocks with at least one milestone due (scheduler scan). */
    @Query("select c from MlClockEntity c where c.state in :states and "
            + "((c.goalAt is not null and c.goalAt <= :now) "
            + "or c.deadlineAt <= :now "
            + "or (c.regulatorDeadlineAt is not null and c.regulatorDeadlineAt <= :now)) "
            + "order by c.id asc")
    List<MlClockEntity> findDueForEscalation(@Param("states") Collection<String> states,
                                             @Param("now") Instant now,
                                             Pageable pageable);
}
