package com.example.spike.org.domain;

import java.math.BigDecimal;
import java.util.Set;

/**
 * Org directory constants: tenant, routing rules, delegate scopes and the
 * seeded loan organisation. Rule names are the wire contract of
 * {@code GET /api/org/resolve} and of SLA org-rule targets.
 */
public final class OrgDefaults {
    public static final String DEFAULT_TENANT = "default";
    /** Alias accepted next to the canonical ApiHeaders.TENANT ("X-Tenant"). */
    public static final String TENANT_HEADER_ALIAS = "X-Tenant-Id";
    public static final String DEFAULT_CURRENCY = "VND";
    public static final String DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh";

    // Routing rules (resolve ?rule=, SLA targetType=org).
    public static final String RULE_ASSIGNEE_MANAGER = "assigneeManager";
    public static final String RULE_ORG_UNIT_MANAGER = "orgUnitManager";
    public static final String RULE_POSITION = "position";
    public static final String RULE_AUTHORITY = "authority";
    public static final Set<String> RULES = Set.of(RULE_ASSIGNEE_MANAGER, RULE_ORG_UNIT_MANAGER,
            RULE_POSITION, RULE_AUTHORITY);

    // Delegate scopes.
    public static final String SCOPE_ALL = "ALL";
    public static final String SCOPE_APPROVAL = "APPROVAL";
    public static final String SCOPE_ASSIGNMENT = "ASSIGNMENT";
    public static final Set<String> SCOPES = Set.of(SCOPE_ALL, SCOPE_APPROVAL, SCOPE_ASSIGNMENT);

    // Unit types used by the seed (free-form otherwise).
    public static final String UNIT_TYPE_BRANCH = "BRANCH";
    public static final String UNIT_TYPE_DEPARTMENT = "DEPARTMENT";

    // Seeded loan organisation (default tenant only, idempotent).
    public static final String SEED_UNIT_BRANCH = "branch";
    public static final String SEED_UNIT_CREDIT = "credit";
    public static final String SEED_POSITION_OFFICER = "officer";
    public static final String SEED_POSITION_MANAGER = "manager";
    public static final String SEED_POSITION_DIRECTOR = "director";
    public static final String SEED_USER_OFFICER = "officer1";
    public static final String SEED_USER_MANAGER = "manager1";
    public static final String SEED_USER_DIRECTOR = "director1";
    public static final BigDecimal SEED_LIMIT_OFFICER = new BigDecimal("100000000");
    public static final BigDecimal SEED_LIMIT_MANAGER = new BigDecimal("500000000");
    public static final BigDecimal SEED_LIMIT_DIRECTOR = new BigDecimal("5000000000");

    private OrgDefaults() {
    }

    /** Blank tenant means the default tenant, as in the other modules. */
    public static String normalizeTenant(String tenant) {
        return tenant == null || tenant.isBlank() ? DEFAULT_TENANT : tenant.trim();
    }

    /** X-Tenant-Id (contract) wins over X-Tenant (ApiHeaders) when both arrive. */
    public static String tenantOf(String tenantHeader, String tenantIdHeader) {
        if (tenantIdHeader != null && !tenantIdHeader.isBlank()) {
            return tenantIdHeader.trim();
        }
        return normalizeTenant(tenantHeader);
    }
}
