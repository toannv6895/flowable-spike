package com.example.spike.kernel.context;

/**
 * Shared default tenant for identity/context handling.
 *
 * <p>This is the single merge target for the duplicated
 * {@code DEFAULT_TENANT} constants still spread across modules; they
 * consolidate onto this class in step 6 (DL-3). Keep it a constant holder:
 * tenant resolution policy stays with the owning modules until then.
 */
public final class TenantDefaults {
    public static final String DEFAULT_TENANT = "default";

    private TenantDefaults() {
    }
}
