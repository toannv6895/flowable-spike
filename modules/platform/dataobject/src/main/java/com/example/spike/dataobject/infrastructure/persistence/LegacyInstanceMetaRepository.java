package com.example.spike.dataobject.infrastructure.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LegacyInstanceMetaRepository
        extends JpaRepository<LegacyInstanceMetaEntity, LegacyInstanceMetaEntity.Id> {

    @Query("select m from LegacyInstanceMetaEntity m where m.id.tenantId = :tenantId "
            + "and m.id.definitionKey = :definitionKey and m.id.oldId = :oldId")
    Optional<LegacyInstanceMetaEntity> findMeta(@Param("tenantId") String tenantId,
                                                @Param("definitionKey") String definitionKey,
                                                @Param("oldId") String oldId);
}
