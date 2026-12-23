package com.example.spike.sla.multilevel.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import java.time.Instant;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * Active clocks with at least one milestone due (scheduler scan,
     * S4). Tenant filtering happens here, before the batch limit —
     * never in memory after it. Clocks under a live claim lease are
     * excluded (another node is evaluating them). Order is
     * round-robin by last scan attempt, never-scanned first: a due
     * clock stays due until it closes, so ordering by id alone let
     * the first batch monopolise every scan and starve the rest.
     */
    @Query("select c from MlClockEntity c where c.state in :states "
            + "and (:tenantId is null or c.tenantId = :tenantId) "
            + "and (c.escalationClaimedUntil is null "
            + "     or c.escalationClaimedUntil <= :now) "
            + "and ((c.goalAt is not null and c.goalAt <= :now) "
            + "or c.deadlineAt <= :now "
            + "or (c.regulatorDeadlineAt is not null and c.regulatorDeadlineAt <= :now)) "
            + "order by c.lastEscalationScanAt asc nulls first, c.id asc")
    List<MlClockEntity> findDueForEscalation(@Param("states") Collection<String> states,
                                             @Param("tenantId") String tenantId,
                                             @Param("now") Instant now,
                                             Pageable pageable);

    /**
     * Claim one clock for escalation evaluation (S4): a single
     * conditional UPDATE, exactly one caller across threads/nodes
     * wins (1 row), everyone else sees 0 and must not evaluate.
     * Runs in its own transaction so the claim is visible to other
     * nodes before evaluation starts. Bulk update deliberately does
     * not bump the optimistic-lock version: claiming is scheduler
     * bookkeeping, not a business mutation of the clock.
     */
    @Modifying
    @Transactional
    @Query("update MlClockEntity c set c.escalationClaimedUntil = :leaseUntil "
            + "where c.id = :id and (c.escalationClaimedUntil is null "
            + "or c.escalationClaimedUntil <= :now)")
    int claimEscalation(@Param("id") Long id,
                        @Param("now") Instant now,
                        @Param("leaseUntil") Instant leaseUntil);

    /**
     * Release a claim after an evaluation attempt (success or
     * failure) and stamp the scan time that drives round-robin
     * ordering. The {@code <= :leaseUntil} guard means a holder
     * whose lease already expired and was taken over cannot clear
     * the new holder's claim (a takeover lease always ends later).
     */
    @Modifying
    @Transactional
    @Query("update MlClockEntity c set c.lastEscalationScanAt = :scannedAt, "
            + "c.escalationClaimedUntil = null "
            + "where c.id = :id and c.escalationClaimedUntil is not null "
            + "and c.escalationClaimedUntil <= :leaseUntil")
    int releaseEscalation(@Param("id") Long id,
                          @Param("scannedAt") Instant scannedAt,
                          @Param("leaseUntil") Instant leaseUntil);
}
