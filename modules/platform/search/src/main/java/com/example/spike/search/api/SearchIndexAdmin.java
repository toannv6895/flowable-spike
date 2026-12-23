package com.example.spike.search.api;

import java.util.Map;

/**
 * Privileged search index administration (step 6c, DL-6-9): the
 * caller gates permission and tenant before calling. Consumer
 * modules are allowlisted in ArchitectureRatchetTest (hub only).
 */
public interface SearchIndexAdmin {

    Map<String, Object> status(String tenantId);

    /**
     * Safe full rebuild: upsert-first / delete-stale-after under the
     * per-tenant DB claim. When another index job already holds the
     * tenant claim the returned job has status {@code conflict}
     * (callers map it to 409; no exception crosses the module edge).
     */
    Map<String, Object> rebuild(String tenantId);

    /**
     * Admin purge under the same claim: replay leftover dirty rows,
     * delete orphan variable/participant rows. Never deletes index
     * items (retention of completed/deleted history is policy, not
     * purge) and never empties the serving index.
     */
    Map<String, Object> purge(String tenantId);
}
