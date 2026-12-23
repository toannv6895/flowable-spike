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

    record Item(String tenantId, String type, String id,
                String definitionKey, String name,
                String businessKey, String businessStatus,
                String state, String status, String assignee,
                String owner, String startedBy, String scopeType,
                Map<String, Object> variables, Instant startTime,
                Instant endTime) {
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
