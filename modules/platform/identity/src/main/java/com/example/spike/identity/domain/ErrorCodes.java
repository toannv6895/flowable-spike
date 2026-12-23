package com.example.spike.identity.domain;

/** Stable error codes returned by the Identity API. */
public final class ErrorCodes {
    public static final String FORBIDDEN = "IDENTITY_FORBIDDEN";
    public static final String UNAUTHENTICATED = "IDENTITY_UNAUTHENTICATED";
    public static final String TENANT_MISSING = "IDENTITY_TENANT_MISSING";
    public static final String USER_MISSING = "IDENTITY_USER_MISSING";
    public static final String VALIDATION = "IDENTITY_VALIDATION";
    public static final String STEP_UP_REQUIRED = "IDENTITY_STEP_UP_REQUIRED";
    public static final String TOKEN_DENIED = "IDENTITY_TOKEN_DENIED";

    private ErrorCodes() {
    }
}
