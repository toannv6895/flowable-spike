package com.example.spike.identity.environment;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeploymentEnvironmentRepository
        extends JpaRepository<DeploymentEnvironmentEntity,
                DeploymentEnvironmentEntity.Key> {

    List<DeploymentEnvironmentEntity>
            findByTenantIdOrderByEnvKeyAsc(String tenantId);

    Optional<DeploymentEnvironmentEntity>
            findByHostPrefixAndBaseDomain(String hostPrefix,
                    String baseDomain);
}
