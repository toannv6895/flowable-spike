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
    public static final String ENV_HOST_UNKNOWN =
            "IDENTITY_ENV_HOST_UNKNOWN";
    public static final String ENV_DISABLED = "IDENTITY_ENV_DISABLED";
    public static final String ENV_TOKEN_MISMATCH =
            "IDENTITY_ENV_TOKEN_MISMATCH";
    public static final String ENV_TENANT_MISMATCH =
            "IDENTITY_ENV_TENANT_MISMATCH";
    public static final String ENV_ACCESS_DENIED =
            "IDENTITY_ENV_ACCESS_DENIED";
    public static final String ENV_CONFLICT = "IDENTITY_ENV_CONFLICT";
    public static final String ENV_NOT_FOUND = "IDENTITY_ENV_NOT_FOUND";

    private ErrorCodes() {
    }
}
