package com.example.spike.identity.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.api.IdentityDirectory;
import com.example.spike.identity.directory.IdentityDirectoryProvider;
import com.example.spike.identity.directory.LocalConfigDirectoryProvider;
import com.example.spike.identity.api.IdentityDefaults;
import com.example.spike.identity.sync.CanonicalGroup;
import com.example.spike.identity.sync.CanonicalGroupRepository;
import com.example.spike.identity.sync.CanonicalMembershipService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Identity directory for the user/group picker. Source is selected by
 * {@code spike.identity.directory.type}: local/config (default, seed
 * fallback), microsoft-graph (Entra), wso2-scim, ldap, or scim (provisioned
 * read model). External results are TTL-cached; on provider failure or an
 * empty external result the local/config directory is the fallback so the
 * picker never goes blank because an IdP is down. Tenant scoping: external
 * directories serve their configured tenant; other tenants read local.
 */
@Service
public class IdentityService implements IdentityDirectory {
    private static final Logger log = LoggerFactory.getLogger(IdentityService.class);

    private final DirectoryProperties directoryProperties;
    private final List<IdentityDirectoryProvider> providers;
    private final LocalConfigDirectoryProvider local;
    private final DirectoryCache cache;
    private final CanonicalGroupRepository canonicalGroups;
    private final CanonicalMembershipService membership;
    private final TenantProviderRegistry registry;

    @org.springframework.beans.factory.annotation.Autowired
    public IdentityService(DirectoryProperties directoryProperties,
                           List<IdentityDirectoryProvider> providers,
                           LocalConfigDirectoryProvider local,
                           DirectoryCache cache,
                           CanonicalGroupRepository canonicalGroups,
                           CanonicalMembershipService membership,
                           org.springframework.beans.factory.ObjectProvider<TenantProviderRegistry> registry) {
        this.directoryProperties = directoryProperties;
        this.providers = providers;
        this.local = local;
        this.cache = cache;
        this.canonicalGroups = canonicalGroups;
        this.membership = membership;
        this.registry = registry == null ? null : registry.getIfAvailable();
    }

    public IdentityService(DirectoryProperties directoryProperties,
                           List<IdentityDirectoryProvider> providers,
                           LocalConfigDirectoryProvider local,
                           DirectoryCache cache,
                           CanonicalGroupRepository canonicalGroups,
                           CanonicalMembershipService membership) {
        this(directoryProperties, providers, local, cache, canonicalGroups,
                membership, null);
    }

    /** {items:[{id, label, email, groups, tenantId, department?, jobTitle?, active, source}]} */
    @Override
    public Map<String, Object> users(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        DirectoryResult result = directoryUsers(tenant);
        List<DirectoryUser> users = result.users();
        List<Map<String, Object>> items = users.stream().map(user -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", user.id());
            item.put("label", user.displayName());
            if (user.email() != null && !user.email().isBlank()) {
                item.put("email", user.email());
            }
            java.util.Set<String> userGroups = new java.util.LinkedHashSet<>(user.groups());
            var canonicalGroups = membership.groupsForUser(tenant, user.id());
            if (canonicalGroups != null) userGroups.addAll(canonicalGroups);
            item.put("groups", List.copyOf(userGroups));
            var canonicalRoles = membership.rolesForUser(tenant, user.id());
            item.put("roles", canonicalRoles == null ? List.of() : List.copyOf(canonicalRoles));
            item.put("tenantId", effectiveTenant(user.tenantId()));
            if (user.department() != null) {
                item.put("department", user.department());
            }
            if (user.jobTitle() != null) {
                item.put("jobTitle", user.jobTitle());
            }
            item.put("active", user.active());
            item.put("source", result.source());
            return item;
        }).toList();
        return Map.of("items", items);
    }

    /** {items:[{id, label, tenantId}]} of one tenant. */
    @Override
    public Map<String, Object> groups(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        // Canonical read-model first once a sync has populated it.
        var canonical = canonicalGroups
                .findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(tenant);
        if (canonical != null && !canonical.isEmpty()) {
            List<Map<String, Object>> items = canonical.stream().map(group -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", group.getGroupKey());
                item.put("label", group.getDisplayName());
                item.put("kind", group.getKind());
                item.put("source", group.getSource());
                item.put("tenantId", tenant);
                return item;
            }).toList();
            return Map.of("items", items);
        }
        List<DirectoryGroup> groups = directoryGroups(tenant);
        List<Map<String, Object>> items = groups.stream().map(group -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", group.id());
            item.put("label", group.displayName());
            item.put("tenantId", effectiveTenant(group.tenantId()));
            return item;
        }).toList();
        return Map.of("items", items);
    }

    private record DirectoryResult(List<DirectoryUser> users, String source) {}

    private DirectoryResult directoryUsers(String tenant) {
        IdentityDirectoryProvider provider = externalProvider(tenant);
        if (provider == null) {
            return new DirectoryResult(local.listUsers(tenant), DirectoryProperties.TYPE_LOCAL);
        }
        try {
            List<DirectoryUser> users = cache.get("users:" + provider.source() + ":" + tenant,
                    () -> provider.listUsers(tenant));
            if (users.isEmpty()) {
                log.warn("DIRECTORY_EMPTY source={} tenant={} falling back to local", provider.source(), tenant);
                return new DirectoryResult(local.listUsers(tenant), DirectoryProperties.TYPE_LOCAL);
            }
            return new DirectoryResult(users, provider.source());
        } catch (Exception e) {
            log.warn("DIRECTORY_FALLBACK source={} tenant={} error={}",
                    provider.source(), tenant, e.getMessage());
            return new DirectoryResult(local.listUsers(tenant), DirectoryProperties.TYPE_LOCAL);
        }
    }

    private List<DirectoryGroup> directoryGroups(String tenant) {
        IdentityDirectoryProvider provider = externalProvider(tenant);
        if (provider == null) {
            return local.listGroups(tenant);
        }
        try {
            List<DirectoryGroup> groups = cache.get("groups:" + provider.source() + ":" + tenant,
                    () -> provider.listGroups(tenant));
            return groups.isEmpty() ? local.listGroups(tenant) : groups;
        } catch (Exception e) {
            log.warn("DIRECTORY_FALLBACK source={} tenant={} error={}",
                    provider.source(), tenant, e.getMessage());
            return local.listGroups(tenant);
        }
    }

    private IdentityDirectoryProvider externalProvider(String tenant) {
        // Per-tenant directory source wins; global type serves its
        // configured tenant only.
        String type = registry == null ? null : registry.directoryTypeFor(tenant);
        if (type == null || type.isBlank()) {
            if (!tenant.equals(effectiveTenant(directoryProperties.getTenantId()))) {
                return null;
            }
            type = directoryProperties.normalizedType();
        } else {
            type = type.trim().toLowerCase();
        }
        if (DirectoryProperties.TYPE_LOCAL.equals(type)) {
            return null;
        }
        String wanted = type;
        return providers.stream().filter(p -> p.source().equals(wanted)).findFirst().orElse(null);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? IdentityDefaults.DEFAULT_TENANT : tenantId;
    }
}
