package com.example.spike.governance.api;

import java.util.Set;

/**
 * App-permission gate for workspace-app config (step 6b B5
 * contract). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (governance, workspaceapp). Denial
 * audit and the 403 error shape are governance's, unchanged.
 */
public interface GovernanceAccess {

    String VIEW = "view";
    String EDIT = "edit";

    void requireAppPermission(String tenant, String user,
                              Set<String> groups, String workspaceKey,
                              String appKey, String permission);
}
