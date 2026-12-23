package com.example.spike.serviceregistry.application;

import com.example.spike.engineshared.api.ServiceReferencePort;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link ServiceReferencePort} (step
 * 7c, cluster C): the serviceregistry file that references the
 * port. Pure delegation to the definition service's existence
 * read — exact tenant, no defaulting, no JSON parsing, no
 * write, no catch, no transaction annotation of its own.
 */
@Component
public class ServiceReferencePortAdapter
        implements ServiceReferencePort {

    private final ServiceDefinitionService definitions;

    public ServiceReferencePortAdapter(
            ServiceDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public boolean exists(String tenantId, String key) {
        return definitions.exists(tenantId, key);
    }
}
