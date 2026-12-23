package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SlaTimerRepository extends JpaRepository<SlaTimerEntity, Long> {
    List<SlaTimerEntity> findByStatusAndFireAtLessThanEqualOrderByFireAtAsc(String status, Instant fireAt);

    List<SlaTimerEntity> findByStatusOrderByFireAtAsc(String status);

    List<SlaTimerEntity> findBySlaInstanceIdAndStatus(Long slaInstanceId, String status);

    @Modifying
    @Query("update SlaTimerEntity t set t.status = :fired where t.id = :id and t.status = :pending")
    int claim(@Param("id") Long id, @Param("pending") String pending, @Param("fired") String fired);

    void deleteBySlaInstanceIdAndStatus(Long slaInstanceId, String status);

    /** Poller retry: claimed (FIRED) timer goes back to PENDING with backoff. */
    @Modifying
    @Query("update SlaTimerEntity t set t.status = :pending, t.fireAt = :fireAt, "
            + "t.attempts = :attempts, t.lastError = :lastError "
            + "where t.id = :id and t.status = :fired")
    int resetForRetry(@Param("id") Long id, @Param("pending") String pending,
                      @Param("fired") String fired, @Param("fireAt") Instant fireAt,
                      @Param("attempts") int attempts, @Param("lastError") String lastError);

    @Modifying
    @Query("update SlaTimerEntity t set t.status = :failed, t.attempts = :attempts, "
            + "t.lastError = :lastError where t.id = :id and t.status = :fired")
    int markFailed(@Param("id") Long id, @Param("failed") String failed,
                   @Param("fired") String fired, @Param("attempts") int attempts,
                   @Param("lastError") String lastError);
}
