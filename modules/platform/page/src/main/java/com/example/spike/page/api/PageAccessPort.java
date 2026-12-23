package com.example.spike.page.api;

import java.util.Set;

/**
 * Driven port (step 4): page data access through an enabled
 * workspace app mounting the page, without page depending on
 * workspaceapp. Only the owning module (page) and the adapter module
 * (workspaceapp) may reference this port; ArchitectureRatchetTest
 * enforces the allowlist. Tenant/user normalisation stays inside the
 * workspace-app runtime service, as before.
 */
public interface PageAccessPort {

    boolean canViewPageKey(String tenantId, String userId, Set<String> groups,
                           String pageKey);
}
