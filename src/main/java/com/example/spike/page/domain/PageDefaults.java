package com.example.spike.page.domain;

/** Page module defaults: tenant, permission, seed page and validation statuses. */
public final class PageDefaults {
    public static final String DEFAULT_TENANT = "default";
    /** Pages reuse the forms permission for now (no separate access-pages). */
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";
    public static final String SEED_PAGE_KEY = "slaDefinitionsPage";
    public static final String VALIDATION_STATUS_VALID = "valid";
    public static final String VALIDATION_STATUS_ERROR = "error";

    private PageDefaults() {
    }
}
