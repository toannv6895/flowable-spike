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
    // Lazy provider: a direct reference would close a bean cycle
    // (form -> registry adapter -> governance -> app packages ->
    // ... -> form). Resolved per call, after startup.
    private org.springframework.beans.factory.ObjectProvider<
            com.example.spike.design.api.AppPermissionPort>
            governanceProvider;

    public ModelRegistryAdapter(DesignRegistryService registry) {
        this.registry = registry;
    }

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setGovernance(
            org.springframework.beans.factory.ObjectProvider<
                    com.example.spike.design.api.AppPermissionPort>
                    governanceProvider) {
        this.governanceProvider = governanceProvider;
    }

    @Override
    public void ensureModel(String tenantId, String type, String key,
                            String name, String actor) {
        registry.ensureModel(tenantId, type, key, name, actor);
        // ensureModel materialises the default app (loanApp) for a
        // tenant that has none. Fail-closed governance would leave
        // that app ownerless, so it is bootstrapped to the
        // configured legacy-app-owner (default group:admin),
        // audited source=default-app; no-op once any assignment
        // exists. The first actor to register a model must NOT
        // become owner (QA security fix 2026-12-23: first-touch
        // ownership is a takeover door). System/seed actors skip
        // bootstrap entirely; the reconciler owns those.
        var governance = governanceProvider == null ? null
                : governanceProvider.getIfAvailable();
        // Only when the default app actually exists in this tenant
        // (materialised by ensureModel above, or pre-existing):
        // bootstrapping a non-existent app would 404 inside the
        // caller's transaction (e.g. package import deploy).
        boolean defaultAppExists;
        try {
            registry.getApp(tenantId,
                    com.example.spike.design.domain.DesignDefaults
                            .SEED_APP_KEY);
            defaultAppExists = true;
        } catch (com.example.spike.design.api.DesignException e) {
            defaultAppExists = e.getStatus() != 404;
        }
        if (governance != null && defaultAppExists && actor != null
                && !actor.isBlank() && !"system".equals(actor)) {
            governance.bootstrapConfiguredOwner(tenantId,
                    com.example.spike.design.domain.DesignDefaults
                            .SEED_WORKSPACE_KEY,
                    com.example.spike.design.domain.DesignDefaults
                            .SEED_APP_KEY,
                    "default-app");
        }
    }

    @Override
    public void removeModel(String tenantId, String type, String key) {
        registry.removeModel(tenantId, type, key);
    }
}
