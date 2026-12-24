package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Effect-ledger access. The insert deliberately has no transaction
 * annotation of its own: it must join the effect's transaction so
 * ledger + effect commit or roll back together. Only the retention
 * delete runs in its own transaction (sweeper housekeeping).
 */
public interface SlaSignalEffectRepository
        extends JpaRepository<SlaSignalEffectEntity, Long> {

    boolean existsByDedupeKey(String dedupeKey);

    /** Retention: aged ledger rows, deleted by the sweeper. */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("delete from SlaSignalEffectEntity e "
            + "where e.appliedAt < :before")
    int deleteAppliedBefore(@Param("before") Instant before);
}
