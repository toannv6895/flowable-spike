package com.example.spike.design.application;

import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyRepository;
import com.example.spike.engineshared.api.DesignSecurityPolicyPort;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link DesignSecurityPolicyPort} (step
 * 7c, cluster B): the design file that references the port. The
 * check is byte-for-byte the CMMN checker's pre-port read — latest
 * version in the tenant exactly as given (no normalisation), never
 * writes, no catch, no transaction annotation of its own.
 */
@Component
public class DesignSecurityPolicyPortAdapter
        implements DesignSecurityPolicyPort {

    private final DesignSecurityPolicyRepository repository;

    public DesignSecurityPolicyPortAdapter(
            DesignSecurityPolicyRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean exists(String tenantId, String key) {
        return repository
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                        tenantId, key)
                .isPresent();
    }
}
