package com.example.spike.search.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkIndexItemRepository
        extends JpaRepository<WorkIndexItemEntity, String> {

    Optional<WorkIndexItemEntity> findByTenantIdAndItemTypeAndItemId(
            String tenantId, String itemType, String itemId);

    List<WorkIndexItemEntity> findByTenantId(String tenantId);

    /** Parent lookup for inheriting tasks (ids are engine-unique). */
    List<WorkIndexItemEntity> findByTenantIdAndItemId(
            String tenantId, String itemId);

    List<WorkIndexItemEntity> findByTenantIdAndItemType(
            String tenantId, String itemType);

    long countByTenantId(String tenantId);

    @Modifying
    @Query("delete from WorkIndexItemEntity e where e.tenantId = :tenant")
    void deleteByTenantId(@Param("tenant") String tenantId);
}
