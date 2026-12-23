package com.example.spike.search.api;

import java.util.Map;

/**
 * Privileged search index administration (step 6c, DL-6-9): the
 * caller gates permission and tenant before calling. Consumer
 * modules are allowlisted in ArchitectureRatchetTest (hub only).
 */
public interface SearchIndexAdmin {

    Map<String, Object> status(String tenantId);

    Map<String, Object> rebuild(String tenantId);
}
