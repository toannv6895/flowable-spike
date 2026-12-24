package com.example.spike.identity.environment;

import java.util.List;
import java.util.Map;

/**
 * Admin input for one deployment environment. {@code clientSecret}
 * is write-only: accepted on save, stored in the tenant secret
 * store, never returned by any view. {@code roleMapping} maps an
 * IdP group/role claim value to the platform groups it grants in
 * this environment only. {@code accessGroups} (empty = any
 * authenticated tenant user) and {@code adminGroups} (empty = any
 * identity admin) scope permissions per environment.
 */
public record EnvironmentSettings(
        String displayName,
        String hostPrefix,
        String baseDomain,
        Boolean production,
        Boolean enabled,
        String oidcIssuer,
        String oidcClientId,
        String clientSecret,
        Boolean clientSecretClear,
        String oidcRedirectUri,
        String oidcScopes,
        String oidcAudience,
        Map<String, List<String>> roleMapping,
        List<String> accessGroups,
        List<String> adminGroups,
        Long expectedVersion) {
}
