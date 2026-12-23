package com.example.spike.search.infrastructure.persistence;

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
}
