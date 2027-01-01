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
    private com.example.spike.identity.directory.TenantDirectoryResolver
            directoryResolver;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDirectoryResolver(com.example.spike.identity.directory
            .TenantDirectoryResolver directoryResolver) {
        this.directoryResolver = directoryResolver;
    }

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
        }).collect(java.util.stream.Collectors.toCollection(
                java.util.ArrayList::new));
        // User IdP thật đã xác thực nhưng chưa có trong
        // directory/org: picker phải thấy để gán được, cùng
        // nguồn canonical với assign (KnownSubjectGuard).
        java.util.Set<String> knownIds = items.stream()
                .map(item -> String.valueOf(item.get("id")))
                .collect(java.util.stream.Collectors.toSet());
        for (String seenUser : membership.seenUsers(tenant)) {
            if (knownIds.contains(seenUser)) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", seenUser);
            item.put("label", seenUser);
            var seenGroups = membership.groupsForUser(tenant,
                    seenUser);
            item.put("groups", seenGroups == null ? List.of()
                    : List.copyOf(seenGroups));
            var seenRoles = membership.rolesForUser(tenant,
                    seenUser);
            item.put("roles", seenRoles == null ? List.of()
                    : List.copyOf(seenRoles));
            item.put("tenantId", tenant);
            item.put("active", true);
            item.put("source", "idp-seen");
            items.add(item);
        }
        return Map.of("items", items);
    }

    /** {items:[{id, label, tenantId}]} of one tenant. */
    @Override
    public Map<String, Object> groups(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        // Một nguồn canonical duy nhất cho picker và assign
        // (cổng approval-binding): chỉ group canonical active
        // kind GROUP — đúng tập KnownSubjectGuard chấp nhận.
        // Group local/provider chưa đồng bộ canonical không
        // hiện trong picker (hiện mà assign 400 là lệch nguồn);
        // đồng bộ IdP/SCIM đưa group vào canonical trước.
        // Local/config directory has no IdP sync to populate the
        // canonical store, so its groups would never reach the
        // picker (and picker-existence would reject seed groups
        // such as approvers/managers with pickerValueNotFound).
        // Ensure them into canonical first: picker, existence
        // check and assign then read one source. External
        // providers keep the sync-owned gate above.
        var resolved = resolveDirectory(tenant);
        if (resolved != null && resolved.isLocal()) {
            for (DirectoryGroup group : local.listGroups(tenant)) {
                membership.ensureGroup(tenant, group.id(),
                        group.displayName());
            }
        }
        var canonical = canonicalGroups
                .findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(tenant);
        List<Map<String, Object>> items = (canonical == null
                ? List.<CanonicalGroup>of() : canonical).stream()
                .filter(group -> CanonicalGroup.KIND_GROUP
                        .equals(group.getKind()))
                .map(group -> {
                    Map<String, Object> item =
                            new LinkedHashMap<>();
                    item.put("id", group.getGroupKey());
                    item.put("label", group.getDisplayName());
                    item.put("kind", group.getKind());
                    item.put("source", group.getSource());
                    item.put("tenantId", tenant);
                    return item;
                }).toList();
        return Map.of("items", items);
    }

    private record DirectoryResult(List<DirectoryUser> users, String source) {}

    private DirectoryResult directoryUsers(String tenant) {
        var resolved = resolveDirectory(tenant);
        if (resolved == null) {
            // Tenant configured an external directory without a
            // complete per-tenant connection: fail closed with an
            // empty picker, never another tenant's directory and
            // never seed users.
            return new DirectoryResult(List.of(),
                    DirectoryProperties.TYPE_LOCAL);
        }
        IdentityDirectoryProvider provider = resolved.provider();
        if (provider == null) {
            return new DirectoryResult(local.listUsers(tenant),
                    DirectoryProperties.TYPE_LOCAL);
        }
        try {
            List<DirectoryUser> users = cache.get(
                    "users:" + resolved.fingerprint() + ":" + tenant,
                    () -> provider.listUsers(tenant));
            users = users.stream()
                    .filter(u -> tenant.equals(effectiveTenant(u.tenantId())))
                    .toList();
            if (users.isEmpty() && !resolved.tenantConfigured()) {
                log.warn("DIRECTORY_EMPTY source={} tenant={} falling back to local", provider.source(), tenant);
                return new DirectoryResult(local.listUsers(tenant), DirectoryProperties.TYPE_LOCAL);
            }
            return new DirectoryResult(users, provider.source());
        } catch (Exception e) {
            log.warn("DIRECTORY_FALLBACK source={} tenant={} error={}",
                    provider.source(), tenant, e.getMessage());
            if (resolved.tenantConfigured()) {
                return new DirectoryResult(List.of(), provider.source());
            }
            return new DirectoryResult(local.listUsers(tenant), DirectoryProperties.TYPE_LOCAL);
        }
    }

    private List<DirectoryGroup> directoryGroups(String tenant) {
        var resolved = resolveDirectory(tenant);
        if (resolved == null) {
            return List.of();
        }
        IdentityDirectoryProvider provider = resolved.provider();
        if (provider == null) {
            return local.listGroups(tenant);
        }
        try {
            List<DirectoryGroup> groups = cache.get(
                    "groups:" + resolved.fingerprint() + ":" + tenant,
                    () -> provider.listGroups(tenant));
            groups = groups.stream()
                    .filter(g -> tenant.equals(effectiveTenant(g.tenantId())))
                    .toList();
            return groups.isEmpty() && !resolved.tenantConfigured()
                    ? local.listGroups(tenant) : groups;
        } catch (Exception e) {
            log.warn("DIRECTORY_FALLBACK source={} tenant={} error={}",
                    provider.source(), tenant, e.getMessage());
            return resolved.tenantConfigured()
                    ? List.of() : local.listGroups(tenant);
        }
    }

    /** Null = fail-closed (tenant directory misconfigured). */
    private com.example.spike.identity.directory.TenantDirectoryResolver
            .Resolved resolveDirectory(String tenant) {
        if (directoryResolver != null) {
            try {
                return directoryResolver.resolve(tenant);
            } catch (RuntimeException e) {
                log.warn("DIRECTORY_FAIL_CLOSED tenant={} error={}",
                        tenant, e.getMessage());
                return null;
            }
        }
        IdentityDirectoryProvider provider = externalProvider(tenant);
        return new com.example.spike.identity.directory
                .TenantDirectoryResolver.Resolved(
                        provider == null ? DirectoryProperties.TYPE_LOCAL
                                : provider.source(),
                        provider, false,
                        provider == null ? "local"
                                : "global:" + provider.source());
    }

    private IdentityDirectoryProvider externalProvider(String tenant) {
        // Legacy path for manually constructed instances (tests)
        // without the resolver bean.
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
