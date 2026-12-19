package com.example.spike.platform.audit;

import java.util.Set;

/** Unified audit vocabulary: categories, actor types, outcomes. */
public final class AuditDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String LOGIN = "LOGIN";
    public static final String LOGOUT = "LOGOUT";
    public static final String DENIED = "DENIED";
    public static final String CONFIG = "CONFIG";
    public static final String SYNC = "SYNC";
    public static final String DEPROVISION = "DEPROVISION";
    public static final String RESOLVE = "RESOLVE";
    public static final String AUTHORITY = "AUTHORITY";
    public static final String ABAC = "ABAC";
    public static final String SESSION = "SESSION";
    public static final String SECRET = "SECRET";
    public static final String CONTENT = "CONTENT";
    /** Hub operator actions (phase 1); local audit is on by default. */
    public static final String HUB = "HUB";
    /** Inspect debug/test actions (variable edit, trigger, step). */
    public static final String INSPECT = "INSPECT";
    /** Governance: revision/approval/git/role actions. */
    public static final String GOVERNANCE = "GOVERNANCE";
    public static final Set<String> CATEGORIES = Set.of(LOGIN, LOGOUT,
            DENIED, CONFIG, SYNC, DEPROVISION, RESOLVE, AUTHORITY, ABAC,
            SESSION, SECRET, CONTENT, HUB, INSPECT, GOVERNANCE);
    public static final String ACTOR_USER = "USER";
    public static final String ACTOR_SYSTEM = "SYSTEM";
    public static final String ACTOR_ASYNC = "ASYNC";
    public static final String ALLOW = "ALLOW";
    public static final String DENY = "DENY";
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILURE = "FAILURE";
    public static final int MAX_LIMIT = 500;
    public static final int MAX_EXPORT = 10000;

    private AuditDefaults() {
    }

    public static String normalizeTenant(String tenant) {
        return tenant == null || tenant.isBlank() ? DEFAULT_TENANT
                : tenant.trim();
    }
}
