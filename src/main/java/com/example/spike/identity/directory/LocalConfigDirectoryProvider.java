package com.example.spike.identity.directory;

import java.util.List;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.domain.IdentityDefaults;
import org.springframework.stereotype.Component;

/** spike.identity.users/groups config with seed fallback (previous behaviour, now a provider). */
@Component
public class LocalConfigDirectoryProvider implements IdentityDirectoryProvider {
    private final IdentityProperties properties;

    public LocalConfigDirectoryProvider(IdentityProperties properties) {
        this.properties = properties;
    }

    @Override public String source() { return DirectoryProperties.TYPE_LOCAL; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        String tenant = effective(tenantId);
        List<IdentityProperties.User> configured = properties.getUsers().stream()
                .filter(u -> u.getId() != null && !u.getId().isBlank()).toList();
        List<IdentityProperties.User> users = configured.isEmpty()
                ? IdentityDefaults.SEED_USERS.stream()
                        .map(u -> new IdentityProperties.User(u.id(), u.label(), u.email(), u.groups(), u.tenantId()))
                        .toList()
                : configured;
        return users.stream()
                .filter(u -> tenant.equals(effective(u.getTenantId())))
                .map(u -> new DirectoryUser(u.getId(), u.getId(), u.getLabel(), u.getEmail(),
                        null, null, true, null, u.getGroups(), effective(u.getTenantId())))
                .toList();
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        String tenant = effective(tenantId);
        List<IdentityProperties.Group> configured = properties.getGroups().stream()
                .filter(g -> g.getId() != null && !g.getId().isBlank()).toList();
        List<IdentityProperties.Group> groups = configured.isEmpty()
                ? IdentityDefaults.SEED_GROUPS.stream()
                        .map(g -> new IdentityProperties.Group(g.id(), g.label(), g.tenantId())).toList()
                : configured;
        return groups.stream()
                .filter(g -> tenant.equals(effective(g.getTenantId())))
                .map(g -> new DirectoryGroup(g.getId(), g.getId(), g.getLabel(), List.of(), effective(g.getTenantId())))
                .toList();
    }

    public static String effective(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? IdentityDefaults.DEFAULT_TENANT : tenantId;
    }
}
