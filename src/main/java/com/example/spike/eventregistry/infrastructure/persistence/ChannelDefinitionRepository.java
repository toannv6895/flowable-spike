package com.example.spike.eventregistry.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ChannelDefinitionRepository extends JpaRepository<ChannelDefinitionEntity, Long> {
    Optional<ChannelDefinitionEntity> findFirstByTenantIdAndChannelKeyOrderByVersionDesc(String tenantId, String key);

    Optional<ChannelDefinitionEntity> findByTenantIdAndChannelKeyAndVersion(String tenantId, String key, int version);

    List<ChannelDefinitionEntity> findByTenantIdOrderByChannelKeyAscVersionDesc(String tenantId);

    List<ChannelDefinitionEntity> findByTenantIdAndChannelKeyOrderByVersionDesc(String tenantId, String key);

    void deleteByTenantIdAndChannelKey(String tenantId, String key);
}
