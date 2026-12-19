package com.example.spike.platform.audit.quickwit;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Outbox access. Claim is a conditional UPDATE (PENDING -&gt; SENDING)
 * instead of SELECT ... FOR UPDATE SKIP LOCKED so the same queries
 * run on H2 (tests) and PostgreSQL, and multiple relay instances
 * cannot claim the same row.
 */
public interface AuditOutboxRepository
        extends JpaRepository<AuditOutboxEntity, Long> {

    Optional<AuditOutboxEntity> findByAuditId(Long auditId);

    List<AuditOutboxEntity> findByAuditIdIn(Collection<Long> auditIds);

    List<AuditOutboxEntity>
            findByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
                    String status, Instant dueBefore, Pageable pageable);

    /** @return 1 if this caller won the claim, 0 if already taken. */
    @Modifying
    @Transactional
    @Query("update AuditOutboxEntity o set o.status = :sending,"
            + " o.lockedAt = :now, o.updatedAt = :now"
            + " where o.id = :id and o.status = :pending")
    int claim(@Param("id") Long id,
              @Param("pending") String pending,
              @Param("sending") String sending,
              @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("update AuditOutboxEntity o set o.status = :sent,"
            + " o.sentAt = :now, o.lockedAt = null, o.lastError = null,"
            + " o.updatedAt = :now where o.id in :ids")
    int markSent(@Param("ids") Collection<Long> ids,
                 @Param("sent") String sent, @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("update AuditOutboxEntity o set o.status = :status,"
            + " o.attempts = :attempts, o.nextAttemptAt = :nextAttemptAt,"
            + " o.lockedAt = null, o.lastError = :lastError,"
            + " o.updatedAt = :now where o.id = :id")
    int reschedule(@Param("id") Long id, @Param("status") String status,
                   @Param("attempts") int attempts,
                   @Param("nextAttemptAt") Instant nextAttemptAt,
                   @Param("lastError") String lastError,
                   @Param("now") Instant now);

    /** Rows stuck in SENDING (relay died mid-ingest) become due again. */
    @Modifying
    @Transactional
    @Query("update AuditOutboxEntity o set o.status = :pending,"
            + " o.lockedAt = null, o.nextAttemptAt = :now,"
            + " o.updatedAt = :now where o.status = :sending"
            + " and o.lockedAt < :cutoff")
    int reclaimStale(@Param("pending") String pending,
                     @Param("sending") String sending,
                     @Param("cutoff") Instant cutoff,
                     @Param("now") Instant now);

    long countByTenantIdAndStatus(String tenantId, String status);

    Optional<AuditOutboxEntity>
            findFirstByTenantIdAndStatusOrderByCreatedAtAsc(
                    String tenantId, String status);

    Optional<AuditOutboxEntity>
            findFirstByTenantIdAndStatusOrderBySentAtDesc(
                    String tenantId, String status);

    @Query("select o.id from AuditOutboxEntity o"
            + " where o.status = :sent and o.sentAt < :cutoff"
            + " order by o.id asc")
    List<Long> findSentIdsBefore(@Param("sent") String sent,
                                 @Param("cutoff") Instant cutoff,
                                 Pageable pageable);

    @Modifying
    @Transactional
    @Query("delete from AuditOutboxEntity o where o.id in :ids")
    int deleteByIds(@Param("ids") Collection<Long> ids);
}
