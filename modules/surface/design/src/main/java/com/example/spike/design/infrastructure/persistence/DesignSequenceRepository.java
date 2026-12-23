package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DesignSequenceRepository
        extends JpaRepository<DesignSequenceEntity, Long> {
    List<DesignSequenceEntity> findByTenantIdOrderBySequenceKeyAsc(
            String tenantId);

    Optional<DesignSequenceEntity> findByTenantIdAndSequenceKey(
            String tenantId, String sequenceKey);

    /** Row-locked lookup for allocation; call inside a transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DesignSequenceEntity s "
            + "where s.tenantId = :tenantId and s.sequenceKey = :key")
    Optional<DesignSequenceEntity> findForUpdate(
            @Param("tenantId") String tenantId, @Param("key") String key);
}
