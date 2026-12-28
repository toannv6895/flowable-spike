package com.example.spike.governance.api;

import java.util.List;

/** Governance vocabulary [own-decision; concepts: docs]. */
public final class GovernanceConstants {
    public static final String VIEW = "view";
    public static final String EDIT = "edit";
    public static final String DEPLOY = "deploy";
    public static final String APPROVE = "approve";
    public static final String ADMIN = "admin";
    public static final List<String> PERMISSIONS =
            List.of(VIEW, EDIT, DEPLOY, APPROVE, ADMIN);
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String DEPLOYED = "DEPLOYED";
    public static final String FAILED = "FAILED";
    public static final String ERR_APPROVAL_REQUIRED =
            "GOVERNANCE_APPROVAL_REQUIRED";
    public static final String ERR_SELF_APPROVAL =
            "GOVERNANCE_SELF_APPROVAL";
    public static final String ERR_NOT_APPROVER =
            "GOVERNANCE_NOT_APPROVER";
    /** App content changed after approval submit; resubmit required. */
    public static final String ERR_SNAPSHOT_STALE =
            "GOVERNANCE_SNAPSHOT_STALE";
    /** Approval list scopes: outstanding = pending, historic = decided. */
    public static final String SCOPE_OUTSTANDING = "outstanding";
    public static final String SCOPE_HISTORIC = "historic";
    public static final String SCOPE_ALL = "all";
    /** Per-model change classification in the revision overview. */
    public static final String MODEL_ADDED = "added";
    public static final String MODEL_MODIFIED = "modified";
    public static final String MODEL_DELETED = "deleted";
    public static final String MODEL_UNCHANGED = "unchanged";
    public static final String ERR_FORBIDDEN = "GOVERNANCE_FORBIDDEN";
    public static final String ERR_INVALID = "GOVERNANCE_INVALID";
    public static final String ERR_NOT_FOUND = "GOVERNANCE_NOT_FOUND";
    public static final String ERR_CONFLICT = "GOVERNANCE_CONFLICT";
    /** Cross-instance promotion package rejected (generic, no oracle). */
    public static final String ERR_PROMOTION_REJECTED =
            "GOVERNANCE_PROMOTION_REJECTED";
    /** Cross-instance promotion send/apply failure at the target. */
    public static final String ERR_PROMOTION_FAILED =
            "GOVERNANCE_PROMOTION_FAILED";
    /** Promotion package exceeds the size/model cap. */
    public static final String ERR_PROMOTION_TOO_LARGE =
            "GOVERNANCE_PROMOTION_TOO_LARGE";
    /** Owner role created by explicit bootstrap / legacy seed. */
    public static final String ROLE_APP_ADMIN = "appAdmin";
    public static final String ROLE_APP_ADMIN_NAME = "App Admin";
    /** Default workspace seeded with designer/viewer assignments. */
    public static final String DEFAULT_WORKSPACE = "default";
    /** Seeded roles for the default workspace (QA28-F-2). */
    public static final String ROLE_APP_DESIGNER = "appDesigner";
    public static final String ROLE_APP_DESIGNER_NAME = "App Designer";
    public static final String ROLE_APP_VIEWER = "appViewer";
    public static final String ROLE_APP_VIEWER_NAME = "App Viewer";
    public static final String AUDIT_SEED_DESIGNER =
            "app.bootstrap.designer-seed";
    /** Admin deleted a seed role: opt-out, seed stays deleted. */
    public static final String AUDIT_SEED_DESIGNER_OPT_OUT =
            "app.bootstrap.designer-seed.opt-out";
    /** Groups seeded once per default-workspace app (SEC-3). */
    public static final String SEED_DESIGNER_GROUP =
            "access-modeling-write";
    public static final List<String> SEED_VIEWER_GROUPS =
            List.of("access-design", "access-modeling",
                    "access-forms");
    /** Marker sources for gov_designer_seed. */
    public static final String SEED_SOURCE_SEEDED = "seeded";
    public static final String SEED_SOURCE_ADOPTED =
            "adopted-existing";
    /** Audit actions for explicit owner bootstrap (2026-12-23). */
    public static final String AUDIT_BOOTSTRAP_OWNER =
            "app.bootstrap.owner";
    public static final String AUDIT_LEGACY_SEED =
            "app.bootstrap.legacy-seed";
    private GovernanceConstants() {}
}
