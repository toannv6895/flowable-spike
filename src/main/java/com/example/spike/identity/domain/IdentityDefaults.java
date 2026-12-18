package com.example.spike.identity.domain;

import java.util.List;

/**
 * Seed directory for the identity stand-in. STAND-IN ONLY: this is not a real
 * identity provider — users/groups come from {@code spike.identity.*}
 * configuration (see application.properties) with these seeds as fallback,
 * and must be replaced by the platform OIDC / user directory integration
 * (same TODO as the X-User/X-Tenant/X-Groups header identity). Do not build
 * authentication or authorization decisions on this list beyond the existing
 * header-based permission checks.
 *
 * <p>Every seed entry carries a {@code tenantId} and the directory API only
 * returns the caller's tenant, so one tenant's users/groups never leak into
 * another tenant's picker. This partitioning is only as trustworthy as the
 * header tenant stand-in until OIDC lands. The {@code other} tenant seed
 * entries exist to prove that isolation.
 */
public final class IdentityDefaults {
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";
    /**
     * Group value the OIDC bridge sends downstream when the token carries
     * no groups, so header-based permission checks see a declared-but-
     * unprivileged caller (403) instead of the no-groups dev/system
     * bypass. Never a real group; filtered out of /api/identity/me.
     */
    public static final String NO_GROUPS_SENTINEL = "__oidc_no_groups__";
    public static final String DEFAULT_TENANT = "default";
    /** Second seed tenant, only to prove directory isolation. */
    public static final String OTHER_TENANT = "other";

    public record SeedUser(String id, String label, String email, List<String> groups,
                           String tenantId) {
    }

    public record SeedGroup(String id, String label, String tenantId) {
    }

    public static final List<SeedUser> SEED_USERS = List.of(
            new SeedUser("olivia", "Olivia", "olivia@example.com",
                    List.of("access-forms", "access-slas", "access-hub", "approvers", "managers"),
                    DEFAULT_TENANT),
            new SeedUser("reviewer", "Reviewer", "reviewer@example.com",
                    List.of("access-forms", "approvers"), DEFAULT_TENANT),
            new SeedUser("requester", "Requester", "requester@example.com",
                    List.of("access-forms", "users"), DEFAULT_TENANT),
            new SeedUser("other-tenant-user", "Other Tenant User",
                    "other-tenant-user@example.com",
                    List.of("access-forms", "approvers"), OTHER_TENANT));

    public static final List<SeedGroup> SEED_GROUPS = List.of(
            new SeedGroup("access-forms", "Access forms", DEFAULT_TENANT),
            new SeedGroup("access-slas", "Access SLAs", DEFAULT_TENANT),
            new SeedGroup("access-hub", "Access Hub", DEFAULT_TENANT),
            new SeedGroup("approvers", "Approvers", DEFAULT_TENANT),
            new SeedGroup("managers", "Managers", DEFAULT_TENANT),
            new SeedGroup("users", "Users", DEFAULT_TENANT),
            new SeedGroup("other-tenant-group", "Other Tenant Group", OTHER_TENANT));

    private IdentityDefaults() {
    }
}
