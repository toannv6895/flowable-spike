package com.example.spike.identity.directory;

import java.util.List;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.scim.ScimGroupRepository;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.springframework.stereotype.Component;

/**
 * Directory read from the SCIM-provisioned read model (type=scim): users
 * from Org UserProfile rows with source=scim, groups from ScimGroup rows.
 */
@Component
public class ScimManagedDirectoryProvider implements IdentityDirectoryProvider {
    private final UserProfileRepository profiles;
    private final ScimGroupRepository groups;

    public ScimManagedDirectoryProvider(UserProfileRepository profiles, ScimGroupRepository groups) {
        this.profiles = profiles;
        this.groups = groups;
    }

    @Override public String source() { return DirectoryProperties.TYPE_SCIM; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return profiles.findByTenantIdAndSource(tenant, DirectoryProperties.TYPE_SCIM).stream()
                .map(p -> new DirectoryUser(p.getUserId(), p.getExternalId(), p.getDisplayName(),
                        p.getEmail(), p.getDepartment(), p.getJobTitle(), p.isActive(),
                        p.getManagerUserId(), groupNamesOf(tenant, p.getUserId()), tenant))
                .toList();
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return groups.findByTenantIdOrderByDisplayNameAsc(tenant).stream()
                .map(g -> new DirectoryGroup(g.getDisplayName(), g.getExternalId(),
                        g.getDisplayName(), List.copyOf(g.getMemberUserIds()), tenant))
                .toList();
    }

    private List<String> groupNamesOf(String tenant, String userId) {
        return groups.findByTenantIdOrderByDisplayNameAsc(tenant).stream()
                .filter(g -> g.getMemberUserIds().contains(userId))
                .map(g -> g.getDisplayName()).toList();
    }
}
