package com.example.spike.dataobject.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MigrationMapRepository
        extends JpaRepository<MigrationMapEntity, MigrationMapEntity.Id> {

    @Query("select m from MigrationMapEntity m where m.id.tenantId = :tenantId "
            + "and m.id.definitionKey = :definitionKey")
    List<MigrationMapEntity> findByDefinition(@Param("tenantId") String tenantId,
                                              @Param("definitionKey") String definitionKey);

    @Query("select m from MigrationMapEntity m where m.id.tenantId = :tenantId "
            + "and m.id.definitionKey = :definitionKey and m.id.oldId = :oldId")
    Optional<MigrationMapEntity> findByLegacyId(@Param("tenantId") String tenantId,
                                                @Param("definitionKey") String definitionKey,
                                                @Param("oldId") String oldId);

    /** Tra definition từ id cũ trần (endpoint links không có key). */
    @Query("select m from MigrationMapEntity m where m.id.tenantId = :tenantId "
            + "and m.id.oldId = :oldId")
    List<MigrationMapEntity> findByTenantAndLegacyId(@Param("tenantId") String tenantId,
                                                     @Param("oldId") String oldId);

    /** Id cũ lớn nhất đã ánh xạ (mọi tenant/loại) cho bộ cấp id. */
    @Query(value = "select coalesce(max(cast(old_id as bigint)), 0) "
            + "from record_migration_map", nativeQuery = true)
    long maxLegacyId();

    @Query("select m from MigrationMapEntity m where m.id.tenantId = :tenantId "
            + "and m.id.definitionKey = :definitionKey and m.newId = :newId")
    Optional<MigrationMapEntity> findByNewId(@Param("tenantId") String tenantId,
                                             @Param("definitionKey") String definitionKey,
                                             @Param("newId") UUID newId);
}
