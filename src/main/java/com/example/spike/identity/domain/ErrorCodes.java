package com.example.spike.identity.domain;

/** Stable error codes returned by the Identity API. */
public final class ErrorCodes {
    public static final String FORBIDDEN = "IDENTITY_FORBIDDEN";
    public static final String UNAUTHENTICATED = "IDENTITY_UNAUTHENTICATED";
    public static final String TENANT_MISSING = "IDENTITY_TENANT_MISSING";
    public static final String USER_MISSING = "IDENTITY_USER_MISSING";

    private ErrorCodes() {
    }
}
