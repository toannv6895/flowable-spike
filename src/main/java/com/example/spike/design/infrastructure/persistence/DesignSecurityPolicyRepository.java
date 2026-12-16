package com.example.spike.design.infrastructure.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DesignSecurityPolicyRepository
        extends JpaRepository<DesignSecurityPolicyEntity, Long> {
    List<DesignSecurityPolicyEntity> findByTenantIdOrderByPolicyKeyAscVersionDesc(
            String tenantId);

    Optional<DesignSecurityPolicyEntity>
            findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                    String tenantId, String policyKey);
}
