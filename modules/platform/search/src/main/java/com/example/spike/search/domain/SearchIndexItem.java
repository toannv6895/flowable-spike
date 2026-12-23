package com.example.spike.search.domain;

import java.time.Instant;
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
 * only extracted scalar variables.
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
        String searchText,
        Instant startTime,
        Instant endTime,
        Instant dueDate,
        boolean completed,
        boolean deleted,
        Instant indexedAt) {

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
                variables, searchText, startTime,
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
                watchers, policyKeys, newVariables, newSearchText,
                startTime, endTime, dueDate, completed, deleted,
                Instant.now());
    }
}
