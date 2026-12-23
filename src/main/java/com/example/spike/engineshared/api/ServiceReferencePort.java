package com.example.spike.engineshared.api;

/**
 * Driven port (step 7c outbound inversion): BPMN validation
 * asks whether a referenced service-registry definition exists
 * in the tenant, without depending on the platform
 * serviceregistry module. Only the owning module (modeling)
 * and the adapter module (serviceregistry) may reference this
 * port; ArchitectureRatchetTest enforces the allowlist.
 * Home is {@code engineshared.api}; step 7d moves this
 * port to {@code engineshared.api} unchanged (integrator may
 * fold it into the reference catalog's service kind there).
 *
 * <p>Semantics are the existence read the validator ran
 * before: exact tenant, no tenant defaulting (a blank or null
 * tenant matches no row), latest-version row presence only —
 * no definition JSON parsing, so a corrupt stored definition
 * still counts as existing, and no seed materialisation or
 * other write (BPMN validate never writes). The structural
 * (hand-built, no port wired) validator keeps skipping the
 * check in the validator itself, as today. Exceptions
 * propagate unchanged.
 */
public interface ServiceReferencePort {

    boolean exists(String tenantId, String key);
}
