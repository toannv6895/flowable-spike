package com.example.spike.serviceregistry.api;

import java.util.List;

/**
 * Tenant-scoped external JDBC profiles. Another tenant profile
 * is indistinguishable from a missing one (404, no oracle).
 */
public interface JdbcProfileService {

    List<JdbcProfile> list(String tenantId);

    JdbcProfile getRequired(String tenantId, String key);

    JdbcProfile put(String tenantId, String key,
                    JdbcProfile draft, String actor);

    void delete(String tenantId, String key);
}
