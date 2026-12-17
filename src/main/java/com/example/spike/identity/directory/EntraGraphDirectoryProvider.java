package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Microsoft Entra ID via Microsoft Graph (application permissions
 * User.Read.All / Group.Read.All, client credentials, scope
 * https://graph.microsoft.com/.default). Read-only query with
 * @odata.nextLink paging; optional base-group transitive-member scoping
 * and OData base filters keep the tenant-wide read permission bounded.
 */
@Component
public class EntraGraphDirectoryProvider implements IdentityDirectoryProvider {
    private static final String USER_SELECT =
            "id,userPrincipalName,displayName,mail,givenName,surname,department,jobTitle,companyName,accountEnabled";
    private static final String GROUP_SELECT = "id,displayName,groupTypes,mailEnabled,securityEnabled";

    private final DirectoryProperties properties;
    private final DirectoryHttp http;

    public EntraGraphDirectoryProvider(DirectoryProperties properties, DirectoryHttp http) {
        this.properties = properties;
        this.http = http;
    }

    @Override public String source() { return DirectoryProperties.TYPE_ENTRA; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        DirectoryProperties.Entra cfg = properties.getEntra();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        Set<String> baseMembers = baseGroupMemberIds(cfg, token);
        StringBuilder url = new StringBuilder(base(cfg)).append("/users?$select=").append(USER_SELECT)
                .append("&$top=").append(pageSize(cfg));
        if (cfg.getUserFilter() != null && !cfg.getUserFilter().isBlank()) {
            url.append("&$filter=").append(DirectoryHttp.enc(cfg.getUserFilter()));
        }
        List<DirectoryUser> users = new ArrayList<>();
        for (JsonNode node : pageAll(url.toString(), token)) {
            String objectId = text(node, "id");
            if (baseMembers != null && !baseMembers.contains(objectId)) {
                continue;
            }
            String upn = text(node, "userPrincipalName");
            String id = "id".equalsIgnoreCase(cfg.getUserIdAttribute()) ? objectId : upn;
            if (id == null || id.isBlank()) {
                continue;
            }
            String manager = managerExternalId(cfg, token, objectId);
            users.add(new DirectoryUser(id, objectId, text(node, "displayName"),
                    firstNonBlank(text(node, "mail"), upn),
                    firstNonBlank(text(node, "department"), text(node, "companyName")),
                    text(node, "jobTitle"),
                    !node.has("accountEnabled") || node.path("accountEnabled").asBoolean(true),
                    manager, List.of(), tenant));
        }
        // Attach group keys (displayName) via group membership, best effort.
        Map<String, List<String>> groupsByUser = groupKeysByUser(cfg, token, users);
        return users.stream().map(u -> new DirectoryUser(u.id(), u.externalId(), u.displayName(),
                u.email(), u.department(), u.jobTitle(), u.active(), u.managerExternalId(),
                groupsByUser.getOrDefault(u.externalId(), List.of()), u.tenantId())).toList();
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        DirectoryProperties.Entra cfg = properties.getEntra();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        StringBuilder url = new StringBuilder(base(cfg)).append("/groups?$select=").append(GROUP_SELECT)
                .append("&$top=").append(pageSize(cfg));
        if (cfg.getGroupFilter() != null && !cfg.getGroupFilter().isBlank()) {
            url.append("&$filter=").append(DirectoryHttp.enc(cfg.getGroupFilter()));
        }
        List<DirectoryGroup> groups = new ArrayList<>();
        for (JsonNode node : pageAll(url.toString(), token)) {
            String objectId = text(node, "id");
            String name = text(node, "displayName");
            if (objectId == null || name == null) {
                continue;
            }
            groups.add(new DirectoryGroup(name, objectId, name,
                    memberUserIds(cfg, token, objectId), tenant));
        }
        return groups;
    }

    private Map<String, List<String>> groupKeysByUser(DirectoryProperties.Entra cfg, String token,
                                                      List<DirectoryUser> users) {
        Map<String, String> idByExternal = new HashMap<>();
        users.forEach(u -> idByExternal.put(u.externalId(), u.id()));
        Map<String, List<String>> byUser = new HashMap<>();
        for (DirectoryGroup group : listGroupsRaw(cfg, token)) {
            for (String memberExternalId : group.memberIds()) {
                if (idByExternal.containsKey(memberExternalId)) {
                    byUser.computeIfAbsent(memberExternalId, k -> new ArrayList<>()).add(group.id());
                }
            }
        }
        return byUser;
    }

    /** Groups with member external ids (unresolved), shared by listUsers/listGroups paths. */
    private List<DirectoryGroup> listGroupsRaw(DirectoryProperties.Entra cfg, String token) {
        StringBuilder url = new StringBuilder(base(cfg)).append("/groups?$select=").append(GROUP_SELECT)
                .append("&$top=").append(pageSize(cfg));
        if (cfg.getGroupFilter() != null && !cfg.getGroupFilter().isBlank()) {
            url.append("&$filter=").append(DirectoryHttp.enc(cfg.getGroupFilter()));
        }
        List<DirectoryGroup> groups = new ArrayList<>();
        for (JsonNode node : pageAll(url.toString(), token)) {
            String objectId = text(node, "id");
            String name = text(node, "displayName");
            if (objectId == null || name == null) {
                continue;
            }
            groups.add(new DirectoryGroup(name, objectId, name,
                    memberExternalIds(cfg, token, objectId), properties.getTenantId()));
        }
        return groups;
    }

    private List<String> memberExternalIds(DirectoryProperties.Entra cfg, String token, String groupId) {
        try {
            List<String> ids = new ArrayList<>();
            for (JsonNode member : pageAll(base(cfg) + "/groups/" + groupId
                    + "/transitiveMembers/microsoft.graph.user?$select=id,userPrincipalName", token)) {
                String id = text(member, "id");
                if (id != null) {
                    ids.add(id);
                }
            }
            return ids;
        } catch (DirectoryException e) {
            return List.of(); // membership is best effort (permission/shape differences)
        }
    }

    private List<String> memberUserIds(DirectoryProperties.Entra cfg, String token, String groupId) {
        // Resolve to business ids when userIdAttribute=UPN via a member select.
        try {
            List<String> ids = new ArrayList<>();
            for (JsonNode member : pageAll(base(cfg) + "/groups/" + groupId
                    + "/transitiveMembers/microsoft.graph.user?$select=id,userPrincipalName", token)) {
                String id = "id".equalsIgnoreCase(cfg.getUserIdAttribute())
                        ? text(member, "id") : text(member, "userPrincipalName");
                if (id != null) {
                    ids.add(id);
                }
            }
            return ids;
        } catch (DirectoryException e) {
            return List.of();
        }
    }

    private Set<String> baseGroupMemberIds(DirectoryProperties.Entra cfg, String token) {
        if (cfg.getBaseGroupId() == null || cfg.getBaseGroupId().isBlank()) {
            return null;
        }
        return new HashSet<>(memberExternalIds(cfg, token, cfg.getBaseGroupId()));
    }

    private String managerExternalId(DirectoryProperties.Entra cfg, String token, String userObjectId) {
        try {
            JsonNode manager = http.getJson(base(cfg) + "/users/" + userObjectId + "/manager?$select=id", token);
            return text(manager, "id");
        } catch (DirectoryException e) {
            return null; // no manager set -> Graph 404; not a sync failure
        }
    }

    private List<JsonNode> pageAll(String firstUrl, String token) {
        List<JsonNode> all = new ArrayList<>();
        String url = firstUrl;
        while (url != null && !url.isBlank()) {
            JsonNode page = http.getJson(url, token);
            JsonNode value = page.path("value");
            if (value.isArray()) {
                value.forEach(all::add);
            }
            JsonNode next = page.get("@odata.nextLink");
            url = next == null ? null : next.asText();
        }
        return all;
    }

    private String token(DirectoryProperties.Entra cfg) {
        if (cfg.getClientId() == null || cfg.getTenantId() == null && cfg.getTokenUrl() == null) {
            throw new DirectoryException("Entra directory not configured (tenant-id/client-id/client-secret-ref)");
        }
        String tokenUrl = cfg.getTokenUrl() != null && !cfg.getTokenUrl().isBlank()
                ? cfg.getTokenUrl()
                : "https://login.microsoftonline.com/" + cfg.getTenantId() + "/oauth2/v2.0/token";
        return http.clientCredentialsToken(tokenUrl, cfg.getClientId(), cfg.getClientSecretRef(), cfg.getScope());
    }

    private String base(DirectoryProperties.Entra cfg) {
        String base = cfg.getGraphBaseUrl() == null ? "https://graph.microsoft.com/v1.0" : cfg.getGraphBaseUrl();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private int pageSize(DirectoryProperties.Entra cfg) {
        return cfg.getPageSize() <= 0 ? 100 : Math.min(cfg.getPageSize(), 999);
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() || value.asText().isBlank() ? null : value.asText();
    }

    private static String firstNonBlank(String a, String b) {
        return a != null ? a : b;
    }
}
