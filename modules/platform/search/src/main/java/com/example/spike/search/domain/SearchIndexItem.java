package com.example.spike.search.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One indexed work item (case/process/task) as the read-model stores
 * it. {@code state} keeps the engine-ish value the query rows used
 * (case state / ACTIVE|SUSPENDED|COMPLETED / task state) while
 * {@code status} is the normalized lifecycle used by search/reports
 * filters. Relations and policy keys are snapshotted at index time so
 * permission filtering never scans the engine; {@code variables} holds
 * only extracted scalar variables (legacy allowlist plus model
 * virtual variables, model wins on the same name).
 *
 * <p>{@code customFields} holds model-extractor custom fields
 * (PLAN-20261227 D3) with analyzer + extractor provenance for
 * typed persistence and scrub; {@code analyzers} is the derived
 * field-name → analyzer view query code reads. Both are empty for
 * items indexed without a variable-extractor model.
 *
 * <p>{@code virtualProvenance} stamps model-produced virtual
 * variables with their definition (QA D1): scrub deletes only
 * rows stamped with the scrubbed definition's key, so a legacy
 * variable or another definition's same-named target survives.
 * Legacy variables have no entry.
 */
public record SearchIndexItem(
        String tenantId,
        String type,
        String id,
        String definitionKey,
        String definitionName,
        String name,
        String businessKey,
        String businessStatus,
        String state,
        String status,
        String assignee,
        String owner,
        String startedBy,
        String parentId,
        String scopeType,
        List<String> candidateUsers,
        List<String> candidateGroups,
        List<String> participants,
        List<String> watchers,
        Set<String> policyKeys,
        Map<String, Object> variables,
        Map<String, CustomField> customFields,
        Map<String, Provenance> virtualProvenance,
        Map<String, String> analyzers,
        String searchText,
        Instant startTime,
        Instant endTime,
        Instant dueDate,
        boolean completed,
        boolean deleted,
        Instant indexedAt) {

    /**
     * One extracted custom field: typed scalar value (String, Long,
     * Integer, Double, Boolean, Instant or null), its analyzer
     * (keyword/whitespace/standard) and the definition key/version
     * that produced it, so a deploy/delete can scrub exactly that
     * definition's targets.
     */
    public record CustomField(String name, Object value,
                              String analyzer, String extractorKey,
                              int extractorVersion) {
    }

    /** Which definition version produced a virtual variable. */
    public record Provenance(String extractorKey,
                             int extractorVersion) {
    }

    public SearchIndexItem {
        customFields = customFields == null
                ? Map.of() : Map.copyOf(customFields);
        virtualProvenance = virtualProvenance == null
                ? Map.of() : Map.copyOf(virtualProvenance);
        if (analyzers == null || analyzers.isEmpty()) {
            Map<String, String> derived = new LinkedHashMap<>();
            customFields.forEach((field, value) -> {
                if (value.analyzer() != null) {
                    derived.put(field, value.analyzer());
                }
            });
            analyzers = Map.copyOf(derived);
        } else {
            analyzers = Map.copyOf(analyzers);
        }
    }

    /**
     * Pre-model constructor (no custom fields), kept so existing
     * adapter/test call sites compile unchanged; new indexing code
     * uses the canonical constructor.
     */
    public SearchIndexItem(String tenantId, String type, String id,
                           String definitionKey, String definitionName,
                           String name, String businessKey,
                           String businessStatus, String state,
                           String status, String assignee, String owner,
                           String startedBy, String parentId,
                           String scopeType,
                           List<String> candidateUsers,
                           List<String> candidateGroups,
                           List<String> participants,
                           List<String> watchers,
                           Set<String> policyKeys,
                           Map<String, Object> variables,
                           String searchText, Instant startTime,
                           Instant endTime, Instant dueDate,
                           boolean completed, boolean deleted,
                           Instant indexedAt) {
        this(tenantId, type, id, definitionKey, definitionName, name,
                businessKey, businessStatus, state, status, assignee,
                owner, startedBy, parentId, scopeType, candidateUsers,
                candidateGroups, participants, watchers, policyKeys,
                variables, Map.of(), Map.of(), Map.of(), searchText,
                startTime,
                endTime, dueDate, completed, deleted, indexedAt);
    }

    public SearchIndexItem withLifecycle(String newState,
                                         String newStatus,
                                         Instant newEndTime,
                                         boolean newCompleted,
                                         boolean newDeleted) {
        return new SearchIndexItem(tenantId, type, id, definitionKey,
                definitionName, name, businessKey, businessStatus,
                newState != null ? newState : state, newStatus, assignee,
                owner, startedBy, parentId, scopeType, candidateUsers,
                candidateGroups, participants, watchers, policyKeys,
                variables, customFields, virtualProvenance, analyzers,
                searchText, startTime,
                newEndTime != null ? newEndTime : endTime, dueDate,
                newCompleted, newDeleted, Instant.now());
    }

    /** Copy with replaced extracted variables + search text (scrub). */
    public SearchIndexItem withVariables(Map<String, Object> newVariables,
                                         String newSearchText) {
        return new SearchIndexItem(tenantId, type, id, definitionKey,
                definitionName, name, businessKey, businessStatus,
                state, status, assignee, owner, startedBy, parentId,
                scopeType, candidateUsers, candidateGroups, participants,
                watchers, policyKeys, newVariables, customFields,
                virtualProvenance, analyzers, newSearchText,
                startTime, endTime, dueDate, completed, deleted,
                Instant.now());
    }

    /**
     * Copy with replaced variables, custom fields and search text
     * (model-extractor scrub/reindex); analyzers re-derive from the
     * custom fields.
     */
    public SearchIndexItem withExtracted(
            Map<String, Object> newVariables,
            Map<String, CustomField> newCustomFields,
            String newSearchText) {
        return withExtracted(newVariables, newCustomFields,
                virtualProvenance, newSearchText);
    }

    /** Copy with replaced extracted state incl. provenance. */
    public SearchIndexItem withExtracted(
            Map<String, Object> newVariables,
            Map<String, CustomField> newCustomFields,
            Map<String, Provenance> newProvenance,
            String newSearchText) {
        return new SearchIndexItem(tenantId, type, id, definitionKey,
                definitionName, name, businessKey, businessStatus,
                state, status, assignee, owner, startedBy, parentId,
                scopeType, candidateUsers, candidateGroups, participants,
                watchers, policyKeys, newVariables, newCustomFields,
                newProvenance, Map.of(), newSearchText,
                startTime, endTime, dueDate, completed, deleted,
                Instant.now());
    }
}
