package com.example.spike.form.api;

/** Module defaults: tenant, permission, seed form and validation statuses. */
public final class FormDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";
    /** Admin passes every gate, including the Work/access-forms one. */
    public static final String PERMISSION_ADMIN = "admin";
    /** Human 403 message; internal permission names stay off the UI. */
    public static final String FORBIDDEN_MESSAGE =
            "You do not have permission to do this. "
                    + "Ask an administrator for access.";
    /** Module 403 error code (mirrors domain ErrorCodes.FORBIDDEN). */
    public static final String FORBIDDEN_CODE = "FORM_FORBIDDEN";
    /** Cap on permissionGroups/allowedGroups entries. */
    public static final int MAX_PERMISSION_GROUPS = 50;
    public static final String SEED_FORM_KEY = "loanApplication";
    /** Seed form attached at process scope to the sample process. */
    public static final String SEED_PROCESS_FORM_KEY = "loanProcessOverview";
    /** Seed form attached at case scope to the sample case. */
    public static final String SEED_CASE_FORM_KEY = "loanCaseOverview";
    /** Process variable the chosen outcome is written to on task completion. */
    public static final String OUTCOME_VARIABLE = "outcome";
    /**
     * Prefix of the namespaced outcome variable a process/case scope form
     * submit writes ({@code outcome_<formKey>}, formKey sanitized to
     * [A-Za-z0-9_]), so a scope submit never overwrites the shared
     * {@code outcome} variable gateways branch on.
     */
    public static final String OUTCOME_VARIABLE_PREFIX = "outcome_";
    public static final String SYSTEM_ACTOR = "system";
    public static final String VALIDATION_STATUS_VALID = "valid";
    public static final String VALIDATION_STATUS_ERROR = "error";
    /** Gate B: draft row lives at version 0, published versions >= 1. */
    public static final int DRAFT_VERSION = 0;
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    private FormDefaults() {
    }
}
