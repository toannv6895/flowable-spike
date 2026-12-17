package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.LdapSearchClient.LdapEntry;
import org.springframework.stereotype.Component;

/**
 * LDAP / Active Directory directory: configurable base DNs, search filters
 * and attribute mapping; group membership from member/memberOf with nested
 * group expansion best effort (in-memory closure; AD range retrieval and
 * LDAP paging are partial — see docs/identity-directory-status.md).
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

    private List<LdapEntry> userEntries(DirectoryProperties.Ldap cfg) {
        return ldap.search(cfg.getUserBaseDn(), cfg.getUserFilter(), List.of(
                cfg.getUserIdAttribute(), cfg.getDisplayNameAttribute(), cfg.getEmailAttribute(),
                cfg.getDepartmentAttribute(), cfg.getJobTitleAttribute(), cfg.getManagerAttribute(),
                cfg.getMemberOfAttribute(), cfg.getAccountControlAttribute()));
    }

    private List<LdapEntry> groupEntries(DirectoryProperties.Ldap cfg) {
        if (cfg.getGroupBaseDn() == null || cfg.getGroupBaseDn().isBlank()) {
            return List.of();
        }
        return ldap.search(cfg.getGroupBaseDn(), cfg.getGroupFilter(), List.of(
                cfg.getGroupNameAttribute(), cfg.getGroupMemberAttribute()));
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
