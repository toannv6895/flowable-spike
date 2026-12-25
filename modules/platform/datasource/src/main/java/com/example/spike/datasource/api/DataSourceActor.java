package com.example.spike.datasource.api;

import java.util.Set;

/**
 * Explicit caller. Empty tenant/user is refused fail-closed;
 * there is no implicit system actor on this contract.
 */
public record DataSourceActor(String tenantId, String userId, Set<String> groups) {

    public DataSourceActor {
        if (tenantId == null || tenantId.isBlank()
                || userId == null || userId.isBlank()) {
            throw new DataSourceException(ErrorCodes.ACTOR_REQUIRED, 401,
                    "Tenant and user are required");
        }
        groups = groups == null ? Set.of() : Set.copyOf(groups);
    }

    public boolean admin() {
        return groups.contains("admin");
    }
}
