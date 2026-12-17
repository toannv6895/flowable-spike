package com.example.spike.identity.directory;

import java.util.List;

/** Normalized directory entries shared by every provider (Graph/LDAP/SCIM/local). */
public final class DirectoryModel {
    private DirectoryModel() {}

    /**
     * @param id stable business id used for assignment (UPN / sAMAccountName / userName)
     * @param externalId immutable IdP object id (Graph object id, LDAP DN, SCIM id)
     * @param managerExternalId externalId (or DN) of the manager, resolved at sync time
     * @param groups group keys the user belongs to (best effort per provider)
     */
    public record DirectoryUser(String id, String externalId, String displayName, String email,
                                String department, String jobTitle, boolean active,
                                String managerExternalId, List<String> groups, String tenantId) {
        public DirectoryUser {
            groups = groups == null ? List.of() : List.copyOf(groups);
            displayName = displayName == null || displayName.isBlank() ? id : displayName;
        }
    }

    public record DirectoryGroup(String id, String externalId, String displayName,
                                 List<String> memberIds, String tenantId) {
        public DirectoryGroup {
            memberIds = memberIds == null ? List.of() : List.copyOf(memberIds);
            displayName = displayName == null || displayName.isBlank() ? id : displayName;
        }
    }
}
