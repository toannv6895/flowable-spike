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

    /**
     * Explicit owner bootstrap at app create/import: no-op when
     * the app already has any assignment; otherwise the caller
     * becomes owner-admin (audited). Idempotent and race-safe.
     */
    void bootstrapOwner(String tenant, String user,
                        Set<String> groups, String workspaceKey,
                        String appKey, String source);

    /**
     * Owner bootstrap for an app nobody explicitly created (the
     * default app materialised by model registration): the owner
     * is the configured legacy-app-owner subject (default
     * group:admin), never the first actor to touch the app —
     * first-touch ownership would be a takeover door for every
     * unassigned app. No-op when any assignment exists; audited
     * with the given source. Idempotent and race-safe.
     */
    void bootstrapConfiguredOwner(String tenant, String workspaceKey,
                                  String appKey, String source);

    /**
     * Non-auditing permission probe for list filtering (a filtered
     * app is not a denied access; no DENY audit row). Unknown app
     * keeps the 404 of the underlying workspace resolution.
     */
    boolean hasAppPermission(String tenant, String user,
                             Set<String> groups, String workspaceKey,
                             String appKey, String permission);
}
