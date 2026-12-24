package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Okta directory read via the Okta Management API
 * ({@code {base}/api/v1/users|groups}, limit/after cursor paging) with an
 * SSWS API token ({@code Authorization: SSWS <token>}, secret:// only) —
 * DirectoryHttp only sends Bearer, so this adapter calls HttpTransport
 * directly. Paging follows the {@code Link: <...>; rel="next"} header when
 * the transport surfaces response headers, and otherwise falls back to
 * {@code after=<last id>} on a full page. Okta has no realm-role concept
 * separate from groups in this model: groups serve as both work queue and
 * permission bundle, so snapshot roles are always empty and the built-in
 * Everyone group is dropped. Read-only.
 */
@Component
public class OktaDirectoryProvider implements IdentityDirectoryProvider {
    private static final String EVERYONE_GROUP = "Everyone";
    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final Pattern NEXT_LINK = Pattern.compile("<([^>]+)>\\s*;\\s*rel=\"next\"");

    private final DirectoryProperties properties;
    private final HttpTransport transport;
    private final SecretResolver secrets;
    private final EgressGuard egressGuard;
    /** Non-null = tenant-authored config, tenant-bound secret. */
    private final String tenantId;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public OktaDirectoryProvider(DirectoryProperties properties, HttpTransport transport,
                                 SecretResolver secrets, EgressGuard egressGuard) {
        this(properties, transport, secrets, egressGuard, null);
    }

    public OktaDirectoryProvider(DirectoryProperties properties,
                                 HttpTransport transport,
                                 SecretResolver secrets,
                                 EgressGuard egressGuard, String tenantId) {
        this.properties = properties;
        this.transport = transport;
        this.secrets = secrets;
        this.egressGuard = egressGuard;
        this.tenantId = tenantId;
    }

    public OktaDirectoryProvider(DirectoryProperties properties, HttpTransport transport,
                                 SecretResolver secrets) {
        this(properties, transport, secrets,
                new EgressGuard(EgressGuard.defaultResolver()));
    }

    @Override public String source() { return DirectoryProperties.TYPE_OKTA; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        DirectoryProperties.Okta cfg = properties.getOkta();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchUsers(cfg, tenant, groupNamesByLogin(cfg));
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        DirectoryProperties.Okta cfg = properties.getOkta();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchGroups(cfg, tenant);
    }

    @Override
    public DirectorySnapshot snapshot(String tenantId, String watermark,
                                      boolean fullReconcile) {
        DirectoryProperties.Okta cfg = properties.getOkta();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        String now = java.time.Instant.now().toString();
        boolean incremental = cfg.isDeltaEnabled() && !fullReconcile
                && watermark != null && !watermark.isBlank();
        if (incremental) {
            try {
                return incrementalSnapshot(cfg, tenant, watermark, now);
            } catch (DirectoryException e) {
                if (e.status() != 400 && e.status() != 403) {
                    throw e;
                }
                // System Log unavailable/retention passed: snapshot fallback.
            }
        }
        List<DirectoryGroup> groups = fetchGroups(cfg, tenant);
        Map<String, List<String>> groupsByLogin = new HashMap<>();
        for (DirectoryGroup group : groups) {
            for (String member : group.memberIds()) {
                groupsByLogin.computeIfAbsent(member, k -> new ArrayList<>()).add(group.id());
            }
        }
        // Roles intentionally empty: Okta groups double as permission bundles.
        return new DirectorySnapshot(fetchUsers(cfg, tenant, groupsByLogin), groups,
                List.of(), true, now);
    }

    /**
     * Incremental via System Log since the watermark: lifecycle/group
     * events name the changed user/group ids; deletes become explicit
     * deletions, everything else is re-fetched by id.
     */
    private DirectorySnapshot incrementalSnapshot(DirectoryProperties.Okta cfg,
            String tenant, String since, String now) {
        String filter = "eventType sw \"user.lifecycle.\" or "
                + "eventType sw \"group.\" or "
                + "eventType sw \"user.account.\"";
        List<JsonNode> events = pageAll(cfg, "/api/v1/logs?since="
                + DirectoryHttp.enc(since) + "&filter="
                + DirectoryHttp.enc(filter));
        java.util.Set<String> userIds = new java.util.LinkedHashSet<>();
        java.util.Set<String> groupIds = new java.util.LinkedHashSet<>();
        List<String> deletedUsers = new ArrayList<>();
        List<String> deletedGroups = new ArrayList<>();
        for (JsonNode event : events) {
            String type = text(event, "eventType");
            if (type == null) {
                continue;
            }
            for (JsonNode target : event.path("target")) {
                String id = text(target, "id");
                String targetType = text(target, "type");
                if (id == null) {
                    continue;
                }
                if ("User".equals(targetType)) {
                    if (type.contains("delete")) {
                        deletedUsers.add(id);
                        userIds.remove(id);
                    } else {
                        userIds.add(id);
                    }
                } else if ("UserGroup".equals(targetType)) {
                    if (type.contains("delete")) {
                        deletedGroups.add(id);
                        groupIds.remove(id);
                    } else {
                        groupIds.add(id);
                    }
                }
            }
        }
        List<DirectoryGroup> groups = new ArrayList<>();
        Map<String, List<String>> groupsByLogin = new HashMap<>();
        for (String groupId : groupIds) {
            try {
                JsonNode node = getOne(cfg, "/api/v1/groups/"
                        + DirectoryHttp.enc(groupId));
                String name = text(node.path("profile"), "name");
                if (name == null || EVERYONE_GROUP.equals(name)) {
                    continue;
                }
                List<String> members = memberLogins(cfg, groupId);
                groups.add(new DirectoryGroup(name, text(node, "id"), name,
                        members, tenant));
                members.forEach(m -> groupsByLogin
                        .computeIfAbsent(m, k -> new ArrayList<>()).add(name));
            } catch (DirectoryException e) {
                if (e.status() == 404) {
                    deletedGroups.add(groupId);
                } else {
                    throw e;
                }
            }
        }
        List<DirectoryUser> users = new ArrayList<>();
        for (String userId : userIds) {
            try {
                JsonNode node = getOne(cfg, "/api/v1/users/"
                        + DirectoryHttp.enc(userId));
                JsonNode profile = node.path("profile");
                String login = text(profile, "login");
                if (login == null) {
                    continue;
                }
                users.add(new DirectoryUser(login, text(node, "id"),
                        displayName(profile, login), text(profile, "email"),
                        text(profile, "department"), text(profile, "title"),
                        ACTIVE_STATUS.equals(text(node, "status")), null,
                        groupsByLogin.getOrDefault(login, List.of()), tenant));
            } catch (DirectoryException e) {
                if (e.status() == 404) {
                    deletedUsers.add(userId);
                } else {
                    throw e;
                }
            }
        }
        return new DirectorySnapshot(users, groups, List.of(), false, now,
                deletedUsers, deletedGroups);
    }

    private JsonNode getOne(DirectoryProperties.Okta cfg, String path) {
        HttpTransport.Response response = get(cfg, base(cfg) + path);
        return parse(response.body(), path);
    }

    private List<DirectoryUser> fetchUsers(DirectoryProperties.Okta cfg, String tenant,
                                           Map<String, List<String>> groupsByLogin) {
        List<DirectoryUser> users = new ArrayList<>();
        for (JsonNode node : pageAll(cfg, "/api/v1/users")) {
            JsonNode profile = node.path("profile");
            String login = text(profile, "login");
            if (login == null) {
                continue;
            }
            users.add(new DirectoryUser(login, text(node, "id"),
                    displayName(profile, login), text(profile, "email"),
                    text(profile, "department"), text(profile, "title"),
                    ACTIVE_STATUS.equals(text(node, "status")),
                    null, groupsByLogin.getOrDefault(login, List.of()), tenant));
        }
        return users;
    }

    private List<DirectoryGroup> fetchGroups(DirectoryProperties.Okta cfg, String tenant) {
        List<DirectoryGroup> groups = new ArrayList<>();
        for (JsonNode node : pageAll(cfg, "/api/v1/groups")) {
            String name = text(node.path("profile"), "name");
            String externalId = text(node, "id");
            if (name == null || EVERYONE_GROUP.equals(name)) {
                continue;
            }
            groups.add(new DirectoryGroup(name, externalId, name,
                    memberLogins(cfg, externalId), tenant));
        }
        return groups;
    }

    private Map<String, List<String>> groupNamesByLogin(DirectoryProperties.Okta cfg) {
        Map<String, List<String>> byLogin = new HashMap<>();
        for (DirectoryGroup group : fetchGroups(cfg, null)) {
            for (String member : group.memberIds()) {
                byLogin.computeIfAbsent(member, k -> new ArrayList<>()).add(group.id());
            }
        }
        return byLogin;
    }

    private List<String> memberLogins(DirectoryProperties.Okta cfg, String groupExternalId) {
        if (groupExternalId == null) {
            return List.of();
        }
        try {
            List<String> logins = new ArrayList<>();
            for (JsonNode member : pageAll(cfg,
                    "/api/v1/groups/" + DirectoryHttp.enc(groupExternalId) + "/users")) {
                String login = text(member.path("profile"), "login");
                if (login != null) {
                    logins.add(login);
                }
            }
            return logins;
        } catch (DirectoryException e) {
            return List.of(); // membership is best effort (permission differences)
        }
    }

    /**
     * Okta list endpoints return a bare JSON array. Follow the Link rel=next
     * URL when present; without response headers, a full page means there
     * may be more, resumed with after=<last id>.
     */
    private List<JsonNode> pageAll(DirectoryProperties.Okta cfg, String path) {
        int limit = pageSize(cfg);
        List<JsonNode> all = new ArrayList<>();
        String separator = path.contains("?") ? "&" : "?";
        String url = base(cfg) + path + separator + "limit=" + limit;
        while (url != null) {
            HttpTransport.Response response = get(cfg, url);
            JsonNode page = parse(response.body(), url);
            int returned = 0;
            String lastId = null;
            if (page.isArray()) {
                for (JsonNode node : page) {
                    all.add(node);
                    returned++;
                    lastId = text(node, "id");
                }
            }
            String next = nextLink(response.headers());
            if (next != null) {
                url = next;
            } else if (returned == limit && lastId != null) {
                url = base(cfg) + path + separator + "limit=" + limit + "&after=" + DirectoryHttp.enc(lastId);
            } else {
                url = null;
            }
        }
        return all;
    }

    private HttpTransport.Response get(DirectoryProperties.Okta cfg, String url) {
        // OPERATOR guard on every URL, including server-supplied
        // pagination next-links, before the SSWS token is resolved.
        EgressTarget target;
        try {
            target = egressGuard.checkOperator(url);
        } catch (EgressBlockedException e) {
            throw new DirectoryException(e.getMessage(), e);
        }
        try {
            HttpTransport.Response response = transport.send(target, "GET",
                    Map.of("Authorization", "SSWS " + apiToken(cfg),
                            "Accept", "application/json"), null);
            if (response.status() >= 400) {
                throw new DirectoryException("Okta HTTP " + response.status()
                        + " for " + stripQuery(url), response.status());
            }
            return response;
        } catch (DirectoryException e) {
            throw e;
        } catch (Exception e) {
            throw new DirectoryException("Okta HTTP call failed for " + stripQuery(url)
                    + ": " + e.getMessage(), e);
        }
    }

    private JsonNode parse(String body, String url) {
        try {
            return mapper.readTree(body == null || body.isBlank() ? "[]" : body);
        } catch (Exception e) {
            throw new DirectoryException("Okta returned invalid JSON for " + stripQuery(url), e);
        }
    }

    private String apiToken(DirectoryProperties.Okta cfg) {
        String ref = cfg.getApiTokenRef();
        if (ref == null || ref.isBlank()) {
            throw new DirectoryException("Okta directory not configured (base-url/api-token-ref)");
        }
        if (!ref.startsWith("secret://")) {
            throw new DirectoryException("Directory secrets must be secret:// references, not raw values");
        }
        SecretContext.Destination destination =
                SecretContext.Destination.fromUrl(base(cfg));
        return secrets.resolve(tenantId == null
                ? SecretContext.operator(SecretContext.Purpose.OPERATOR,
                        destination)
                : SecretContext.tenant(tenantId,
                        SecretContext.Purpose.IDENTITY_DIRECTORY,
                        destination), ref);
    }

    private String base(DirectoryProperties.Okta cfg) {
        if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            throw new DirectoryException("Okta directory not configured (base-url/api-token-ref)");
        }
        String base = cfg.getBaseUrl().trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private int pageSize(DirectoryProperties.Okta cfg) {
        return cfg.getPageSize() <= 0 ? 200 : Math.min(cfg.getPageSize(), 200);
    }

    private static String nextLink(Map<String, String> headers) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, String> header : headers.entrySet()) {
            if ("link".equalsIgnoreCase(header.getKey()) && header.getValue() != null) {
                Matcher matcher = NEXT_LINK.matcher(header.getValue());
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
        }
        return null;
    }

    private static String displayName(JsonNode profile, String login) {
        String display = text(profile, "displayName");
        if (display != null) {
            return display;
        }
        String first = text(profile, "firstName");
        String last = text(profile, "lastName");
        String name = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
        return name.isBlank() ? login : name;
    }

    private static String text(JsonNode node, String field) {
        return EntraGraphDirectoryProvider.text(node, field);
    }

    private static String stripQuery(String url) {
        int q = url == null ? -1 : url.indexOf('?');
        return q < 0 ? url : url.substring(0, q);
    }
}
