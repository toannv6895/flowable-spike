package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryRole;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * Keycloak directory read via the Admin REST API of one realm
 * ({@code {base}/admin/realms/{realm}/users|groups|roles}, first/max
 * paging). Auth: OAuth2 client credentials against
 * {@code {base}/realms/{realm}/protocol/openid-connect/token} (service
 * account needs realm-management view-users/view-groups/view-realm roles);
 * when no client secret is configured, falls back to the password grant
 * with the configured admin username (client-id defaults to admin-cli).
 * Realm roles are exposed separately from groups; Keycloak's built-in
 * default-roles-*, offline_access and uma_authorization are filtered out.
 * Read-only: never writes back to Keycloak.
 */
@Component
public class KeycloakDirectoryProvider implements IdentityDirectoryProvider {
    private static final String DEFAULT_REALM = "master";
    private static final String DEFAULT_PASSWORD_CLIENT = "admin-cli";
    private static final Set<String> BUILT_IN_ROLES = Set.of("offline_access", "uma_authorization");
    private static final String DEFAULT_ROLES_PREFIX = "default-roles-";

    private final DirectoryProperties properties;
    private final DirectoryHttp http;
    private final HttpTransport transport;
    private final ObjectMapper mapper = new ObjectMapper();

    public KeycloakDirectoryProvider(DirectoryProperties properties, DirectoryHttp http,
                                     HttpTransport transport) {
        this.properties = properties;
        this.http = http;
        this.transport = transport;
    }

    @Override public String source() { return DirectoryProperties.TYPE_KEYCLOAK; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        DirectoryProperties.Keycloak cfg = properties.getKeycloak();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchUsers(cfg, token, tenant, roleNamesByUsername(cfg, token));
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        DirectoryProperties.Keycloak cfg = properties.getKeycloak();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchGroups(cfg, token(cfg), tenant);
    }

    @Override
    public DirectorySnapshot snapshot(String tenantId, String watermark,
                                      boolean fullReconcile) {
        DirectoryProperties.Keycloak cfg = properties.getKeycloak();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        long now = System.currentTimeMillis();
        boolean incremental = cfg.isDeltaEnabled() && !fullReconcile
                && watermark != null && watermark.matches("[0-9]+");
        if (incremental) {
            try {
                return incrementalSnapshot(cfg, token, tenant,
                        Long.parseLong(watermark), now);
            } catch (DirectoryException e) {
                if (e.status() != 400 && e.status() != 403 && e.status() != 404) {
                    throw e;
                }
                // Admin events disabled/unavailable: snapshot fallback.
            }
        }
        List<DirectoryRole> roles = fetchRoles(cfg, token, tenant);
        Map<String, List<String>> rolesByUser = new HashMap<>();
        for (DirectoryRole role : roles) {
            for (String member : role.memberIds()) {
                rolesByUser.computeIfAbsent(member, k -> new ArrayList<>()).add(role.id());
            }
        }
        return new DirectorySnapshot(fetchUsers(cfg, token, tenant, rolesByUser),
                fetchGroups(cfg, token, tenant), roles, true, String.valueOf(now));
    }

    /**
     * Incremental via Admin Events (realm must enable admin events):
     * changed user/group ids from resourcePath, DELETE becomes an
     * explicit deletion. Roles ride along on changed users only.
     */
    private DirectorySnapshot incrementalSnapshot(DirectoryProperties.Keycloak cfg,
            String token, String tenant, long since, long now) {
        String dateFrom = java.time.Instant.ofEpochMilli(since).toString();
        List<JsonNode> events = pageAll(cfg,
                "/admin-events?dateFrom=" + DirectoryHttp.enc(dateFrom), token);
        java.util.Set<String> userIds = new java.util.LinkedHashSet<>();
        java.util.Set<String> groupIds = new java.util.LinkedHashSet<>();
        List<String> deletedUsers = new ArrayList<>();
        List<String> deletedGroups = new ArrayList<>();
        for (JsonNode event : events) {
            String resourceType = text(event, "resourceType");
            String operation = text(event, "operationType");
            String path = text(event, "resourcePath");
            if (path == null) {
                continue;
            }
            String[] parts = path.split("/");
            if ("USER".equals(resourceType) && parts.length >= 2) {
                if ("DELETE".equals(operation)) {
                    deletedUsers.add(parts[1]);
                    userIds.remove(parts[1]);
                } else {
                    userIds.add(parts[1]);
                }
            } else if ("GROUP".equals(resourceType) && parts.length >= 2) {
                if ("DELETE".equals(operation)) {
                    deletedGroups.add(parts[1]);
                    groupIds.remove(parts[1]);
                } else {
                    groupIds.add(parts[1]);
                }
            }
        }
        List<DirectoryUser> users = new ArrayList<>();
        for (String userId : userIds) {
            try {
                JsonNode node = http.getJson(adminBase(cfg) + "/users/"
                        + pathEnc(userId), token);
                String username = text(node, "username");
                if (username == null) {
                    continue;
                }
                users.add(new DirectoryUser(username, text(node, "id"),
                        displayName(node, username), text(node, "email"),
                        attribute(node, "department"), attribute(node, "title"),
                        !node.has("enabled") || node.path("enabled").asBoolean(true),
                        null, userGroupNames(cfg, token, userId), tenant,
                        roleNamesForUser(cfg, token, userId)));
            } catch (DirectoryException e) {
                if (e.status() == 404) {
                    deletedUsers.add(userId);
                } else {
                    throw e;
                }
            }
        }
        List<DirectoryGroup> groups = new ArrayList<>();
        for (String groupId : groupIds) {
            try {
                JsonNode node = http.getJson(adminBase(cfg) + "/groups/"
                        + pathEnc(groupId), token);
                String name = text(node, "name");
                if (name != null) {
                    groups.add(new DirectoryGroup(name, text(node, "id"), name,
                            memberUsernames(cfg, token,
                                    "/groups/" + pathEnc(groupId) + "/members"),
                            tenant));
                }
            } catch (DirectoryException e) {
                if (e.status() == 404) {
                    deletedGroups.add(groupId);
                } else {
                    throw e;
                }
            }
        }
        return new DirectorySnapshot(users, groups, List.of(), false,
                String.valueOf(now), deletedUsers, deletedGroups);
    }

    private List<String> roleNamesForUser(DirectoryProperties.Keycloak cfg,
                                          String token, String userId) {
        try {
            List<String> names = new ArrayList<>();
            for (JsonNode role : pageAll(cfg,
                    "/users/" + pathEnc(userId) + "/role-mappings/realm", token)) {
                String name = text(role, "name");
                if (name != null && !isBuiltInRole(name)) {
                    names.add(name);
                }
            }
            return names;
        } catch (DirectoryException e) {
            return List.of();
        }
    }

    private List<DirectoryUser> fetchUsers(DirectoryProperties.Keycloak cfg, String token,
                                           String tenant, Map<String, List<String>> rolesByUser) {
        List<DirectoryUser> users = new ArrayList<>();
        for (JsonNode node : pageAll(cfg, "/users", token)) {
            String username = text(node, "username");
            if (username == null) {
                continue;
            }
            String externalId = text(node, "id");
            users.add(new DirectoryUser(username, externalId,
                    displayName(node, username), text(node, "email"),
                    attribute(node, "department"), attribute(node, "title"),
                    !node.has("enabled") || node.path("enabled").asBoolean(true),
                    null, userGroupNames(cfg, token, externalId), tenant,
                    rolesByUser.getOrDefault(username, List.of())));
        }
        return users;
    }

    private List<DirectoryGroup> fetchGroups(DirectoryProperties.Keycloak cfg, String token,
                                             String tenant) {
        Map<String, DirectoryGroup> byExternalId = new LinkedHashMap<>();
        for (JsonNode node : pageAll(cfg, "/groups", token)) {
            collectGroups(cfg, token, tenant, node, byExternalId);
        }
        return List.copyOf(byExternalId.values());
    }

    /** /groups returns top-level groups with nested subGroups; flatten both. */
    private void collectGroups(DirectoryProperties.Keycloak cfg, String token, String tenant,
                               JsonNode node, Map<String, DirectoryGroup> byExternalId) {
        String externalId = text(node, "id");
        String name = text(node, "name");
        if (externalId != null && name != null && !byExternalId.containsKey(externalId)) {
            byExternalId.put(externalId, new DirectoryGroup(name, externalId, name,
                    memberUsernames(cfg, token, "/groups/" + pathEnc(externalId) + "/members"),
                    tenant));
        }
        JsonNode subGroups = node.path("subGroups");
        if (subGroups.isArray()) {
            subGroups.forEach(sub -> collectGroups(cfg, token, tenant, sub, byExternalId));
        }
    }

    private List<DirectoryRole> fetchRoles(DirectoryProperties.Keycloak cfg, String token,
                                           String tenant) {
        List<DirectoryRole> roles = new ArrayList<>();
        for (JsonNode node : pageAll(cfg, "/roles", token)) {
            String name = text(node, "name");
            if (name == null || isBuiltInRole(name)) {
                continue;
            }
            roles.add(new DirectoryRole(name, text(node, "id"), name,
                    memberUsernames(cfg, token, "/roles/" + pathEnc(name) + "/users"), tenant));
        }
        return roles;
    }

    private Map<String, List<String>> roleNamesByUsername(DirectoryProperties.Keycloak cfg,
                                                           String token) {
        Map<String, List<String>> byUser = new HashMap<>();
        for (DirectoryRole role : fetchRoles(cfg, token, null)) {
            for (String member : role.memberIds()) {
                byUser.computeIfAbsent(member, k -> new ArrayList<>()).add(role.id());
            }
        }
        return byUser;
    }

    private List<String> userGroupNames(DirectoryProperties.Keycloak cfg, String token,
                                        String userExternalId) {
        if (userExternalId == null) {
            return List.of();
        }
        try {
            List<String> names = new ArrayList<>();
            for (JsonNode group : pageAll(cfg,
                    "/users/" + pathEnc(userExternalId) + "/groups", token)) {
                String name = text(group, "name");
                if (name != null) {
                    names.add(name);
                }
            }
            return names;
        } catch (DirectoryException e) {
            return List.of(); // membership is best effort (permission differences)
        }
    }

    private List<String> memberUsernames(DirectoryProperties.Keycloak cfg, String token,
                                         String path) {
        try {
            List<String> usernames = new ArrayList<>();
            for (JsonNode member : pageAll(cfg, path, token)) {
                String username = text(member, "username");
                if (username != null) {
                    usernames.add(username);
                }
            }
            return usernames;
        } catch (DirectoryException e) {
            return List.of();
        }
    }

    /** Admin REST list endpoints return a bare JSON array, paged by first/max. */
    private List<JsonNode> pageAll(DirectoryProperties.Keycloak cfg, String path, String token) {
        int pageSize = pageSize(cfg);
        List<JsonNode> all = new ArrayList<>();
        int first = 0;
        while (true) {
            String separator = path.contains("?") ? "&" : "?";
            JsonNode page = http.getJson(adminBase(cfg) + path + separator
                    + "first=" + first + "&max=" + pageSize, token);
            int returned = 0;
            if (page.isArray()) {
                for (JsonNode node : page) {
                    all.add(node);
                    returned++;
                }
            }
            if (returned < pageSize) {
                return all;
            }
            first += returned;
        }
    }

    private String token(DirectoryProperties.Keycloak cfg) {
        String tokenUrl = base(cfg) + "/realms/" + pathEnc(realm(cfg))
                + "/protocol/openid-connect/token";
        if (cfg.getClientId() != null && !cfg.getClientId().isBlank()
                && cfg.getClientSecretRef() != null && !cfg.getClientSecretRef().isBlank()) {
            return http.clientCredentialsToken(tokenUrl, cfg.getClientId(),
                    cfg.getClientSecretRef(), null);
        }
        if (cfg.getUsername() != null && !cfg.getUsername().isBlank()
                && cfg.getPasswordRef() != null && !cfg.getPasswordRef().isBlank()) {
            return passwordGrantToken(cfg, tokenUrl);
        }
        throw new DirectoryException("Keycloak directory not configured "
                + "(base-url/realm + client-id/client-secret-ref or username/password-ref)");
    }

    /** DirectoryHttp only does client credentials, so password grant posts directly. */
    private String passwordGrantToken(DirectoryProperties.Keycloak cfg, String tokenUrl) {
        // OPERATOR egress guard before resolving password/secret;
        // pinned target held across secret resolution.
        EgressTarget target = http.checkOperatorUrl(tokenUrl);
        String clientId = cfg.getClientId() == null || cfg.getClientId().isBlank()
                ? DEFAULT_PASSWORD_CLIENT : cfg.getClientId();
        StringBuilder form = new StringBuilder("grant_type=password")
                .append("&client_id=").append(DirectoryHttp.enc(clientId))
                .append("&username=").append(DirectoryHttp.enc(cfg.getUsername()))
                .append("&password=").append(DirectoryHttp.enc(http.secret(cfg.getPasswordRef(), tokenUrl)));
        if (cfg.getClientSecretRef() != null && !cfg.getClientSecretRef().isBlank()) {
            form.append("&client_secret=").append(DirectoryHttp.enc(http.secret(cfg.getClientSecretRef(), tokenUrl)));
        }
        try {
            HttpTransport.Response response = transport.send(target, "POST",
                    Map.of("Content-Type", "application/x-www-form-urlencoded"), form.toString());
            if (response.status() >= 400) {
                throw new DirectoryException("Keycloak token endpoint returned HTTP " + response.status());
            }
            JsonNode node = mapper.readTree(response.body() == null || response.body().isBlank()
                    ? "{}" : response.body());
            String token = text(node, "access_token");
            if (token == null) {
                throw new DirectoryException("Keycloak token endpoint returned no access_token");
            }
            return token;
        } catch (DirectoryException e) {
            throw e;
        } catch (Exception e) {
            throw new DirectoryException("Keycloak password grant failed: " + e.getMessage(), e);
        }
    }

    private String adminBase(DirectoryProperties.Keycloak cfg) {
        return base(cfg) + "/admin/realms/" + pathEnc(realm(cfg));
    }

    private String base(DirectoryProperties.Keycloak cfg) {
        if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            throw new DirectoryException("Keycloak directory not configured (base-url)");
        }
        String base = cfg.getBaseUrl().trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private String realm(DirectoryProperties.Keycloak cfg) {
        return cfg.getRealm() == null || cfg.getRealm().isBlank() ? DEFAULT_REALM : cfg.getRealm().trim();
    }

    private int pageSize(DirectoryProperties.Keycloak cfg) {
        return cfg.getPageSize() <= 0 ? 100 : Math.min(cfg.getPageSize(), 1000);
    }

    private static boolean isBuiltInRole(String name) {
        return name.startsWith(DEFAULT_ROLES_PREFIX) || BUILT_IN_ROLES.contains(name);
    }

    private static String displayName(JsonNode node, String username) {
        String first = text(node, "firstName");
        String last = text(node, "lastName");
        String display = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
        return display.isBlank() ? username : display;
    }

    /** Custom user attributes are multi-valued: attributes.<name>[0], best effort. */
    private static String attribute(JsonNode node, String name) {
        JsonNode values = node.path("attributes").path(name);
        if (values.isArray() && !values.isEmpty()) {
            String value = values.get(0).asText();
            return value == null || value.isBlank() ? null : value;
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        return EntraGraphDirectoryProvider.text(node, field);
    }

    /** Path-segment encoding (form encoding would turn spaces into '+'). */
    private static String pathEnc(String value) {
        return DirectoryHttp.enc(value).replace("+", "%20");
    }
}
