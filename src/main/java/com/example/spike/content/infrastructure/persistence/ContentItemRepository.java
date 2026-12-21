package com.example.spike.content.infrastructure.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ContentItemRepository extends JpaRepository<ContentItemEntity, String> {

    Optional<ContentItemEntity> findByIdAndTenantId(String id, String tenantId);

    List<ContentItemEntity> findByTenantId(String tenantId);

    List<ContentItemEntity> findByTenantIdAndParentFolderId(String tenantId,
                                                             String parentFolderId);

    List<ContentItemEntity> findByTenantIdAndVersionParentIdOrderByVersionDesc(
            String tenantId, String versionParentId);

    List<ContentItemEntity> findByTenantIdAndScopeTypeAndScopeIdAndSpecialTrue(
            String tenantId, String scopeType, String scopeId);

    List<ContentItemEntity> findByTenantIdAndTaskId(String tenantId, String taskId);

    List<ContentItemEntity> findByTenantIdAndTaskIdIn(String tenantId,
                                                      Collection<String> taskIds);

    List<ContentItemEntity> findByTenantIdAndScopeId(String tenantId,
                                                     String scopeId);

    List<ContentItemEntity> findByTenantIdAndProcessInstanceId(
            String tenantId, String processInstanceId);

    List<ContentItemEntity> findByTenantIdAndOriginOrderByCreatedAtDescIdDesc(
            String tenantId, String origin);

    Optional<ContentItemEntity> findByTenantIdAndLegacyId(String tenantId, String legacyId);

    boolean existsByTenantIdAndLegacyId(String tenantId, String legacyId);

    long countByTenantIdAndDefinitionIdIn(String tenantId,
                                          Collection<String> definitionIds);

    /**
     * DOC-10 search candidates: latest version of each chain only, files
     * only, tenant-scoped, every filter nullable. LIKE patterns arrive
     * pre-escaped (backslash escape) from ContentSearchService; metadata
     * matching is a LIKE prefilter on {@code metadata_json} text that the
     * service then verifies exactly, so H2 and Postgres behave the same.
     * Permission filtering happens in the service before count/paging, so
     * totals never leak items the caller cannot view. {@code scopeId}
     * also matches task/process ids, like the DOC-06 gallery query.
     * Callers pass a dummy definition id list when the filter is off
     * ({@code hasDefinitionIds=false}) so the IN clause stays valid.
     */
    @Query("""
            select c from ContentItemEntity c
            where c.tenantId = :tenantId
              and c.folder = false
              and c.version = (select max(c2.version) from ContentItemEntity c2
                    where c2.tenantId = c.tenantId
                      and coalesce(c2.versionParentId, c2.id)
                          = coalesce(c.versionParentId, c.id))
              and (:namePattern is null
                   or lower(c.name) like :namePattern escape '\\')
              and (:scopeType is null or c.scopeType = :scopeType)
              and (:scopeId is null or c.scopeId = :scopeId
                   or c.taskId = :scopeId or c.processInstanceId = :scopeId)
              and (:hasDefinitionIds = false
                   or c.definitionId in :definitionIds)
              and (:mimeType is null or c.mimeType = :mimeType)
              and (:metadataPatternA is null
                   or c.metadataJson like :metadataPatternA escape '\\'
                   or c.metadataJson like :metadataPatternB escape '\\')
              and (:createdBy is null or c.createdBy = :createdBy)
              and c.createdAt >= :createdFrom
              and c.createdAt <= :createdTo
              and c.lastModifiedAt >= :modifiedFrom
              and c.lastModifiedAt <= :modifiedTo
            """)
    List<ContentItemEntity> searchLatest(
            @Param("tenantId") String tenantId,
            @Param("namePattern") String namePattern,
            @Param("scopeType") String scopeType,
            @Param("scopeId") String scopeId,
            @Param("hasDefinitionIds") boolean hasDefinitionIds,
            @Param("definitionIds") Collection<String> definitionIds,
            @Param("mimeType") String mimeType,
            @Param("metadataPatternA") String metadataPatternA,
            @Param("metadataPatternB") String metadataPatternB,
            @Param("createdBy") String createdBy,
            @Param("createdFrom") Instant createdFrom,
            @Param("createdTo") Instant createdTo,
            @Param("modifiedFrom") Instant modifiedFrom,
            @Param("modifiedTo") Instant modifiedTo);
}
