package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * WSO2 Identity Server directory read via its SCIM2 query API
 * (GET {base}/Users|Groups, startIndex/count paging, Resources envelope).
 * Auth: OAuth2 client credentials with internal_user_mgt_list /
 * internal_group_mgt_view scopes, or a static bearer secret:// token.
 * Tenant form: base-url https://host:9443/t/&lt;tenant-domain&gt;/scim2.
 */
@Component
public class Wso2ScimDirectoryProvider implements IdentityDirectoryProvider {
    private final DirectoryProperties properties;
    private final DirectoryHttp http;

    public Wso2ScimDirectoryProvider(DirectoryProperties properties, DirectoryHttp http) {
        this.properties = properties;
        this.http = http;
    }

    @Override public String source() { return DirectoryProperties.TYPE_WSO2; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        return fetchUsers(tenantId, null);
    }

    private List<DirectoryUser> fetchUsers(String tenantId, String filter) {
        DirectoryProperties.Wso2 cfg = properties.getWso2();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        List<DirectoryUser> users = new ArrayList<>();
        for (JsonNode node : pageAll(cfg, "/Users", token, filter)) {
            String userName = stripDomain(
                    EntraGraphDirectoryProvider.text(node, "userName"));
            if (userName == null) {
                continue;
            }
            String display = EntraGraphDirectoryProvider.text(node, "displayName");
            if (display == null) {
                JsonNode name = node.path("name");
                String given = EntraGraphDirectoryProvider.text(name, "givenName");
                String family = EntraGraphDirectoryProvider.text(name, "familyName");
                display = ((given == null ? "" : given) + " " + (family == null ? "" : family)).trim();
            }
            users.add(new DirectoryUser(userName,
                    firstNonBlank(EntraGraphDirectoryProvider.text(node, "externalId"),
                            EntraGraphDirectoryProvider.text(node, "id")),
                    display.isBlank() ? userName : display,
                    email(node), enterpriseField(node, "department"),
                    EntraGraphDirectoryProvider.text(node, "title"),
                    !node.has("active") || node.path("active").asBoolean(true),
                    managerId(node), groupNames(node), tenant));
        }
        return users;
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        return fetchGroups(tenantId, null);
    }

    private List<DirectoryGroup> fetchGroups(String tenantId, String filter) {
        DirectoryProperties.Wso2 cfg = properties.getWso2();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        List<DirectoryGroup> groups = new ArrayList<>();
        for (JsonNode node : pageAll(cfg, "/Groups", token, filter)) {
            String name = EntraGraphDirectoryProvider.text(node, "displayName");
            if (name == null) {
                continue;
            }
            List<String> members = new ArrayList<>();
            JsonNode memberNodes = node.path("members");
            if (memberNodes.isArray()) {
                memberNodes.forEach(m -> {
                    String display = EntraGraphDirectoryProvider.text(m, "display");
                    String value = EntraGraphDirectoryProvider.text(m, "value");
                    members.add(display != null ? display : value);
                });
            }
            groups.add(new DirectoryGroup(stripDomain(name),
                    firstNonBlank(EntraGraphDirectoryProvider.text(node, "externalId"),
                            EntraGraphDirectoryProvider.text(node, "id")),
                    name, members.stream().filter(m -> m != null).toList(), tenant));
        }
        return groups;
    }

    /**
     * Incremental via SCIM filter on meta.lastModified when the server
     * supports it; unsupported filter (400) falls back to a full
     * snapshot. Deletions are not visible via lastModified — daily
     * full reconcile tombstones them.
     */
    @Override
    public DirectorySnapshot snapshot(String tenantId, String watermark,
                                      boolean fullReconcile) {
        DirectoryProperties.Wso2 cfg = properties.getWso2();
        String now = java.time.Instant.now().toString();
        if (!cfg.isDeltaEnabled() || fullReconcile
                || watermark == null || watermark.isBlank()) {
            return new DirectorySnapshot(listUsers(tenantId),
                    listGroups(tenantId), List.of(), true, now);
        }
        String filter = "meta.lastModified gt \"" + watermark + "\"";
        try {
            return new DirectorySnapshot(fetchUsers(tenantId, filter),
                    fetchGroups(tenantId, filter), List.of(), false, now);
        } catch (DirectoryException e) {
            if (e.status() == 400) {
                return new DirectorySnapshot(listUsers(tenantId),
                        listGroups(tenantId), List.of(), true, now);
            }
            throw e;
        }
    }

    private List<JsonNode> pageAll(DirectoryProperties.Wso2 cfg, String path,
                                   String token, String filter) {
        if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            throw new DirectoryException("WSO2 directory not configured (base-url)");
        }
        String base = cfg.getBaseUrl().endsWith("/")
                ? cfg.getBaseUrl().substring(0, cfg.getBaseUrl().length() - 1) : cfg.getBaseUrl();
        int pageSize = cfg.getPageSize() <= 0 ? 100 : cfg.getPageSize();
        List<JsonNode> all = new ArrayList<>();
        int startIndex = 1;
        while (true) {
            String url = base + path + "?startIndex=" + startIndex + "&count=" + pageSize
                    + (filter == null ? "" : "&filter=" + DirectoryHttp.enc(filter));
            JsonNode page = http.getJson(url, token);
            JsonNode resources = page.path("Resources");
            int returned = 0;
            if (resources.isArray()) {
                for (JsonNode resource : resources) {
                    all.add(resource);
                    returned++;
                }
            }
            long total = page.path("totalResults").asLong(all.size());
            if (returned == 0 || all.size() >= total) {
                return all;
            }
            startIndex += returned;
        }
    }

    private String token(DirectoryProperties.Wso2 cfg) {
        if (cfg.getBearerTokenRef() != null && !cfg.getBearerTokenRef().isBlank()) {
            return http.secret(cfg.getBearerTokenRef(), cfg.getBaseUrl());
        }
        if (cfg.getTokenUrl() == null || cfg.getClientId() == null) {
            throw new DirectoryException("WSO2 directory not configured (token-url/client-id/client-secret-ref or bearer-token-ref)");
        }
        return http.clientCredentialsToken(cfg.getTokenUrl(), cfg.getClientId(),
                cfg.getClientSecretRef(), cfg.getScope());
    }

    private static String email(JsonNode node) {
        JsonNode emails = node.path("emails");
        if (emails.isArray()) {
            for (JsonNode email : emails) {
                if (email.path("primary").asBoolean(false)) {
                    return EntraGraphDirectoryProvider.text(email, "value");
                }
            }
            if (!emails.isEmpty()) {
                return EntraGraphDirectoryProvider.text(emails.get(0), "value");
            }
        }
        return null;
    }

    private static String enterpriseField(JsonNode node, String field) {
        return EntraGraphDirectoryProvider.text(
                node.path("urn:ietf:params:scim:schemas:extension:enterprise:2.0:User"), field);
    }

    private static String managerId(JsonNode node) {
        JsonNode manager = node.path("urn:ietf:params:scim:schemas:extension:enterprise:2.0:User").path("manager");
        String value = EntraGraphDirectoryProvider.text(manager, "value");
        return value != null ? value : EntraGraphDirectoryProvider.text(manager, "displayName");
    }

    private static List<String> groupNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        JsonNode groups = node.path("groups");
        if (groups.isArray()) {
            groups.forEach(g -> {
                String display = EntraGraphDirectoryProvider.text(g, "display");
                if (display != null) {
                    names.add(stripDomain(display));
                }
            });
        }
        return names;
    }

    /** Asgardeo prefixes the user-store domain: DEFAULT/admin -> admin. */
    public static String stripDomain(String value) {
        if (value == null) {
            return null;
        }
        int slash = value.indexOf('/');
        return slash > 0 && value.substring(0, slash)
                .equals(value.substring(0, slash).toUpperCase())
                ? value.substring(slash + 1) : value;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null ? a : b;
    }
}
