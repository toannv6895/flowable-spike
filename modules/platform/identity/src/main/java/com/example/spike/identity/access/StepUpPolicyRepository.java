package com.example.spike.identity.access;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StepUpPolicyRepository
        extends JpaRepository<StepUpPolicy, Long> {
    Optional<StepUpPolicy> findByTenantId(String t);

    /**
     * Row lock for the guarded policy upsert, so the weakening
     * check and the write are atomic against a concurrent PUT.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from StepUpPolicy p where p.tenantId = :tenantId")
    Optional<StepUpPolicy> findByTenantIdForUpdate(
            @Param("tenantId") String tenantId);
}
