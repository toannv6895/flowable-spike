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
    private GovernanceConstants() {}
}
