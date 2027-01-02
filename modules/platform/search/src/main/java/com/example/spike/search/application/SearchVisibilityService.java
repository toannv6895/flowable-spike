package com.example.spike.search.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.security.api.AbacModels.ResourceContext;
import org.springframework.stereotype.Service;
import com.example.spike.security.api.SecurityPolicies;

/**
 * Permission filtering over indexed items, applied before any count
 * or aggregation so totals never leak hidden items. Mirrors Work
 * semantics: no security policy on the item goes through the Q1
 * no-policy gate (warn allows + counts, enforce hides); with a
 * policy, the fine {@code <type>.view} permission
 * decides against the relations snapshotted at index time. Effective
 * groups union header groups, canonical membership and assignment
 * virtual groups, like {@code WorkTaskService}.
 */
@Service
public class SearchVisibilityService {

    private final SecurityPolicies securityPolicies;
    private final CanonicalMembership membership;
    private final AssignmentTargets assignmentTargets;

    public SearchVisibilityService(SecurityPolicies securityPolicies,
                                   CanonicalMembership membership,
                                   AssignmentTargets assignmentTargets) {
        this.securityPolicies = securityPolicies;
        this.membership = membership;
        this.assignmentTargets = assignmentTargets;
    }

    public Set<String> effectiveGroups(String tenantId, String userId,
                                       Set<String> groups) {
        Set<String> effective = new LinkedHashSet<>(
                groups == null ? Set.of() : groups);
        effective.addAll(membership.authoritiesForUser(tenantId, userId));
        effective.addAll(
                assignmentTargets.virtualGroupsForUser(tenantId, userId));
        return effective;
    }

    public boolean canView(String tenantId, String userId,
                           Set<String> effectiveGroups,
                           SearchIndexItem item) {
        if (item.policyKeys() == null || item.policyKeys().isEmpty()) {
            return securityPolicies.noPolicyAllows(tenantId, userId,
                    item.type() + ".view");
        }
        return securityPolicies.allowsPermission(tenantId, userId,
                effectiveGroups, item.policyKeys(),
                item.type() + ".view", resource(item));
    }

    public List<SearchIndexItem> visible(String tenantId, String userId,
                                         Set<String> groups,
                                         List<SearchIndexItem> items) {
        Set<String> effective = effectiveGroups(tenantId, userId, groups);
        return items.stream()
                .filter(item -> canView(tenantId, userId, effective, item))
                .toList();
    }

    private ResourceContext resource(SearchIndexItem item) {
        String owner = item.owner() != null ? item.owner()
                : text(item, "owner", "caseOwner");
        String assignee = item.assignee() != null ? item.assignee()
                : text(item, "assignee", "caseAssignee");
        return new ResourceContext(item.type(), item.id(),
                item.definitionKey(), owner, assignee,
                item.candidateUsers(), item.candidateGroups(),
                item.participants(), item.watchers(), item.startedBy(),
                item.variables(), item.policyKeys());
    }

    private String text(SearchIndexItem item, String... names) {
        for (String name : names) {
            Object value = item.variables().get(name);
            if (value instanceof String text && !text.isBlank()) {
                return text.trim();
            }
        }
        return null;
    }
}
