package com.example.spike.workspaceapp.domain;

import java.util.List;

/**
 * One page mounted into a Workspace App: the page definition key plus its own
 * runtime url segment, menu label (vi/en), menu order and group
 * restriction (empty = every user who can see the app).
 */
public record WorkspaceAppPageMount(String pageKey, String urlSegment, String labelVi,
                               String labelEn, int order, List<String> accessPermissions) {

    public WorkspaceAppPageMount {
        accessPermissions = accessPermissions == null ? List.of() : List.copyOf(accessPermissions);
    }
}
