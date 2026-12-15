package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SlaTimerRepository extends JpaRepository<SlaTimerEntity, Long> {
    List<SlaTimerEntity> findByStatusAndFireAtLessThanEqualOrderByFireAtAsc(String status, Instant fireAt);

    List<SlaTimerEntity> findBySlaInstanceIdAndStatus(Long slaInstanceId, String status);

    @Modifying
    @Query("update SlaTimerEntity t set t.status = :fired where t.id = :id and t.status = :pending")
    int claim(@Param("id") Long id, @Param("pending") String pending, @Param("fired") String fired);

    void deleteBySlaInstanceIdAndStatus(Long slaInstanceId, String status);
}
