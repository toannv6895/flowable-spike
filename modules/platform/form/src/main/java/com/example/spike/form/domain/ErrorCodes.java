package com.example.spike.form.domain;

/** Stable error codes returned by the Form API. */
public final class ErrorCodes {
    public static final String DEFINITION_NOT_FOUND = "FORM_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "FORM_DEFINITION_INVALID";
    /** Invalid/conflicting list paging or search parameter (HTTP 400). */
    public static final String LIST_QUERY_INVALID = "FORM_LIST_QUERY_INVALID";
    public static final String FORBIDDEN = "FORM_FORBIDDEN";
    /** Save with missing/stale expectedVersion on an existing form (HTTP 409). */
    public static final String VERSION_CONFLICT = "FORM_VERSION_CONFLICT";
    public static final String SUBMISSION_INVALID = "FORM_SUBMISSION_INVALID";
    /** Same Idempotency-Key reused with a different payload (HTTP 409). */
    public static final String IDEMPOTENCY_CONFLICT =
            "FORM_IDEMPOTENCY_CONFLICT";
    public static final String TASK_NOT_FOUND = "FORM_TASK_NOT_FOUND";
    public static final String TASK_HAS_NO_FORM = "FORM_TASK_HAS_NO_FORM";
    /** Submit/complete on an unassigned task (HTTP 409): claim first. */
    public static final String TASK_NOT_CLAIMED = "FORM_TASK_NOT_CLAIMED";
    public static final String DATASOURCE_INVALID = "FORM_DATASOURCE_INVALID";
    public static final String DATASOURCE_NOT_FOUND = "FORM_DATASOURCE_NOT_FOUND";
    public static final String FILE_NOT_FOUND = "FORM_FILE_NOT_FOUND";
    public static final String FILE_INVALID = "FORM_FILE_INVALID";
    public static final String QUERY_INVALID = "FORM_QUERY_INVALID";
    public static final String PROCESS_NOT_FOUND = "FORM_PROCESS_NOT_FOUND";
    public static final String PROCESS_HAS_NO_START_FORM = "FORM_PROCESS_HAS_NO_START_FORM";
    public static final String PROCESS_INSTANCE_NOT_FOUND = "FORM_PROCESS_INSTANCE_NOT_FOUND";
    public static final String PROCESS_HAS_NO_FORM = "FORM_PROCESS_HAS_NO_FORM";
    public static final String CASE_INSTANCE_NOT_FOUND = "FORM_CASE_INSTANCE_NOT_FOUND";
    public static final String CASE_HAS_NO_FORM = "FORM_CASE_HAS_NO_FORM";
    /** Malformed create-instance / user-event action request (HTTP 400). */
    public static final String ACTION_INVALID = "FORM_ACTION_INVALID";
    public static final String CASE_DEFINITION_NOT_FOUND = "FORM_CASE_DEFINITION_NOT_FOUND";
    public static final String USER_EVENT_NOT_FOUND = "FORM_USER_EVENT_NOT_FOUND";
    /** Plan item exists but cannot be triggered now (HTTP 409). */
    public static final String USER_EVENT_NOT_TRIGGERABLE = "FORM_USER_EVENT_NOT_TRIGGERABLE";

    private ErrorCodes() {
    }
}
