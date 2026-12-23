package com.example.spike.search.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SearchIndexDirtyRepository
        extends JpaRepository<SearchIndexDirtyEntity,
                SearchIndexDirtyEntity.Key> {

    List<SearchIndexDirtyEntity>
            findByTenantIdOrderByChangedAtAsc(String tenantId);

    long countByTenantId(String tenantId);

    @Modifying
    @Transactional
    @Query("delete from SearchIndexDirtyEntity d"
            + " where d.tenantId = :tenant and d.itemType = :type"
            + " and d.itemId = :item")
    void deleteDirty(@Param("tenant") String tenantId,
                     @Param("type") String itemType,
                     @Param("item") String itemId);
}
