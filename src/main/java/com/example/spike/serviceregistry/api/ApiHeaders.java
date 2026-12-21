package com.example.spike.serviceregistry.api;

/** Identity headers standing in for the platform OIDC security context. */
public final class ApiHeaders {
    public static final String USER = "X-User";
    public static final String TENANT = "X-Tenant";
    /** Accepted alias for {@link #TENANT}; both present must agree
     * (TenantHeaderFilter rejects a conflict with 400). */
    public static final String TENANT_ALIAS = "X-Tenant-Id";
    public static final String GROUPS = "X-Groups";

    private ApiHeaders() {
    }
}
