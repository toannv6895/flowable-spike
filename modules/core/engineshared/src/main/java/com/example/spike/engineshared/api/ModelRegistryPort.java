package com.example.spike.engineshared.api;

/**
 * Driven port (step 7c, cluster B): a model saved through the
 * modeling API registers itself in the design registry (Design
 * home / Ctrl+K) without modeling depending on the design module.
 * Only the owning module (modeling) and the adapter module (design)
 * may reference this port; ArchitectureRatchetTest enforces the
 * allowlist. Same shape as the form/page {@code ModelRegistryPort}
 * ports (step 4), narrowed to the one operation modeling measures:
 * no remove capability is granted.
 *
 * <p>Registration is synchronous: the adapter joins the caller's
 * transaction (no new transaction, no swallowed errors), so Design
 * sees the model immediately after save and a registry failure
 * propagates exactly as before the port.
 */
public interface ModelRegistryPort {

    void ensureModel(String tenantId, String type, String key,
                     String name, String actor);
}
