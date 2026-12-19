package com.example.spike.modeltypes3.infrastructure.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.NoRepositoryBean;

@NoRepositoryBean
public interface VersionedModelRepository<T extends VersionedModelEntity>
        extends JpaRepository<T, String> {

    List<T> findByTenantIdOrderByNameAsc(String tenantId);

    List<T> findByTenantIdAndModelKeyOrderByVersionDesc(
            String tenantId, String modelKey);

    boolean existsByTenantIdAndModelKey(String tenantId, String modelKey);
}
