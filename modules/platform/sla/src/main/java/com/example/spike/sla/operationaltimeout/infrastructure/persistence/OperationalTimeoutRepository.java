package com.example.spike.sla.operationaltimeout.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OperationalTimeoutRepository
        extends JpaRepository<OperationalTimeoutEntity, Long> {

    Optional<OperationalTimeoutEntity> findByTenantIdAndJobKey(
            String tenantId, String jobKey);

    Optional<OperationalTimeoutEntity> findByIdAndTenantId(
            Long id, String tenantId);

    /** Paged at the DB (AG-3): callers pass limit+1 to detect more. */
    List<OperationalTimeoutEntity> findByTenantIdOrderByIdDesc(
            String tenantId, Pageable pageable);

    List<OperationalTimeoutEntity>
            findByTenantIdAndStateOrderByIdDesc(String tenantId,
                                                String state,
                                                Pageable pageable);

    /**
     * Ids of rows a scan at {@code now} would transition (retry due,
     * or a deadline passed), oldest first, DB-capped by the pageable
     * (AG-3): a scan never loads the tenant's whole open set.
     */
    @Query("select e.id from OperationalTimeoutEntity e "
            + "where e.tenantId = :tenantId and ("
            + "(e.state = 'RETRY_WAIT' and e.nextRetryAt <= :now) or "
            + "(e.state = 'SCHEDULED' and e.startDeadline < :now) or "
            + "(e.state = 'RUNNING' and ((e.heartbeatDeadline is not "
            + "null and e.heartbeatDeadline < :now) or "
            + "(e.closeDeadline is not null and e.closeDeadline < :now)))"
            + ") order by e.id asc")
    List<Long> findDueIds(@Param("tenantId") String tenantId,
                          @Param("now") Instant now, Pageable pageable);

    /** Tenants with at least one due row, for the auto-scan (AG-1). */
    @Query("select distinct e.tenantId from OperationalTimeoutEntity e "
            + "where (e.state = 'RETRY_WAIT' and e.nextRetryAt <= :now) "
            + "or (e.state = 'SCHEDULED' and e.startDeadline < :now) "
            + "or (e.state = 'RUNNING' and ((e.heartbeatDeadline is "
            + "not null and e.heartbeatDeadline < :now) or "
            + "(e.closeDeadline is not null and e.closeDeadline < :now)))")
    List<String> findTenantsWithDueRows(@Param("now") Instant now,
                                        Pageable pageable);
}
