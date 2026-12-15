package com.example.spike.serviceregistry.api;

/** Identity headers standing in for the platform OIDC security context. */
public final class ApiHeaders {
    public static final String USER = "X-User";
    public static final String TENANT = "X-Tenant";
    public static final String GROUPS = "X-Groups";

    private ApiHeaders() {
    }
}
