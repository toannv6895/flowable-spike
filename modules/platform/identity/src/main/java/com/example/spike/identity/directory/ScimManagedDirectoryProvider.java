package com.example.spike.identity.directory;

import java.util.List;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.scim.ScimGroupRepository;
import com.example.spike.org.api.OrgProfileSync;
import org.springframework.stereotype.Component;

/**
 * Directory read from the SCIM-provisioned read model (type=scim): users
 * from Org UserProfile rows with source=scim, groups from ScimGroup rows.
 */
@Component
public class ScimManagedDirectoryProvider implements IdentityDirectoryProvider {
    private final OrgProfileSync profiles;
    private final ScimGroupRepository groups;

    public ScimManagedDirectoryProvider(OrgProfileSync profiles, ScimGroupRepository groups) {
        this.profiles = profiles;
        this.groups = groups;
    }

    @Override public String source() { return DirectoryProperties.TYPE_SCIM; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return profiles.profilesBySource(tenant, DirectoryProperties.TYPE_SCIM).stream()
                .map(p -> new DirectoryUser(p.userId(), p.externalId(), p.displayName(),
                        p.email(), p.department(), p.jobTitle(), p.active(),
                        p.effectiveManagerUserId(), groupNamesOf(tenant, p.userId()), tenant))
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
