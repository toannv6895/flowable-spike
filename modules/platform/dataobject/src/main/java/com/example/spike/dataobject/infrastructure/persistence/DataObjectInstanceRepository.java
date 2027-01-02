package com.example.spike.dataobject.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DataObjectInstanceRepository extends JpaRepository<DataObjectInstanceEntity, Long> {
    List<DataObjectInstanceEntity> findByTenantIdAndDefinitionKeyOrderByIdAsc(String tenantId, String definitionKey);
    Optional<DataObjectInstanceEntity> findByTenantIdAndDefinitionKeyAndExternalId(String tenantId, String definitionKey, String externalId);
    Optional<DataObjectInstanceEntity> findByTenantIdAndId(String tenantId, Long id);
    Optional<DataObjectInstanceEntity> findByTenantIdAndDefinitionKeyAndId(
            String tenantId, String definitionKey, Long id);
    long countByTenantIdAndDefinitionKey(String tenantId, String definitionKey);

    /** Quét theo lô cho công cụ chuyển đổi (cursor theo id). */
    List<DataObjectInstanceEntity> findByTenantIdAndDefinitionKeyAndIdGreaterThanOrderByIdAsc(
            String tenantId, String definitionKey, Long afterId, Pageable pageable);

    /** Mốc khởi tạo bộ cấp id cũ phía adapter. */
    @Query("select coalesce(max(e.id), 0) from DataObjectInstanceEntity e")
    long maxId();
}
