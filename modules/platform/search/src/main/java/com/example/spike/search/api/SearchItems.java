package com.example.spike.search.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Permission-filtered indexed work items for query execution
 * (step 6c, DL-6-9). Visibility filtering happens inside, before
 * the caller counts or aggregates, so totals never leak hidden
 * items. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (query only).
 */
public interface SearchItems {

    /**
     * {@code customFields} carries model-extractor custom fields as
     * {@code field -> {value, analyzer}} maps (B8; plain maps so
     * consumers stay on the api surface), {@code analyzers} the
     * field -> analyzer view of the same data.
     */
    record Item(String tenantId, String type, String id,
                String definitionKey, String name,
                String businessKey, String businessStatus,
                String state, String status, String assignee,
                String owner, String startedBy, String scopeType,
                Map<String, Object> variables, Instant startTime,
                Instant endTime,
                Map<String, Map<String, Object>> customFields,
                Map<String, String> analyzers) {

        public Item {
            customFields = customFields == null
                    ? Map.of() : Map.copyOf(customFields);
            analyzers = analyzers == null
                    ? Map.of() : Map.copyOf(analyzers);
        }

        /** Legacy shape without custom fields. */
        public Item(String tenantId, String type, String id,
                    String definitionKey, String name,
                    String businessKey, String businessStatus,
                    String state, String status, String assignee,
                    String owner, String startedBy, String scopeType,
                    Map<String, Object> variables, Instant startTime,
                    Instant endTime) {
            this(tenantId, type, id, definitionKey, name, businessKey,
                    businessStatus, state, status, assignee, owner,
                    startedBy, scopeType, variables, startTime,
                    endTime, Map.of(), Map.of());
        }
    }

    /**
     * Visible items of the given types in the tenant, newest start
     * first. Reads never backfill synchronously: a tenant with
     * engine data but an empty index returns no items until an
     * explicit admin rebuild runs.
     */
    List<Item> visibleItems(String tenant, String userId,
                            Set<String> groups, Set<String> types);
}
