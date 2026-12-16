package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignAppRepository extends JpaRepository<DesignAppEntity, Long> {
    List<DesignAppEntity> findByTenantIdOrderByAppKeyAscVersionDesc(String tenantId);

    Optional<DesignAppEntity> findFirstByTenantIdAndAppKeyOrderByVersionDesc(
            String tenantId, String appKey);
}
