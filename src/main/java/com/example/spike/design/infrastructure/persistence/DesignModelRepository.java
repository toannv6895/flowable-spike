package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignModelRepository extends JpaRepository<DesignModelEntity, Long> {
    List<DesignModelEntity> findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(String tenantId);

    Optional<DesignModelEntity> findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
            String tenantId, String modelType, String modelKey);

    List<DesignModelEntity> findByTenantIdAndModelKeyOrderByVersionDesc(String tenantId, String modelKey);

    void deleteByTenantIdAndModelTypeAndModelKey(String tenantId, String modelType,
                                                 String modelKey);
}
