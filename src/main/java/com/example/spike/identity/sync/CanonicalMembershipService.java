package com.example.spike.identity.sync;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

/**
 * Read side of the canonical user/group/role read-model. Work candidate
 * matching, login/refresh session groups and deploy validation union
 * these memberships with token/session claims, so an IdP group change
 * takes effect after one sync cycle without re-login.
 */
@Service
public class CanonicalMembershipService {
    private final GroupMemberRepository members;
    private final CanonicalGroupRepository groups;

    public CanonicalMembershipService(GroupMemberRepository members,
                                      CanonicalGroupRepository groups) {
        this.members = members;
        this.groups = groups;
    }

    public Set<String> groupsForUser(String tenantId, String userId) {
        return keysForUser(tenantId, userId, CanonicalGroup.KIND_GROUP);
    }

    public Set<String> rolesForUser(String tenantId, String userId) {
        return keysForUser(tenantId, userId, CanonicalGroup.KIND_ROLE);
    }

    /** Groups + roles: the effective authority set for a user. */
    public Set<String> authoritiesForUser(String tenantId, String userId) {
        Set<String> all = new LinkedHashSet<>(groupsForUser(tenantId, userId));
        all.addAll(rolesForUser(tenantId, userId));
        return all;
    }

    private Set<String> keysForUser(String tenantId, String userId, String kind) {
        if (userId == null || userId.isBlank()) {
            return Set.of();
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        Set<String> activeKeys = new LinkedHashSet<>();
        var defs = groups.findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(tenant);
        if (defs != null) {
            defs.stream().filter(g -> kind.equals(g.getKind()))
                    .forEach(g -> activeKeys.add(g.getGroupKey()));
        }
        Set<String> result = new LinkedHashSet<>();
        var rows = members.findByTenantIdAndUserId(tenant, userId);
        for (GroupMember member : rows == null ? List.<GroupMember>of() : rows) {
            if (kind.equals(member.getKind())
                    && activeKeys.contains(member.getGroupKey())) {
                result.add(member.getGroupKey());
            }
        }
        return result;
    }

    public List<String> membersOf(String tenantId, String kind, String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        var rows = members.findByTenantIdAndKindAndGroupKey(tenant, kind, groupKey);
        return rows == null ? List.of() : rows.stream()
                .map(GroupMember::getUserId).distinct().sorted().toList();
    }

    /** Active canonical group/role definition, or null. */
    public CanonicalGroup findGroup(String tenantId, String kind, String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        if (groupKey == null || groupKey.isBlank()) {
            return null;
        }
        return groups.findByTenantIdAndKindAndGroupKey(tenant, kind, groupKey.trim())
                .filter(CanonicalGroup::isActive).orElse(null);
    }

    /** All active canonical group/role definitions of the tenant. */
    public List<CanonicalGroup> listGroups(String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        var rows = groups.findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(tenant);
        return rows == null ? List.of() : rows;
    }

    public boolean groupExists(String tenantId, String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        return groups.findByTenantIdAndKindAndGroupKey(
                tenant, CanonicalGroup.KIND_GROUP, groupKey)
                .map(CanonicalGroup::isActive).orElse(false);
    }
}
