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
                                String managerExternalId, List<String> groups, String tenantId,
                                List<String> roles) {
        public DirectoryUser {
            groups = groups == null ? List.of() : List.copyOf(groups);
            roles = roles == null ? List.of() : List.copyOf(roles);
            displayName = displayName == null || displayName.isBlank() ? id : displayName;
        }
        public DirectoryUser(String id, String externalId, String displayName, String email,
                             String department, String jobTitle, boolean active,
                             String managerExternalId, List<String> groups, String tenantId) {
            this(id, externalId, displayName, email, department, jobTitle, active,
                    managerExternalId, groups, tenantId, List.of());
        }
    }

    /** Role = permission bundle, kept apart from group = work queue. */
    public record DirectoryRole(String id, String externalId, String displayName,
                                List<String> memberIds, String tenantId) {
        public DirectoryRole {
            memberIds = memberIds == null ? List.of() : List.copyOf(memberIds);
            displayName = displayName == null || displayName.isBlank() ? id : displayName;
        }
    }

    /**
     * One adapter fetch, staged before apply. {@code complete=false} means
     * incremental/partial: missing entries must NOT be tombstoned.
     * {@code watermark} is the adapter delta token stored after a
     * successful apply only.
     */
    public record DirectorySnapshot(List<DirectoryUser> users, List<DirectoryGroup> groups,
                                    List<DirectoryRole> roles, boolean complete,
                                    String watermark,
                                    List<String> deletedUserExternalIds,
                                    List<String> deletedGroupExternalIds) {
        public DirectorySnapshot {
            users = users == null ? List.of() : List.copyOf(users);
            groups = groups == null ? List.of() : List.copyOf(groups);
            roles = roles == null ? List.of() : List.copyOf(roles);
            deletedUserExternalIds = deletedUserExternalIds == null
                    ? List.of() : List.copyOf(deletedUserExternalIds);
            deletedGroupExternalIds = deletedGroupExternalIds == null
                    ? List.of() : List.copyOf(deletedGroupExternalIds);
        }
        public DirectorySnapshot(List<DirectoryUser> users, List<DirectoryGroup> groups,
                                 List<DirectoryRole> roles, boolean complete,
                                 String watermark) {
            this(users, groups, roles, complete, watermark, List.of(), List.of());
        }
        public static DirectorySnapshot full(List<DirectoryUser> users,
                                             List<DirectoryGroup> groups) {
            return new DirectorySnapshot(users, groups, List.of(), true, null);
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
