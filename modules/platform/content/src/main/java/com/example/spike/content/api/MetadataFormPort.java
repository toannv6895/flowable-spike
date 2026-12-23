package com.example.spike.content.api;

/**
 * Driven port (step 4): content asks whether a metadata form definition
 * exists in a tenant, without depending on form. Only the owning
 * module (content) and the adapter module (form) may reference this
 * port; ArchitectureRatchetTest enforces the allowlist. The adapter
 * queries the form definition repository with the exact tenant, like
 * the check it replaces: no tenant normalisation, no seed side effect.
 */
public interface MetadataFormPort {

    boolean exists(String tenantId, String formKey);
}
