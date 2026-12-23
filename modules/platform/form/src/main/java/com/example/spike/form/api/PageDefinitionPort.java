package com.example.spike.form.api;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Driven port (step 4): form asks page about page definitions
 * without depending on page. Only the owning module (form) and the
 * adapter module (page) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist.
 *
 * <p>Semantics differ per method, exactly as the code this replaces:
 * {@code getRequired} throws when the page does not exist (the
 * attachment resolver then rethrows the original form error);
 * {@code definitionJson} and {@code latestDefinitionJsons} return raw
 * JSON (or null / skip) so the component-permission check keeps its
 * fail-closed null-on-missing-or-broken-JSON behaviour — the adapter
 * must not parse, normalise the tenant, or throw for broken JSON.
 */
public interface PageDefinitionPort {

    JsonNode getRequired(String tenantId, String key);

    /** Raw latest definition JSON in the exact tenant, or null. */
    String definitionJson(String tenantId, String key);

    /**
     * Raw latest definition JSON per page key in the exact tenant,
     * ordered pageKey asc, version desc, deduped to the latest.
     */
    List<String> latestDefinitionJsons(String tenantId);
}
