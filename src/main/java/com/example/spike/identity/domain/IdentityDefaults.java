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
 */
public final class IdentityDefaults {
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";

    public record SeedUser(String id, String label, String email, List<String> groups) {
    }

    public record SeedGroup(String id, String label) {
    }

    public static final List<SeedUser> SEED_USERS = List.of(
            new SeedUser("olivia", "Olivia", "olivia@example.com",
                    List.of("access-forms", "access-slas", "approvers", "managers")),
            new SeedUser("reviewer", "Reviewer", "reviewer@example.com",
                    List.of("access-forms", "approvers")),
            new SeedUser("requester", "Requester", "requester@example.com",
                    List.of("access-forms", "users")));

    public static final List<SeedGroup> SEED_GROUPS = List.of(
            new SeedGroup("access-forms", "Access forms"),
            new SeedGroup("access-slas", "Access SLAs"),
            new SeedGroup("approvers", "Approvers"),
            new SeedGroup("managers", "Managers"),
            new SeedGroup("users", "Users"));

    private IdentityDefaults() {
    }
}
