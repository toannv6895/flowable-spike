package com.example.spike.form.domain;

/** Module defaults: tenant, permission, seed form and validation statuses. */
public final class FormDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";
    public static final String SEED_FORM_KEY = "loanApplication";
    /** Process variable the chosen outcome is written to on task completion. */
    public static final String OUTCOME_VARIABLE = "outcome";
    public static final String SYSTEM_ACTOR = "system";
    public static final String VALIDATION_STATUS_VALID = "valid";
    public static final String VALIDATION_STATUS_ERROR = "error";

    private FormDefaults() {
    }
}
