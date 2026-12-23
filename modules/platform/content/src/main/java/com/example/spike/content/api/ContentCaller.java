package com.example.spike.content.api;

import java.util.Set;

/**
 * Who is calling the content API. Identity comes from the same
 * X-User/X-Tenant/X-Groups header stand-in as the other modules; a
 * header-derived caller is never system, including one with no
 * identity headers at all (P0 DL-P0-03). {@code system=true} is set
 * only explicitly by in-process callers (document generation,
 * migration) and bypasses permission checks (tenant isolation still
 * applies).
 */
public record ContentCaller(String tenantId, String userId, Set<String> groups,
                            boolean system) {

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank()
                ? ContentConstants.DEFAULT_TENANT : tenantId;
    }

    /** Stable user id for ownership/creator fields, never null. */
    public String effectiveUser() {
        if (userId != null && !userId.isBlank()) {
            return userId;
        }
        return system ? ContentConstants.SYSTEM_USER
                : ContentConstants.ANONYMOUS_USER;
    }

    public Set<String> effectiveGroups() {
        return groups == null ? Set.of() : groups;
    }
}
