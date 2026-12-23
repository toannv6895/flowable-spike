package com.example.spike.identity.directory.scim;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ScimGroupRepository extends JpaRepository<ScimGroup, Long> {
    List<ScimGroup> findByTenantIdOrderByDisplayNameAsc(String tenantId);
    Optional<ScimGroup> findByTenantIdAndId(String tenantId, Long id);
    Optional<ScimGroup> findByTenantIdAndDisplayName(String tenantId, String displayName);
    Optional<ScimGroup> findByTenantIdAndExternalId(String tenantId, String externalId);
}
