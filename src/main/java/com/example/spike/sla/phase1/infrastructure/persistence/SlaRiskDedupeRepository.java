package com.example.spike.sla.phase1.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SlaRiskDedupeRepository
        extends JpaRepository<SlaRiskDedupeEntity, Long> {

    /** Drop at-risk buckets older than the retained window. */
    @Modifying
    @Query("delete from SlaRiskDedupeEntity e "
            + "where e.windowBucket >= 0 and e.windowBucket < :before")
    int deleteBucketsBefore(@Param("before") long before);
}
