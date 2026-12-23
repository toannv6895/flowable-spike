package com.example.spike.workspaceapp.application;

import java.util.List;
import java.util.Set;

import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;

/**
 * Who may see a Workspace App and its pages. Empty access lists mean every
 * user in the tenant (the Enterprise behaviour observed on the demo,
 * where the sample apps/pages declare empty access); a non-empty app
 * list passes when the user is named or shares a group, and a
 * non-empty page list passes on a shared group.
 */
public final class WorkspaceAppAccessPolicy {

    private WorkspaceAppAccessPolicy() {
    }

    public static boolean canSeeApp(WorkspaceAppConfigEntity config, List<String> usersAccess,
                                    List<String> groupsAccess, String userId,
                                    Set<String> groups) {
        if (!config.isEnabled()) {
            return false;
        }
        if (usersAccess.isEmpty() && groupsAccess.isEmpty()) {
            return true;
        }
        if (userId != null && usersAccess.contains(userId)) {
            return true;
        }
        return intersects(groupsAccess, groups);
    }

    public static boolean canSeePage(WorkspaceAppPageMount mount, Set<String> groups) {
        return mount.accessPermissions().isEmpty()
                || intersects(mount.accessPermissions(), groups);
    }

    private static boolean intersects(List<String> allowed, Set<String> groups) {
        if (groups == null || groups.isEmpty()) {
            return false;
        }
        for (String group : allowed) {
            if (groups.contains(group)) {
                return true;
            }
        }
        return false;
    }
}
