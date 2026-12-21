package com.example.spike.work.domain;

/** Stable error codes returned by the Work API. */
public final class ErrorCodes {
    public static final String FORBIDDEN = "WORK_FORBIDDEN";
    public static final String SAMPLE_DEPLOY_FAILED = "WORK_SAMPLE_DEPLOY_FAILED";
    public static final String TASK_NOT_FOUND = "WORK_TASK_NOT_FOUND";
    public static final String TASK_ALREADY_CLAIMED = "WORK_TASK_ALREADY_CLAIMED";
    public static final String TASK_NOT_CANDIDATE = "WORK_TASK_NOT_CANDIDATE";
    public static final String TASK_NOT_CLAIMED = "WORK_TASK_NOT_CLAIMED";
    public static final String TASK_COMPLETED = "WORK_TASK_COMPLETED";
    public static final String TASK_CONFLICT = "WORK_TASK_CONFLICT";
    public static final String TASK_FILTER_INVALID = "WORK_TASK_FILTER_INVALID";
    public static final String TASK_INVALID = "WORK_TASK_INVALID";
    public static final String DOCUMENT_INVALID = "WORK_DOCUMENT_INVALID";
    public static final String DEFINITION_NOT_FOUND = "WORK_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "WORK_DEFINITION_INVALID";
    public static final String START_FAILED = "WORK_START_FAILED";

    private ErrorCodes() {
    }
}
