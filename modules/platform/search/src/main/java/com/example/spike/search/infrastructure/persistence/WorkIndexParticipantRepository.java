package com.example.spike.search.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkIndexParticipantRepository
        extends JpaRepository<WorkIndexParticipantEntity, String> {

    @Modifying
    @Query("delete from WorkIndexParticipantEntity e"
            + " where e.tenantId = :tenant and e.itemType = :type"
            + " and e.itemId = :item")
    void deleteByItem(@Param("tenant") String tenantId,
                      @Param("type") String itemType,
                      @Param("item") String itemId);

    @Modifying
    @Query("delete from WorkIndexParticipantEntity e"
            + " where e.tenantId = :tenant")
    void deleteByTenantId(@Param("tenant") String tenantId);

    /** Orphan purge: participant rows whose item row is gone. */
    @Modifying
    @Query("delete from WorkIndexParticipantEntity e"
            + " where e.tenantId = :tenant and not exists"
            + " (select i.id from WorkIndexItemEntity i"
            + "  where i.tenantId = e.tenantId"
            + "  and i.itemType = e.itemType"
            + "  and i.itemId = e.itemId)")
    int deleteOrphans(@Param("tenant") String tenantId);
}
