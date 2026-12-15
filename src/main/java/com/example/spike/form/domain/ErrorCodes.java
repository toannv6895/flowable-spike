package com.example.spike.form.domain;

/** Stable error codes returned by the Form API. */
public final class ErrorCodes {
    public static final String DEFINITION_NOT_FOUND = "FORM_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "FORM_DEFINITION_INVALID";
    public static final String FORBIDDEN = "FORM_FORBIDDEN";
    public static final String SUBMISSION_INVALID = "FORM_SUBMISSION_INVALID";
    public static final String TASK_NOT_FOUND = "FORM_TASK_NOT_FOUND";
    public static final String TASK_HAS_NO_FORM = "FORM_TASK_HAS_NO_FORM";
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

    private ErrorCodes() {
    }
}
