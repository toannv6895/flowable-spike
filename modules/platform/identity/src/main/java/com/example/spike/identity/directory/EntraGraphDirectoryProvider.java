package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.mapping.GroupMappingService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Microsoft Entra ID via Microsoft Graph (application permissions
 * User.Read.All / Group.Read.All, client credentials, scope
 * https://graph.microsoft.com/.default). Read-only query with
 * @odata.nextLink paging; optional base-group transitive-member scoping
 * and OData base filters keep the tenant-wide read permission bounded.
 *
 * <p>Group keys come from the objectId->groupKey mapping table
 * ({@link GroupMappingService}): displayName is neither unique nor
 * immutable, so the first sight auto-creates a canonical key
 * (displayName, or displayName#shortObjectId on collision) that then
 * survives renames and duplicate display names. Without the mapping
 * service (unit construction) keys fall back to the same canonical
 * rule computed within the batch.
 *
 * <p>Manager lookup uses Graph $batch (20 sub-requests per call)
 * instead of one request per user. Incremental sync uses Graph delta
 * query (/users/delta + /groups/delta, deltaLink watermark stored as
 * JSON); @removed entries become explicit deletions, and an expired
 * delta token (HTTP 410) falls back to a full snapshot. Groups
 * overage resolution reads /users/{id}/transitiveMemberOf.
 */
@Component
public class EntraGraphDirectoryProvider implements IdentityDirectoryProvider {
    private static final String USER_SELECT =
            "id,userPrincipalName,displayName,mail,givenName,surname,department,jobTitle,companyName,accountEnabled";
    private static final String GROUP_SELECT = "id,displayName,groupTypes,mailEnabled,securityEnabled";
    private static final int BATCH_SIZE = 20;

    private final DirectoryProperties properties;
    private final DirectoryHttp http;
    private final GroupMappingService groupMappings;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public EntraGraphDirectoryProvider(DirectoryProperties properties, DirectoryHttp http,
                                       ObjectProvider<GroupMappingService> groupMappings) {
        this.properties = properties;
        this.http = http;
        this.groupMappings = groupMappings == null ? null : groupMappings.getIfAvailable();
    }

    public EntraGraphDirectoryProvider(DirectoryProperties properties, DirectoryHttp http) {
        this(properties, http, null);
    }

    @Override public String source() { return DirectoryProperties.TYPE_ENTRA; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        DirectoryProperties.Entra cfg = properties.getEntra();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        List<DirectoryGroup> groups = fetchGroups(cfg, token, tenant);
        return fetchUsers(cfg, token, tenant, groups);
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        DirectoryProperties.Entra cfg = properties.getEntra();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchGroups(cfg, token, tenant);
    }

    @Override
    public DirectorySnapshot snapshot(String tenantId, String watermark,
                                      boolean fullReconcile) {
        DirectoryProperties.Entra cfg = properties.getEntra();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        if (!cfg.isDeltaEnabled()) {
            List<DirectoryGroup> groups = listGroups(tenant);
            return new DirectorySnapshot(listUsers(tenant), groups,
                    List.of(), true, null);
        }
        String token = token(cfg);
        Map<String, String> links = parseWatermark(watermark);
        boolean incremental = !fullReconcile && links.containsKey("users")
                && links.containsKey("groups");
        try {
            DeltaPage userDelta = deltaPage(cfg, token, incremental
                    ? links.get("users")
                    : base(cfg) + "/users/delta?$select=" + USER_SELECT
                            + "&$top=" + pageSize(cfg));
            DeltaPage groupDelta = deltaPage(cfg, token, incremental
                    ? links.get("groups")
                    : base(cfg) + "/groups/delta?$select=" + GROUP_SELECT
                            + "&$top=" + pageSize(cfg));
            String newWatermark = writeWatermark(userDelta.deltaLink(),
                    groupDelta.deltaLink());
            if (!incremental) {
                // Initial delta round = full state + deltaLinks for next time.
                List<DirectoryGroup> groups = groupsFromNodes(cfg, token, tenant,
                        groupDelta.nodes());
                List<DirectoryUser> users = usersFromNodes(cfg, token, tenant,
                        userDelta.nodes(), groups);
                return new DirectorySnapshot(users, groups, List.of(), true,
                        newWatermark);
            }
            List<String> deletedUsers = removedIds(userDelta.nodes());
            List<String> deletedGroups = removedIds(groupDelta.nodes());
            List<JsonNode> changedGroups = alive(groupDelta.nodes());
            List<DirectoryGroup> groups = groupsFromNodes(cfg, token, tenant,
                    changedGroups);
            List<DirectoryUser> users = usersFromNodes(cfg, token, tenant,
                    alive(userDelta.nodes()), groups);
            return new DirectorySnapshot(users, groups, List.of(), false,
                    newWatermark, deletedUsers, deletedGroups);
        } catch (DirectoryException e) {
            if (incremental && e.status() == 410) {
                // Delta token expired: full snapshot re-establishes state.
                return snapshot(tenantId, null, true);
            }
            throw e;
        }
    }

    /**
     * Groups overage resolution: transitive group membership of one user
     * (objectId or UPN) mapped to business group keys.
     */
    public List<String> groupKeysForUser(String tenantId, String userObjectIdOrUpn) {
        DirectoryProperties.Entra cfg = properties.getEntra();
        String token = token(cfg);
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        List<GroupMappingService.GroupRef> refs = new ArrayList<>();
        for (JsonNode node : pageAll(base(cfg) + "/users/"
                + DirectoryHttp.enc(userObjectIdOrUpn)
                + "/transitiveMemberOf/microsoft.graph.group?$select=id,displayName",
                token)) {
            String objectId = text(node, "id");
            if (objectId != null) {
                refs.add(new GroupMappingService.GroupRef(objectId,
                        text(node, "displayName")));
            }
        }
        Map<String, String> keys = resolveKeys(tenant, refs);
        return refs.stream().map(r -> keys.get(r.externalId()))
                .filter(k -> k != null).distinct().sorted().toList();
    }

    // ------------------------------------------------------------ fetch

    private List<DirectoryUser> fetchUsers(DirectoryProperties.Entra cfg, String token,
                                           String tenant, List<DirectoryGroup> groups) {
        StringBuilder url = new StringBuilder(base(cfg)).append("/users?$select=").append(USER_SELECT)
                .append("&$top=").append(pageSize(cfg));
        if (cfg.getUserFilter() != null && !cfg.getUserFilter().isBlank()) {
            url.append("&$filter=").append(DirectoryHttp.enc(cfg.getUserFilter()));
        }
        return usersFromNodes(cfg, token, tenant, pageAll(url.toString(), token), groups);
    }

    private List<DirectoryUser> usersFromNodes(DirectoryProperties.Entra cfg, String token,
                                               String tenant, List<JsonNode> nodes,
                                               List<DirectoryGroup> groups) {
        Set<String> baseMembers = baseGroupMemberIds(cfg, token);
        Map<String, List<String>> groupsByExternal = new HashMap<>();
        for (DirectoryGroup group : groups) {
            for (String memberExternalId : group.memberIds()) {
                groupsByExternal.computeIfAbsent(memberExternalId,
                        k -> new ArrayList<>()).add(group.id());
            }
        }
        List<JsonNode> kept = new ArrayList<>();
        for (JsonNode node : nodes) {
            String objectId = text(node, "id");
            if (objectId == null || (baseMembers != null && !baseMembers.contains(objectId))) {
                continue;
            }
            String id = "id".equalsIgnoreCase(cfg.getUserIdAttribute())
                    ? objectId : text(node, "userPrincipalName");
            if (id != null && !id.isBlank()) {
                kept.add(node);
            }
        }
        Map<String, String> managers = managerExternalIds(cfg, token,
                kept.stream().map(n -> text(n, "id")).toList());
        List<DirectoryUser> users = new ArrayList<>();
        for (JsonNode node : kept) {
            String objectId = text(node, "id");
            String upn = text(node, "userPrincipalName");
            String id = "id".equalsIgnoreCase(cfg.getUserIdAttribute()) ? objectId : upn;
            // Group memberIds carry business ids; translate via external map
            // only when member ids are external (delta path) — fetchGroups
            // already stores business ids, so match on both.
            List<String> userGroups = new ArrayList<>(
                    groupsByExternal.getOrDefault(objectId, List.of()));
            if (userGroups.isEmpty()) {
                userGroups = groupsByExternal.getOrDefault(id, List.of());
            }
            users.add(new DirectoryUser(id, objectId, text(node, "displayName"),
                    firstNonBlank(text(node, "mail"), upn),
                    firstNonBlank(text(node, "department"), text(node, "companyName")),
                    text(node, "jobTitle"),
                    !node.has("accountEnabled") || node.path("accountEnabled").asBoolean(true),
                    managers.get(objectId), userGroups, tenant));
        }
        return users;
    }

    private List<DirectoryGroup> fetchGroups(DirectoryProperties.Entra cfg, String token,
                                             String tenant) {
        StringBuilder url = new StringBuilder(base(cfg)).append("/groups?$select=").append(GROUP_SELECT)
                .append("&$top=").append(pageSize(cfg));
        if (cfg.getGroupFilter() != null && !cfg.getGroupFilter().isBlank()) {
            url.append("&$filter=").append(DirectoryHttp.enc(cfg.getGroupFilter()));
        }
        return groupsFromNodes(cfg, token, tenant, pageAll(url.toString(), token));
    }

    private List<DirectoryGroup> groupsFromNodes(DirectoryProperties.Entra cfg, String token,
                                                 String tenant, List<JsonNode> nodes) {
        List<GroupMappingService.GroupRef> refs = new ArrayList<>();
        for (JsonNode node : nodes) {
            String objectId = text(node, "id");
            String name = text(node, "displayName");
            if (objectId != null && name != null) {
                refs.add(new GroupMappingService.GroupRef(objectId, name));
            }
        }
        Map<String, String> keys = resolveKeys(tenant, refs);
        List<DirectoryGroup> groups = new ArrayList<>();
        for (GroupMappingService.GroupRef ref : refs) {
            String key = keys.get(ref.externalId());
            if (key == null) {
                continue; // mapping disabled by admin
            }
            groups.add(new DirectoryGroup(key, ref.externalId(), ref.displayName(),
                    memberUserIds(cfg, token, ref.externalId()), tenant));
        }
        return groups;
    }

    private Map<String, String> resolveKeys(String tenant,
            List<GroupMappingService.GroupRef> refs) {
        if (groupMappings != null) {
            return groupMappings.resolveBatch(tenant, source(), refs);
        }
        Map<String, Integer> counts = new HashMap<>();
        refs.forEach(r -> counts.merge(r.displayName(), 1, Integer::sum));
        Map<String, String> keys = new HashMap<>();
        Map<String, String> owner = new HashMap<>();
        for (GroupMappingService.GroupRef ref : refs) {
            String key = GroupMappingService.canonicalKey(ref, counts, owner);
            keys.put(ref.externalId(), key);
            owner.put(key, ref.externalId());
        }
        return keys;
    }

    // ------------------------------------------------------------ delta

    private record DeltaPage(List<JsonNode> nodes, String deltaLink) {}

    private DeltaPage deltaPage(DirectoryProperties.Entra cfg, String token, String firstUrl) {
        List<JsonNode> all = new ArrayList<>();
        String url = firstUrl;
        String deltaLink = null;
        while (url != null && !url.isBlank()) {
            JsonNode page = http.getJson(url, token,
                    Map.of("ConsistencyLevel", "eventual"));
            JsonNode value = page.path("value");
            if (value.isArray()) {
                value.forEach(all::add);
            }
            JsonNode next = page.get("@odata.nextLink");
            JsonNode delta = page.get("@odata.deltaLink");
            if (delta != null && !delta.isNull()) {
                deltaLink = delta.asText();
            }
            url = next == null || next.isNull() ? null : next.asText();
        }
        return new DeltaPage(all, deltaLink);
    }

    private static List<JsonNode> alive(List<JsonNode> nodes) {
        return nodes.stream().filter(n -> !n.has("@removed")).toList();
    }

    private static List<String> removedIds(List<JsonNode> nodes) {
        return nodes.stream().filter(n -> n.has("@removed"))
                .map(n -> text(n, "id")).filter(id -> id != null).toList();
    }

    private Map<String, String> parseWatermark(String watermark) {
        if (watermark == null || watermark.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = mapper.readTree(watermark);
            Map<String, String> links = new HashMap<>();
            if (node.hasNonNull("users")) {
                links.put("users", node.get("users").asText());
            }
            if (node.hasNonNull("groups")) {
                links.put("groups", node.get("groups").asText());
            }
            return links;
        } catch (Exception e) {
            return Map.of(); // foreign watermark -> initial delta round
        }
    }

    private String writeWatermark(String users, String groups) {
        if (users == null && groups == null) {
            return null;
        }
        Map<String, String> links = new LinkedHashMap<>();
        if (users != null) {
            links.put("users", users);
        }
        if (groups != null) {
            links.put("groups", groups);
        }
        try {
            return mapper.writeValueAsString(links);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------ members/manager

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
            return List.of();
        }
    }

    private List<String> memberUserIds(DirectoryProperties.Entra cfg, String token, String groupId) {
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

    /**
     * Manager external ids for many users: Graph $batch in chunks of 20
     * (one HTTP call per chunk), falling back to per-user GET when batch
     * is disabled or the batch call fails. 404 sub-responses (no manager)
     * are simply absent.
     */
    Map<String, String> managerExternalIds(DirectoryProperties.Entra cfg, String token,
                                           List<String> userObjectIds) {
        Map<String, String> managers = new HashMap<>();
        if (userObjectIds.isEmpty()) {
            return managers;
        }
        if (!cfg.isManagerBatch()) {
            userObjectIds.forEach(id -> {
                String manager = managerExternalId(cfg, token, id);
                if (manager != null) {
                    managers.put(id, manager);
                }
            });
            return managers;
        }
        for (int from = 0; from < userObjectIds.size(); from += BATCH_SIZE) {
            List<String> chunk = userObjectIds.subList(from,
                    Math.min(userObjectIds.size(), from + BATCH_SIZE));
            try {
                List<Map<String, Object>> requests = new ArrayList<>();
                for (int i = 0; i < chunk.size(); i++) {
                    requests.add(Map.of("id", String.valueOf(i), "method", "GET",
                            "url", "/users/" + chunk.get(i) + "/manager?$select=id"));
                }
                String body = mapper.writeValueAsString(Map.of("requests", requests));
                JsonNode response = http.postJson(base(cfg) + "/$batch", token, body);
                for (JsonNode item : response.path("responses")) {
                    int index = item.path("id").asInt(-1);
                    if (index < 0 || index >= chunk.size()
                            || item.path("status").asInt(0) >= 400) {
                        continue;
                    }
                    String manager = text(item.path("body"), "id");
                    if (manager != null) {
                        managers.put(chunk.get(index), manager);
                    }
                }
            } catch (Exception e) {
                chunk.forEach(id -> {
                    String manager = managerExternalId(cfg, token, id);
                    if (manager != null) {
                        managers.put(id, manager);
                    }
                });
            }
        }
        return managers;
    }

    private String managerExternalId(DirectoryProperties.Entra cfg, String token, String userObjectId) {
        try {
            JsonNode manager = http.getJson(base(cfg) + "/users/" + userObjectId + "/manager?$select=id", token);
            return text(manager, "id");
        } catch (DirectoryException e) {
            return null;
        }
    }

    private List<JsonNode> pageAll(String firstUrl, String token) {
        List<JsonNode> all = new ArrayList<>();
        String url = firstUrl;
        while (url != null && !url.isBlank()) {
            JsonNode page = http.getJson(url, token,
                    Map.of("ConsistencyLevel", "eventual"));
            JsonNode value = page.path("value");
            if (value.isArray()) {
                value.forEach(all::add);
            }
            JsonNode next = page.get("@odata.nextLink");
            url = next == null || next.isNull() ? null : next.asText();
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
