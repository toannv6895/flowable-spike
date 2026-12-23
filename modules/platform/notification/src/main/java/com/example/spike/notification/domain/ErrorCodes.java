package com.example.spike.notification.domain;

/** Stable error codes returned by the Notification API. */
public final class ErrorCodes {
    public static final String VALIDATION_FAILED = "NOTIFICATION_VALIDATION_FAILED";
    /** No declared user on a non-public notification endpoint (P0 DL-P0-11). */
    public static final String FORBIDDEN = "NOTIFICATION_FORBIDDEN";
    public static final String TASK_NOT_FOUND = "NOTIFICATION_TASK_NOT_FOUND";
    public static final String APPROVAL_LINK_NOT_FOUND =
            "NOTIFICATION_APPROVAL_LINK_NOT_FOUND";
    public static final String APPROVAL_LINK_GONE =
            "NOTIFICATION_APPROVAL_LINK_GONE";
    public static final String OUTCOME_NOT_ALLOWED =
            "NOTIFICATION_OUTCOME_NOT_ALLOWED";
    public static final String EMAIL_NOT_FOUND =
            "NOTIFICATION_EMAIL_NOT_FOUND";
    public static final String EMAIL_NOT_RETRYABLE =
            "NOTIFICATION_EMAIL_NOT_RETRYABLE";

    private ErrorCodes() {
    }
}
