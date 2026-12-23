package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SearchRebuildJobRepository
        extends JpaRepository<SearchRebuildJobEntity, String> {

    Optional<SearchRebuildJobEntity> findByIdAndTenantId(String id,
                                                         String tenantId);

    Optional<SearchRebuildJobEntity>
            findFirstByTenantIdOrderByStartedAtDesc(String tenantId);

    Optional<SearchRebuildJobEntity>
            findFirstByTenantIdAndKindOrderByStartedAtDesc(
                    String tenantId, String kind);

    /** The job currently holding the tenant index claim, if any. */
    Optional<SearchRebuildJobEntity> findByClaimKey(String claimKey);

    boolean existsByClaimKey(String claimKey);

    List<SearchRebuildJobEntity>
            findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                    String tenantId, String kind, String status);

    /**
     * Reclaim claim holders whose heartbeat expired (process killed
     * mid-rebuild): mark failed and free the claim. Index rows are
     * not touched — upsert-first means they are still serving.
     */
    @Modifying
    @Transactional
    @Query("update SearchRebuildJobEntity j set j.status = :failed,"
            + " j.claimKey = null, j.finishedAt = :now,"
            + " j.errorMessage = :message"
            + " where j.tenantId = :tenant and j.status = :running"
            + " and j.claimKey is not null"
            + " and coalesce(j.heartbeatAt, j.startedAt) < :cutoff")
    int reclaimStale(@Param("tenant") String tenantId,
                     @Param("running") String running,
                     @Param("failed") String failed,
                     @Param("cutoff") Instant cutoff,
                     @Param("now") Instant now,
                     @Param("message") String message);

    /** Close deferred extractor jobs a full rebuild superseded. */
    @Modifying
    @Transactional
    @Query("update SearchRebuildJobEntity j set j.status = :completed,"
            + " j.phase = :phase, j.finishedAt = :now"
            + " where j.tenantId = :tenant and j.kind = :kind"
            + " and j.status = :queued")
    int completeQueued(@Param("tenant") String tenantId,
                       @Param("kind") String kind,
                       @Param("queued") String queued,
                       @Param("completed") String completed,
                       @Param("phase") String phase,
                       @Param("now") Instant now);
}
