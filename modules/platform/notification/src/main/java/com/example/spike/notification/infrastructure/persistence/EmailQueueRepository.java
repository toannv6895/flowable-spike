package com.example.spike.notification.infrastructure.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailQueueRepository extends JpaRepository<EmailQueueEntity, Long> {

    Optional<EmailQueueEntity> findByIdAndTenantId(Long id, String tenantId);

    List<EmailQueueEntity> findByTenantIdOrderByIdDesc(String tenantId);

    List<EmailQueueEntity> findByTenantIdAndStatusOrderByIdDesc(
            String tenantId, String status);

    List<EmailQueueEntity> findByTenantIdAndCaseInstanceIdOrderByIdDesc(
            String tenantId, String caseInstanceId);

    /** Due rows for automatic recovery (L78), oldest first. */
    @Query("select e from EmailQueueEntity e where e.status in :statuses"
            + " and e.attempts < :maxAttempts"
            + " and (e.nextAttemptAt is null or e.nextAttemptAt <= :now)"
            + " order by e.id asc")
    List<EmailQueueEntity> findDueForRecovery(
            @Param("statuses") Collection<String> statuses,
            @Param("now") Instant now,
            @Param("maxAttempts") int maxAttempts,
            Pageable pageable);

    /** Conditional claim: exactly one worker wins a row. */
    @Modifying
    @Query("update EmailQueueEntity e set e.status = :sending,"
            + " e.nextAttemptAt = :leaseUntil"
            + " where e.id = :id and e.status = :expected")
    int claimForRecovery(@Param("id") Long id,
                         @Param("expected") String expected,
                         @Param("sending") String sending,
                         @Param("leaseUntil") Instant leaseUntil);
}
