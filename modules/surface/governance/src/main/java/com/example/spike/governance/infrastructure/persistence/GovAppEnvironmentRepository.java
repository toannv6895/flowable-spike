package com.example.spike.governance.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GovAppEnvironmentRepository extends
        JpaRepository<GovAppEnvironmentEntity,
                GovAppEnvironmentEntity.Key> {
    List<GovAppEnvironmentEntity>
            findByTenantIdAndWorkspaceKeyAndAppKeyOrderByEnvKeyAsc(
                    String t, String w, String a);
    Optional<GovAppEnvironmentEntity>
            findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKey(
                    String t, String w, String a, String env);
}
