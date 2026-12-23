package com.example.spike.form.api;

/**
 * Driven port (step 4): form registers deployed definitions in the
 * design registry without depending on design. Only the owning
 * module (form) and the adapter module (design) may reference this
 * port; ArchitectureRatchetTest enforces the allowlist. Registration
 * is synchronous in the deploy/delete transaction: the adapter joins
 * it (no new transaction, no swallowed errors), so Design sees the
 * model immediately after deploy and loses it immediately after
 * delete, and a registry failure rolls the deploy back.
 */
public interface ModelRegistryPort {

    String TYPE_FORM = "form";

    void ensureModel(String tenantId, String type, String key, String name,
                     String actor);

    void removeModel(String tenantId, String type, String key);
}
