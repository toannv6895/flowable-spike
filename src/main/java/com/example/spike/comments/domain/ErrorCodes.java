package com.example.spike.comments.domain;

/** Stable error codes returned by the Comments API. */
public final class ErrorCodes {
    public static final String UNAUTHENTICATED = "COMMENT_UNAUTHENTICATED";
    public static final String FORBIDDEN = "COMMENT_FORBIDDEN";
    public static final String NOT_FOUND = "COMMENT_NOT_FOUND";
    public static final String SCOPE_NOT_FOUND = "COMMENT_SCOPE_NOT_FOUND";
    public static final String ATTACHMENT_NOT_FOUND =
            "COMMENT_ATTACHMENT_NOT_FOUND";
    public static final String VALIDATION_FAILED =
            "COMMENT_VALIDATION_FAILED";
    public static final String VERSION_CONFLICT =
            "COMMENT_VERSION_CONFLICT";
    public static final String MENTION_NOT_IN_TENANT =
            "COMMENT_MENTION_NOT_IN_TENANT";
    public static final String ATTACHMENT_REJECTED =
            "COMMENT_ATTACHMENT_REJECTED";

    private ErrorCodes() {
    }
}
