package com.example.spike.design.api;

import java.util.Set;

/**
 * Driven port (step 6b B5): app-permission gate Design calls
 * before mutating an app, implemented by governance. Identity
 * crosses as primitives so the port does not leak the modeling
 * identity type; denial audit and the 403 error shape are
 * governance's, unchanged. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (design, governance).
 */
public interface AppPermissionPort {

    String VIEW = "view";
    String EDIT = "edit";
    String DEPLOY = "deploy";
    String ERR_APPROVAL_REQUIRED = "GOVERNANCE_APPROVAL_REQUIRED";

    void requireAppPermission(String tenant, String user,
                              Set<String> groups, String workspaceKey,
                              String appKey, String permission);

    boolean approvalRequired(String tenant, String workspaceKey,
                             String appKey);
}
