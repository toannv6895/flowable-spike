package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.LdapSearchClient.LdapEntry;
import org.springframework.stereotype.Component;

/**
 * LDAP / Active Directory directory: configurable base DNs, search filters
 * and attribute mapping; group membership from member/memberOf with nested
 * group expansion (in-memory closure). JNDI client does RFC 2696 paged
 * results and AD member range retrieval. Incremental sync uses the AD
 * uSNChanged seam: filter (&(base)(uSNChanged>=watermark)), watermark =
 * max uSN seen; deletions are not visible this way (deleted-objects
 * container needs extra rights), so daily full reconcile tombstones.
 */
@Component
public class LdapDirectoryProvider implements IdentityDirectoryProvider {
    private final DirectoryProperties properties;
    private final LdapSearchClient ldap;

    public LdapDirectoryProvider(DirectoryProperties properties, LdapSearchClient ldap) {
        this.properties = properties;
        this.ldap = ldap;
    }

    @Override public String source() { return DirectoryProperties.TYPE_LDAP; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        DirectoryProperties.Ldap cfg = properties.getLdap();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        Map<String, Set<String>> groupsByUserDn = groupNamesByMemberDn(cfg);
        List<DirectoryUser> users = new ArrayList<>();
        for (LdapEntry entry : userEntries(cfg)) {
            String id = entry.first(cfg.getUserIdAttribute());
            if (id == null) {
                continue;
            }
            Set<String> groups = new LinkedHashSet<>(groupsByUserDn.getOrDefault(entry.dn(), Set.of()));
            entry.all(cfg.getMemberOfAttribute()).forEach(dn -> groups.add(cnOf(dn)));
            users.add(new DirectoryUser(id, entry.dn(),
                    entry.first(cfg.getDisplayNameAttribute()),
                    entry.first(cfg.getEmailAttribute()),
                    entry.first(cfg.getDepartmentAttribute()),
                    entry.first(cfg.getJobTitleAttribute()),
                    isActive(cfg, entry),
                    entry.first(cfg.getManagerAttribute()),
                    List.copyOf(groups), tenant));
        }
        return users;
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        DirectoryProperties.Ldap cfg = properties.getLdap();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        Map<String, String> userIdByDn = new HashMap<>();
        userEntries(cfg).forEach(e -> {
            String id = e.first(cfg.getUserIdAttribute());
            if (id != null) {
                userIdByDn.put(e.dn(), id);
            }
        });
        Map<String, Set<String>> memberDnsByGroup = expandedMemberDns(cfg);
        List<DirectoryGroup> groups = new ArrayList<>();
        for (LdapEntry entry : groupEntries(cfg)) {
            String name = entry.first(cfg.getGroupNameAttribute());
            if (name == null) {
                name = cnOf(entry.dn());
            }
            List<String> members = memberDnsByGroup.getOrDefault(entry.dn(), Set.of()).stream()
                    .map(userIdByDn::get).filter(id -> id != null).sorted().toList();
            groups.add(new DirectoryGroup(name, entry.dn(), name, members, tenant));
        }
        return groups;
    }

    @Override
    public DirectorySnapshot snapshot(String tenantId, String watermark,
                                      boolean fullReconcile) {
        DirectoryProperties.Ldap cfg = properties.getLdap();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        boolean incremental = cfg.isDeltaEnabled() && !fullReconcile
                && watermark != null && watermark.matches("[0-9]+")
                && cfg.getUsnAttribute() != null && !cfg.getUsnAttribute().isBlank();
        if (!incremental) {
            long maxUsn = maxUsn(cfg);
            return new DirectorySnapshot(listUsers(tenant), listGroups(tenant),
                    List.of(), true, maxUsn > 0 ? String.valueOf(maxUsn) : null);
        }
        long since = Long.parseLong(watermark);
        List<LdapEntry> changedUsers = ldap.search(cfg.getUserBaseDn(),
                usnFilter(cfg.getUserFilter(), cfg, since), userAttributes(cfg));
        List<LdapEntry> changedGroups = cfg.getGroupBaseDn() == null
                || cfg.getGroupBaseDn().isBlank() ? List.of()
                : ldap.search(cfg.getGroupBaseDn(),
                        usnFilter(cfg.getGroupFilter(), cfg, since),
                        groupAttributes(cfg));
        long maxUsn = since;
        for (LdapEntry entry : changedUsers) {
            maxUsn = Math.max(maxUsn, usnOf(cfg, entry));
        }
        for (LdapEntry entry : changedGroups) {
            maxUsn = Math.max(maxUsn, usnOf(cfg, entry));
        }
        // Reuse full mapping for changed entries only: membership of a
        // changed group is complete in its member attribute; a changed
        // user's groups come from memberOf + group expansion best effort.
        List<DirectoryUser> allUsers = listUsers(tenant);
        Set<String> changedUserIds = new HashSet<>();
        changedUsers.forEach(e -> {
            String id = e.first(cfg.getUserIdAttribute());
            if (id != null) {
                changedUserIds.add(id);
            }
        });
        List<DirectoryGroup> allGroups = listGroups(tenant);
        Set<String> changedGroupDns = new HashSet<>();
        changedGroups.forEach(e -> changedGroupDns.add(e.dn()));
        return new DirectorySnapshot(
                allUsers.stream().filter(u -> changedUserIds.contains(u.id())).toList(),
                allGroups.stream().filter(g -> changedGroupDns.contains(g.externalId())).toList(),
                List.of(), false, String.valueOf(maxUsn));
    }

    static String usnFilter(String baseFilter, DirectoryProperties.Ldap cfg, long since) {
        String base = baseFilter == null || baseFilter.isBlank()
                ? "(objectClass=*)" : baseFilter.trim();
        return "(&" + base + "(" + cfg.getUsnAttribute() + ">=" + since + "))";
    }

    private long maxUsn(DirectoryProperties.Ldap cfg) {
        if (cfg.getUsnAttribute() == null || cfg.getUsnAttribute().isBlank()) {
            return 0;
        }
        long max = 0;
        try {
            for (LdapEntry entry : ldap.search(cfg.getUserBaseDn(),
                    cfg.getUserFilter(), List.of(cfg.getUsnAttribute()))) {
                max = Math.max(max, usnOf(cfg, entry));
            }
        } catch (RuntimeException e) {
            return 0; // USN not readable: watermark stays unset, full syncs
        }
        return max;
    }

    private long usnOf(DirectoryProperties.Ldap cfg, LdapEntry entry) {
        String value = entry.first(cfg.getUsnAttribute());
        try {
            return value == null ? 0 : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private List<String> userAttributes(DirectoryProperties.Ldap cfg) {
        List<String> attrs = new ArrayList<>(List.of(
                cfg.getUserIdAttribute(), cfg.getDisplayNameAttribute(),
                cfg.getEmailAttribute(), cfg.getDepartmentAttribute(),
                cfg.getJobTitleAttribute(), cfg.getManagerAttribute(),
                cfg.getMemberOfAttribute(), cfg.getAccountControlAttribute()));
        if (cfg.getUsnAttribute() != null && !cfg.getUsnAttribute().isBlank()) {
            attrs.add(cfg.getUsnAttribute());
        }
        return attrs;
    }

    private List<String> groupAttributes(DirectoryProperties.Ldap cfg) {
        List<String> attrs = new ArrayList<>(List.of(
                cfg.getGroupNameAttribute(), cfg.getGroupMemberAttribute()));
        if (cfg.getUsnAttribute() != null && !cfg.getUsnAttribute().isBlank()) {
            attrs.add(cfg.getUsnAttribute());
        }
        return attrs;
    }

    private List<LdapEntry> userEntries(DirectoryProperties.Ldap cfg) {
        return ldap.search(cfg.getUserBaseDn(), cfg.getUserFilter(),
                userAttributes(cfg));
    }

    private List<LdapEntry> groupEntries(DirectoryProperties.Ldap cfg) {
        if (cfg.getGroupBaseDn() == null || cfg.getGroupBaseDn().isBlank()) {
            return List.of();
        }
        return ldap.search(cfg.getGroupBaseDn(), cfg.getGroupFilter(),
                groupAttributes(cfg));
    }

    /** member DN -> group names, expanding nested groups when enabled. */
    private Map<String, Set<String>> groupNamesByMemberDn(DirectoryProperties.Ldap cfg) {
        Map<String, String> nameByGroupDn = new HashMap<>();
        groupEntries(cfg).forEach(g -> nameByGroupDn.put(g.dn(),
                g.first(cfg.getGroupNameAttribute()) == null ? cnOf(g.dn()) : g.first(cfg.getGroupNameAttribute())));
        Map<String, Set<String>> byMember = new HashMap<>();
        expandedMemberDns(cfg).forEach((groupDn, members) -> members.forEach(member ->
                byMember.computeIfAbsent(member, k -> new LinkedHashSet<>()).add(nameByGroupDn.get(groupDn))));
        return byMember;
    }

    /** group DN -> transitive member DNs (cycle-safe closure over member attribute). */
    private Map<String, Set<String>> expandedMemberDns(DirectoryProperties.Ldap cfg) {
        Map<String, List<String>> direct = new HashMap<>();
        groupEntries(cfg).forEach(g -> direct.put(g.dn(), g.all(cfg.getGroupMemberAttribute())));
        Map<String, Set<String>> expanded = new HashMap<>();
        direct.keySet().forEach(groupDn -> expanded.put(groupDn,
                expand(groupDn, direct, cfg.isNestedGroups(), new HashSet<>())));
        return expanded;
    }

    private Set<String> expand(String groupDn, Map<String, List<String>> direct,
                               boolean nested, Set<String> visiting) {
        Set<String> members = new LinkedHashSet<>();
        if (!visiting.add(groupDn)) {
            return members;
        }
        for (String member : direct.getOrDefault(groupDn, List.of())) {
            if (nested && direct.containsKey(member)) {
                members.addAll(expand(member, direct, nested, visiting));
            } else {
                members.add(member);
            }
        }
        visiting.remove(groupDn);
        return members;
    }

    private boolean isActive(DirectoryProperties.Ldap cfg, LdapEntry entry) {
        String control = cfg.getAccountControlAttribute() == null
                ? null : entry.first(cfg.getAccountControlAttribute());
        if (control == null) {
            return true;
        }
        try {
            return (Long.parseLong(control.trim()) & 0x2L) == 0; // AD ACCOUNTDISABLE
        } catch (NumberFormatException e) {
            return true;
        }
    }

    static String cnOf(String dn) {
        if (dn == null) {
            return null;
        }
        String first = dn.split(",", 2)[0].trim();
        int eq = first.indexOf('=');
        return eq < 0 ? first : first.substring(eq + 1).trim();
    }
}
