package com.example.spike.search.infrastructure.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkIndexVariableRepository
        extends JpaRepository<WorkIndexVariableEntity, String> {

    @Modifying
    @Query("delete from WorkIndexVariableEntity e where e.tenantId = :tenant"
            + " and e.itemType = :type and e.itemId = :item")
    void deleteByItem(@Param("tenant") String tenantId,
                      @Param("type") String itemType,
                      @Param("item") String itemId);

    @Modifying
    @Query("delete from WorkIndexVariableEntity e where e.tenantId = :tenant")
    void deleteByTenantId(@Param("tenant") String tenantId);

    /** Extractor scrub: drop named variables of one item. */
    @Modifying
    @Query("delete from WorkIndexVariableEntity e"
            + " where e.tenantId = :tenant and e.itemType = :type"
            + " and e.itemId = :item"
            + " and e.variableName in :names")
    int deleteByItemAndNames(@Param("tenant") String tenantId,
                             @Param("type") String itemType,
                             @Param("item") String itemId,
                             @Param("names") Collection<String> names);

    /** Model-extractor scrub: drop one definition's rows of an item. */
    @Modifying
    @Query("delete from WorkIndexVariableEntity e"
            + " where e.tenantId = :tenant and e.itemType = :type"
            + " and e.itemId = :item"
            + " and e.extractorKey = :extractorKey")
    int deleteByItemAndExtractorKey(
            @Param("tenant") String tenantId,
            @Param("type") String itemType,
            @Param("item") String itemId,
            @Param("extractorKey") String extractorKey);

    /** All variable/custom rows of one item (scrub precision). */
    List<WorkIndexVariableEntity>
            findByTenantIdAndItemTypeAndItemId(
                    String tenantId, String itemType, String itemId);

    /** Rows one extractor definition stamped (QA D1 scrub). */
    List<WorkIndexVariableEntity> findByTenantIdAndExtractorKey(
            String tenantId, String extractorKey);

    /** Orphan purge: variable rows whose item row is gone. */
    @Modifying
    @Query("delete from WorkIndexVariableEntity e"
            + " where e.tenantId = :tenant and not exists"
            + " (select i.id from WorkIndexItemEntity i"
            + "  where i.tenantId = e.tenantId"
            + "  and i.itemType = e.itemType"
            + "  and i.itemId = e.itemId)")
    int deleteOrphans(@Param("tenant") String tenantId);
}
