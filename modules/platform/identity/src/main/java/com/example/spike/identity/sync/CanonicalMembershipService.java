package com.example.spike.identity.sync;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.identity.api.GroupMembers;
import org.springframework.stereotype.Service;

/**
 * Read side of the canonical user/group/role read-model. Work candidate
 * matching, login/refresh session groups and deploy validation union
 * these memberships with token/session claims, so an IdP group change
 * takes effect after one sync cycle without re-login.
 */
@Service
public class CanonicalMembershipService
        implements CanonicalMembership, GroupMembers {
    private final GroupMemberRepository members;
    private final CanonicalGroupRepository groups;
    private IdentitySeenUserRepository seenUsers;
    /** Chống ghi DB mỗi request: tenant\0user -> csv + mốc ghi. */
    private final ConcurrentHashMap<String, SeenStamp> seenStamps =
            new ConcurrentHashMap<>();

    private record SeenStamp(String authoritiesCsv, long atMillis) {
    }

    public CanonicalMembershipService(GroupMemberRepository members,
                                      CanonicalGroupRepository groups) {
        this.members = members;
        this.groups = groups;
    }

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setSeenUsers(IdentitySeenUserRepository seenUsers) {
        this.seenUsers = seenUsers;
    }

    private static String tenantOf(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? "default" : tenantId.trim();
    }

    /**
     * Ghi danh tính IdP vừa xác thực (ghi đè authority lần
     * trước). Cùng authority trong 60 giây thì bỏ qua để
     * request thường không chạm DB ghi; authority đổi là ghi
     * ngay. Lỗi ghi không được chặn đăng nhập — caller bọc
     * try/catch, ở đây chỉ ném để caller log.
     */
    @Override
    @org.springframework.transaction.annotation.Transactional
    public void recordSeenIdentity(String tenantId, String userId,
                                   Collection<String> authorities) {
        if (seenUsers == null || userId == null
                || userId.isBlank()) {
            return;
        }
        String tenant = tenantOf(tenantId);
        String user = userId.trim();
        TreeSet<String> normalized = new TreeSet<>();
        if (authorities != null) {
            for (String authority : authorities) {
                if (authority == null || authority.isBlank()) {
                    continue;
                }
                String value = authority.trim();
                if (value.length() <= 255
                        && !value.contains(",")) {
                    normalized.add(value);
                }
            }
        }
        String csv = String.join(",", normalized);
        if (csv.length() > 4000) {
            csv = csv.substring(0, 4000);
            int cut = csv.lastIndexOf(',');
            csv = cut < 0 ? "" : csv.substring(0, cut);
        }
        String stampKey = tenant + "\0" + user;
        long now = System.currentTimeMillis();
        SeenStamp stamp = seenStamps.get(stampKey);
        if (stamp != null && stamp.authoritiesCsv().equals(csv)
                && now - stamp.atMillis() < 60_000) {
            return;
        }
        IdentitySeenUser row = seenUsers
                .findByTenantIdAndUserId(tenant, user)
                .orElseGet(() -> {
                    IdentitySeenUser created =
                            new IdentitySeenUser();
                    created.setTenantId(tenant);
                    created.setUserId(user);
                    return created;
                });
        row.setAuthoritiesCsv(csv);
        row.setLastSeenAt(Instant.now());
        seenUsers.save(row);
        seenStamps.put(stampKey, new SeenStamp(csv, now));
    }

    @Override
    public Set<String> seenAuthorities(String tenantId,
                                       String userId) {
        if (seenUsers == null || userId == null
                || userId.isBlank()) {
            return null;
        }
        return seenUsers.findByTenantIdAndUserId(
                        tenantOf(tenantId), userId.trim())
                .map(row -> {
                    Set<String> result = new LinkedHashSet<>();
                    String csv = row.getAuthoritiesCsv();
                    if (csv != null && !csv.isBlank()) {
                        for (String value : csv.split(",")) {
                            if (!value.isBlank()) {
                                result.add(value.trim());
                            }
                        }
                    }
                    return result;
                }).orElse(null);
    }

    @Override
    public java.util.List<String> seenUsers(String tenantId) {
        if (seenUsers == null) {
            return java.util.List.of();
        }
        return seenUsers.findByTenantIdOrderByUserIdAsc(
                        tenantOf(tenantId)).stream()
                .map(IdentitySeenUser::getUserId).toList();
    }

    @Override
    public boolean userKnown(String tenantId, String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        if (seenAuthorities(tenantId, userId) != null) {
            return true;
        }
        var rows = members.findByTenantIdAndUserId(
                tenantOf(tenantId), userId.trim());
        return rows != null && !rows.isEmpty();
    }

    @Override
    public Set<String> groupsForUser(String tenantId, String userId) {
        return keysForUser(tenantId, userId, CanonicalGroup.KIND_GROUP);
    }

    @Override
    public Set<String> rolesForUser(String tenantId, String userId) {
        return keysForUser(tenantId, userId, CanonicalGroup.KIND_ROLE);
    }

    /** Groups + roles: the effective authority set for a user. */
    @Override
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

    @Override
    public List<String> membersOf(String tenantId, String kind, String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        var rows = members.findByTenantIdAndKindAndGroupKey(tenant, kind, groupKey);
        return rows == null ? List.of() : rows.stream()
                .map(GroupMember::getUserId).distinct().sorted().toList();
    }

    /** Active canonical group/role definition, or null. */
    @Override
    public GroupView findGroup(String tenantId, String kind, String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        if (groupKey == null || groupKey.isBlank()) {
            return null;
        }
        return groups.findByTenantIdAndKindAndGroupKey(tenant, kind, groupKey.trim())
                .filter(CanonicalGroup::isActive)
                .map(CanonicalMembershipService::toView).orElse(null);
    }

    @Override
    public GroupView findGroupIncludingInactive(String tenantId,
                                                String kind,
                                                String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        if (groupKey == null || groupKey.isBlank()) {
            return null;
        }
        return groups.findByTenantIdAndKindAndGroupKey(tenant, kind,
                        groupKey.trim())
                .map(CanonicalMembershipService::toView).orElse(null);
    }

    /** All active canonical group/role definitions of the tenant. */
    @Override
    public List<GroupView> listGroups(String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        var rows = groups.findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(tenant);
        return rows == null ? List.of()
                : rows.stream().map(CanonicalMembershipService::toView).toList();
    }

    private static GroupView toView(CanonicalGroup group) {
        return new GroupView(group.getKind(), group.getGroupKey(),
                group.getDisplayName(), group.getSource(), group.isActive());
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public boolean ensureGroup(String tenantId, String groupKey,
                               String displayName) {
        String tenant = tenantOf(tenantId);
        String key = groupKey == null ? "" : groupKey.trim();
        if (key.isBlank()) {
            return false;
        }
        var existing = groups
                .findByTenantIdAndKindAndGroupKey(tenant,
                        CanonicalGroup.KIND_GROUP, key);
        if (existing.isPresent()) {
            return existing.get().isActive();
        }
        CanonicalGroup group = new CanonicalGroup();
        group.setTenantId(tenant);
        group.setKind(CanonicalGroup.KIND_GROUP);
        group.setGroupKey(key);
        group.setSource("template");
        group.setDisplayName(displayName == null
                || displayName.isBlank() ? key : displayName.trim());
        group.setActive(true);
        groups.save(group);
        return true;
    }

    public boolean groupExists(String tenantId, String groupKey) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
        return groups.findByTenantIdAndKindAndGroupKey(
                tenant, CanonicalGroup.KIND_GROUP, groupKey)
                .map(CanonicalGroup::isActive).orElse(false);
    }

    /** Repository-order member ids, no distinct/sort (notification read). */
    @Override
    public List<String> members(String tenantId, String kind, String groupKey) {
        var rows = members.findByTenantIdAndKindAndGroupKey(tenantId, kind,
                groupKey);
        return rows == null ? List.of()
                : rows.stream().map(GroupMember::getUserId).toList();
    }
}
