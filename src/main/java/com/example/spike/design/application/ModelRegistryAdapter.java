package com.example.spike.design.application;

import org.springframework.stereotype.Component;

/**
 * Adapter for the form, page and modeling {@code ModelRegistryPort}
 * driven ports (identical {@code ensureModel} signature, one method
 * serves all three; modeling grants no remove capability). No
 * transaction annotation of its own and no swallowed errors: the
 * registry service's required transaction joins the deploy/delete
 * transaction, so registration is visible immediately and a registry
 * failure rolls the deploy back, as before step 4.
 */
@Component
public class ModelRegistryAdapter
        implements com.example.spike.form.api.ModelRegistryPort,
        com.example.spike.page.api.ModelRegistryPort,
        com.example.spike.engineshared.api.ModelRegistryPort {

    private final DesignRegistryService registry;

    public ModelRegistryAdapter(DesignRegistryService registry) {
        this.registry = registry;
    }

    @Override
    public void ensureModel(String tenantId, String type, String key,
                            String name, String actor) {
        registry.ensureModel(tenantId, type, key, name, actor);
    }

    @Override
    public void removeModel(String tenantId, String type, String key) {
        registry.removeModel(tenantId, type, key);
    }
}
