package com.example.spike.identity.directory.scim;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.LocalConfigDirectoryProvider;
import com.example.spike.identity.directory.ScimManagedDirectoryProvider;
import com.example.spike.identity.sync.IdentitySyncEngine;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * SCIM 2.0 provisioning subset (RFC 7643/7644): Users + Groups CRUD, PATCH
 * (active/displayName/members), filter (eq/co/sw/pr + and), paging.
 * Users land in Org UserProfile (source=scim); DELETE user tombstones
 * (active=false) so task history survives deprovisioning. Bearer
 * provisioner token comes from secret:// and is compared by SHA-256 hash
 * in constant time. Every mutation writes a SCIM_AUDIT log line.
 */
@Service
@Transactional
public class ScimService {
    private static final Logger log = LoggerFactory.getLogger(ScimService.class);
    public static final String USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";
    public static final String GROUP_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:Group";
    public static final String LIST_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:ListResponse";
    public static final String ERROR_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:Error";
    public static final String PATCH_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:PatchOp";
    public static final String ENTERPRISE_SCHEMA =
            "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";

    private static final Pattern FILTER_CLAUSE = Pattern.compile(
            "([A-Za-z0-9_:.\\[\\]\"= ]+?)\\s+(eq|co|sw|pr)(?:\\s+(\"[^\"]*\"|true|false))?\\s*$",
            Pattern.CASE_INSENSITIVE);

    private final DirectoryProperties properties;
    private final DirectoryHttp http;
    private final UserProfileRepository profiles;
    private final ScimGroupRepository groups;
    private final DirectoryCache cache;
    private final ScimManagedDirectoryProvider readModel;
    private final org.springframework.beans.factory.ObjectProvider<IdentitySyncEngine> syncEngine;

    public ScimService(DirectoryProperties properties, DirectoryHttp http,
                       UserProfileRepository profiles, ScimGroupRepository groups,
                       DirectoryCache cache,
                       ScimManagedDirectoryProvider readModel,
                       org.springframework.beans.factory.ObjectProvider<IdentitySyncEngine> syncEngine) {
        this.properties = properties;
        this.http = http;
        this.profiles = profiles;
        this.groups = groups;
        this.cache = cache;
        this.readModel = readModel;
        this.syncEngine = syncEngine;
    }

    /**
     * SCIM push lands in the same canonical read-model as pull sync:
     * re-apply the provisioned snapshot (idempotent) so candidate
     * matching sees membership immediately, incl. deprovision.
     */
    private void syncCanonical() {
        cache.invalidateAll();
        IdentitySyncEngine engine = syncEngine.getIfAvailable();
        if (engine == null) {
            return;
        }
        try {
            engine.applyExternal(DirectoryProperties.TYPE_SCIM, tenant(),
                    DirectorySnapshot.full(readModel.listUsers(tenant()),
                            readModel.listGroups(tenant())),
                    IdentitySyncEngine.TRIGGER_SCIM);
        } catch (RuntimeException e) {
            log.warn("SCIM canonical sync failed: {}", e.getMessage());
        }
    }

    public static class ScimException extends RuntimeException {
        private final int status;
        private final String scimType;
        public ScimException(int status, String scimType, String detail) {
            super(detail);
            this.status = status;
            this.scimType = scimType;
        }
        public int status() { return status; }
        public String scimType() { return scimType; }
    }

    public String tenant() {
        String configured = properties.getScim().getTenantId();
        return LocalConfigDirectoryProvider.effective(
                configured == null || configured.isBlank() ? properties.getTenantId() : configured);
    }

    /** Throws 404 when disabled, 401 on missing/wrong bearer token. */
    public void authorize(String authorizationHeader) {
        if (!properties.getScim().isEnabled()) {
            throw new ScimException(404, null, "SCIM provisioning is not enabled");
        }
        String ref = properties.getScim().getProvisionerTokenRef();
        if (ref == null || ref.isBlank()) {
            throw new ScimException(503, null, "SCIM provisioner token not configured (secret://)");
        }
        String expected = http.secret(ref);
        String presented = authorizationHeader != null
                && authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)
                ? authorizationHeader.substring(7).trim() : "";
        boolean ok = MessageDigest.isEqual(sha256(expected), sha256(presented));
        if (!ok) {
            audit("auth", tenant(), "-", "denied");
            throw new ScimException(401, null, "Invalid provisioner token");
        }
    }

    // ---------------------------------------------------------------- users

    public Map<String, Object> listUsers(String filter, Integer startIndex, Integer count) {
        List<UserProfile> all = profiles.findByTenantIdAndSource(tenant(), DirectoryProperties.TYPE_SCIM);
        List<UserProfile> filtered = all.stream().filter(p -> matches(filter, attr -> userAttr(p, attr))).toList();
        return listResponse(page(filtered, startIndex, count).stream().map(this::userView).toList(),
                filtered.size(), startIndex);
    }

    public Map<String, Object> getUser(String id) {
        return userView(requireUser(id));
    }

    public Map<String, Object> createUser(JsonNode body) {
        String userName = text(body, "userName");
        if (userName == null) {
            throw new ScimException(400, "invalidValue", "userName is required");
        }
        String externalId = text(body, "externalId");
        var existing = profiles.findByTenantIdAndUserId(tenant(), userName);
        if (existing.isPresent() && externalId != null
                && existing.get().getExternalId() != null
                && !externalId.equals(existing.get().getExternalId())) {
            throw new ScimException(409, "uniqueness", "userName already exists: " + userName);
        }
        UserProfile profile = existing.orElseGet(() -> {
            UserProfile created = new UserProfile();
            created.setTenantId(tenant());
            created.setUserId(userName);
            return created;
        });
        applyUser(profile, body);
        profiles.save(profile);
        audit(existing.isPresent() ? "user.update" : "user.create", tenant(), userName, "ok");
        syncCanonical();
        return userView(profile);
    }

    public Map<String, Object> replaceUser(String id, JsonNode body) {
        UserProfile profile = requireUser(id);
        applyUser(profile, body);
        profiles.save(profile);
        audit("user.replace", tenant(), profile.getUserId(), "ok");
        syncCanonical();
        return userView(profile);
    }

    public Map<String, Object> patchUser(String id, JsonNode body) {
        UserProfile profile = requireUser(id);
        for (JsonNode op : operations(body)) {
            String operation = lower(text(op, "op"));
            String path = text(op, "path");
            JsonNode value = op.path("value");
            if (path == null && value.isObject()) {
                value.properties().forEach(e -> applyUserField(profile, e.getKey(), e.getValue()));
            } else if ("active".equalsIgnoreCase(path)) {
                profile.setActive(value.asBoolean(profile.isActive()));
            } else if (path != null) {
                applyUserField(profile, path, value);
            }
            if ("remove".equals(operation) && path != null && !"active".equalsIgnoreCase(path)) {
                applyUserField(profile, path, null);
            }
        }
        profile.setLastSyncAt(Instant.now());
        profile.touch();
        profiles.save(profile);
        audit("user.patch", tenant(), profile.getUserId(), "active=" + profile.isActive());
        syncCanonical();
        return userView(profile);
    }

    /** Deprovision: tombstone, never hard-delete (task history). */
    public void deleteUser(String id) {
        UserProfile profile = requireUser(id);
        profile.setActive(false);
        profile.setLastSyncAt(Instant.now());
        profile.touch();
        profiles.save(profile);
        audit("user.delete.tombstone", tenant(), profile.getUserId(), "ok");
        syncCanonical();
    }

    // ---------------------------------------------------------------- groups

    public Map<String, Object> listGroups(String filter, Integer startIndex, Integer count) {
        List<ScimGroup> all = groups.findByTenantIdOrderByDisplayNameAsc(tenant());
        List<ScimGroup> filtered = all.stream().filter(g -> matches(filter, attr -> groupAttr(g, attr))).toList();
        return listResponse(page(filtered, startIndex, count).stream().map(this::groupView).toList(),
                filtered.size(), startIndex);
    }

    public Map<String, Object> getGroup(String id) {
        return groupView(requireGroup(id));
    }

    public Map<String, Object> createGroup(JsonNode body) {
        String displayName = text(body, "displayName");
        if (displayName == null) {
            throw new ScimException(400, "invalidValue", "displayName is required");
        }
        if (groups.findByTenantIdAndDisplayName(tenant(), displayName).isPresent()) {
            throw new ScimException(409, "uniqueness", "Group already exists: " + displayName);
        }
        ScimGroup group = new ScimGroup();
        group.setTenantId(tenant());
        group.setDisplayName(displayName);
        group.setExternalId(text(body, "externalId"));
        group.setMemberUserIds(memberIds(body.path("members")));
        groups.save(group);
        audit("group.create", tenant(), displayName, "ok");
        syncCanonical();
        return groupView(group);
    }

    public Map<String, Object> replaceGroup(String id, JsonNode body) {
        ScimGroup group = requireGroup(id);
        String displayName = text(body, "displayName");
        if (displayName != null) {
            group.setDisplayName(displayName);
        }
        if (text(body, "externalId") != null) {
            group.setExternalId(text(body, "externalId"));
        }
        if (body.has("members")) {
            group.setMemberUserIds(memberIds(body.path("members")));
        }
        group.touch();
        groups.save(group);
        audit("group.replace", tenant(), group.getDisplayName(), "ok");
        syncCanonical();
        return groupView(group);
    }

    public Map<String, Object> patchGroup(String id, JsonNode body) {
        ScimGroup group = requireGroup(id);
        for (JsonNode op : operations(body)) {
            String operation = lower(text(op, "op"));
            String path = text(op, "path");
            JsonNode value = op.path("value");
            boolean membersPath = path != null && path.toLowerCase().startsWith("members");
            if (membersPath || (path == null && value.has("members"))) {
                Set<String> members = new LinkedHashSet<>(group.getMemberUserIds());
                Set<String> delta = memberIds(membersPath ? value : value.path("members"));
                if (delta.isEmpty() && path != null) {
                    String filtered = memberFromFilterPath(path);
                    if (filtered != null) {
                        delta = Set.of(filtered);
                    }
                }
                switch (operation == null ? "replace" : operation) {
                    case "add" -> members.addAll(delta);
                    case "remove" -> members.removeAll(delta);
                    default -> members = new LinkedHashSet<>(delta);
                }
                group.setMemberUserIds(members);
            } else if ("displayname".equalsIgnoreCase(path == null ? "" : path)) {
                group.setDisplayName(value.asText(group.getDisplayName()));
            } else if (path == null && value.has("displayName")) {
                group.setDisplayName(text(value, "displayName"));
            }
        }
        group.touch();
        groups.save(group);
        audit("group.patch", tenant(), group.getDisplayName(),
                "members=" + group.getMemberUserIds().size());
        syncCanonical();
        return groupView(group);
    }

    public void deleteGroup(String id) {
        ScimGroup group = requireGroup(id);
        groups.delete(group);
        audit("group.delete", tenant(), group.getDisplayName(), "ok");
        syncCanonical();
    }

    // ---------------------------------------------------------------- views

    public Map<String, Object> userView(UserProfile profile) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("schemas", List.of(USER_SCHEMA, ENTERPRISE_SCHEMA));
        view.put("id", String.valueOf(profile.getId()));
        if (profile.getExternalId() != null) {
            view.put("externalId", profile.getExternalId());
        }
        view.put("userName", profile.getUserId());
        view.put("displayName", profile.getDisplayName());
        Map<String, Object> name = new LinkedHashMap<>();
        name.put("formatted", profile.getDisplayName());
        view.put("name", name);
        if (profile.getEmail() != null) {
            view.put("emails", List.of(Map.of("value", profile.getEmail(), "primary", true)));
        }
        if (profile.getJobTitle() != null) {
            view.put("title", profile.getJobTitle());
        }
        view.put("active", profile.isActive());
        Map<String, Object> enterprise = new LinkedHashMap<>();
        if (profile.getDepartment() != null) {
            enterprise.put("department", profile.getDepartment());
        }
        if (profile.getManagerUserId() != null) {
            enterprise.put("manager", Map.of("value", profile.getManagerUserId(),
                    "displayName", profile.getManagerUserId()));
        }
        view.put(ENTERPRISE_SCHEMA, enterprise);
        List<Map<String, Object>> memberOf = groups.findByTenantIdOrderByDisplayNameAsc(tenant()).stream()
                .filter(g -> g.getMemberUserIds().contains(profile.getUserId()))
                .map(g -> Map.<String, Object>of("value", String.valueOf(g.getId()),
                        "display", g.getDisplayName()))
                .toList();
        view.put("groups", memberOf);
        view.put("meta", meta("User", "/scim/v2/Users/" + profile.getId(),
                profile.getCreatedAt(), profile.getUpdatedAt()));
        return view;
    }

    public Map<String, Object> groupView(ScimGroup group) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("schemas", List.of(GROUP_SCHEMA));
        view.put("id", String.valueOf(group.getId()));
        if (group.getExternalId() != null) {
            view.put("externalId", group.getExternalId());
        }
        view.put("displayName", group.getDisplayName());
        view.put("members", group.getMemberUserIds().stream().sorted()
                .map(member -> Map.<String, Object>of("value", member, "display", member)).toList());
        view.put("meta", meta("Group", "/scim/v2/Groups/" + group.getId(),
                group.getCreatedAt(), group.getUpdatedAt()));
        return view;
    }

    private Map<String, Object> meta(String resourceType, String location, Instant created, Instant modified) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("resourceType", resourceType);
        meta.put("created", String.valueOf(created));
        meta.put("lastModified", String.valueOf(modified));
        meta.put("location", location);
        meta.put("version", "W/\"" + (modified == null ? 0 : modified.toEpochMilli()) + "\"");
        return meta;
    }

    private Map<String, Object> listResponse(List<Map<String, Object>> resources, int total, Integer startIndex) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("schemas", List.of(LIST_SCHEMA));
        response.put("totalResults", total);
        response.put("startIndex", startIndex == null || startIndex < 1 ? 1 : startIndex);
        response.put("itemsPerPage", resources.size());
        response.put("Resources", resources);
        return response;
    }

    // ---------------------------------------------------------------- helpers

    private void applyUser(UserProfile profile, JsonNode body) {
        if (text(body, "externalId") != null) {
            profile.setExternalId(text(body, "externalId"));
        }
        String display = text(body, "displayName");
        if (display == null) {
            JsonNode name = body.path("name");
            String given = text(name, "givenName");
            String family = text(name, "familyName");
            display = text(name, "formatted");
            if (display == null && (given != null || family != null)) {
                display = ((given == null ? "" : given) + " " + (family == null ? "" : family)).trim();
            }
        }
        profile.setDisplayName(display == null ? profile.getUserId() : display);
        String email = emailOf(body);
        if (email != null) {
            profile.setEmail(email);
        }
        if (body.has("active")) {
            profile.setActive(body.path("active").asBoolean(true));
        }
        if (text(body, "title") != null) {
            profile.setJobTitle(text(body, "title"));
        }
        JsonNode enterprise = body.path(ENTERPRISE_SCHEMA);
        if (text(enterprise, "department") != null) {
            profile.setDepartment(text(enterprise, "department"));
        }
        JsonNode manager = enterprise.path("manager");
        String managerId = text(manager, "displayName");
        if (managerId == null) {
            managerId = resolveManagerValue(text(manager, "value"));
        }
        if (managerId != null) {
            profile.setManagerUserId(managerId);
        }
        profile.setSource(DirectoryProperties.TYPE_SCIM);
        profile.setLastSyncAt(Instant.now());
        profile.touch();
    }

    private void applyUserField(UserProfile profile, String path, JsonNode value) {
        String field = path == null ? "" : path.toLowerCase();
        if (field.endsWith("displayname")) {
            profile.setDisplayName(value == null ? profile.getUserId() : value.asText(profile.getDisplayName()));
        } else if (field.endsWith("title")) {
            profile.setJobTitle(value == null ? null : value.asText());
        } else if (field.endsWith("department")) {
            profile.setDepartment(value == null ? null : value.asText());
        } else if (field.endsWith("externalid")) {
            profile.setExternalId(value == null ? null : value.asText());
        } else if (field.contains("emails")) {
            profile.setEmail(value == null ? null : emailOfValue(value));
        }
        profile.setSource(DirectoryProperties.TYPE_SCIM);
    }

    private String resolveManagerValue(String value) {
        if (value == null) {
            return null;
        }
        // Manager value may be our SCIM id or the manager userName/externalId.
        try {
            return profiles.findByTenantIdAndId(tenant(), Long.parseLong(value))
                    .map(UserProfile::getUserId).orElse(value);
        } catch (NumberFormatException e) {
            return profiles.findByTenantIdAndExternalId(tenant(), value)
                    .map(UserProfile::getUserId).orElse(value);
        }
    }

    private UserProfile requireUser(String id) {
        UserProfile profile = null;
        try {
            profile = profiles.findByTenantIdAndId(tenant(), Long.parseLong(id)).orElse(null);
        } catch (NumberFormatException ignored) {
            // fall through to userName/externalId lookup
        }
        if (profile == null) {
            profile = profiles.findByTenantIdAndUserId(tenant(), id)
                    .or(() -> profiles.findByTenantIdAndExternalId(tenant(), id)).orElse(null);
        }
        if (profile == null) {
            throw new ScimException(404, null, "User not found: " + id);
        }
        return profile;
    }

    private ScimGroup requireGroup(String id) {
        ScimGroup group = null;
        try {
            group = groups.findByTenantIdAndId(tenant(), Long.parseLong(id)).orElse(null);
        } catch (NumberFormatException ignored) {
            // fall through
        }
        if (group == null) {
            group = groups.findByTenantIdAndDisplayName(tenant(), id)
                    .or(() -> groups.findByTenantIdAndExternalId(tenant(), id)).orElse(null);
        }
        if (group == null) {
            throw new ScimException(404, null, "Group not found: " + id);
        }
        return group;
    }

    private Set<String> memberIds(JsonNode members) {
        Set<String> ids = new LinkedHashSet<>();
        if (members != null && members.isArray()) {
            members.forEach(member -> {
                String display = text(member, "display");
                String value = text(member, "value");
                String resolved = display != null ? display : resolveMemberValue(value);
                if (resolved != null) {
                    ids.add(resolved);
                }
            });
        }
        return ids;
    }

    private String resolveMemberValue(String value) {
        if (value == null) {
            return null;
        }
        try {
            return profiles.findByTenantIdAndId(tenant(), Long.parseLong(value))
                    .map(UserProfile::getUserId).orElse(value);
        } catch (NumberFormatException e) {
            return profiles.findByTenantIdAndExternalId(tenant(), value)
                    .map(UserProfile::getUserId).orElse(value);
        }
    }

    private String memberFromFilterPath(String path) {
        Matcher matcher = Pattern.compile("value\\s+eq\\s+\"([^\"]+)\"").matcher(path);
        return matcher.find() ? resolveMemberValue(matcher.group(1)) : null;
    }

    private List<JsonNode> operations(JsonNode body) {
        JsonNode ops = body == null ? null : body.get("Operations");
        if (ops == null) {
            ops = body == null ? null : body.get("operations");
        }
        List<JsonNode> list = new ArrayList<>();
        if (ops != null && ops.isArray()) {
            ops.forEach(list::add);
        }
        if (list.isEmpty()) {
            throw new ScimException(400, "invalidSyntax", "PATCH body must contain Operations");
        }
        return list;
    }

    private <T> List<T> page(List<T> all, Integer startIndex, Integer count) {
        int start = startIndex == null || startIndex < 1 ? 0 : startIndex - 1;
        int size = count == null ? properties.getScim().getMaxPageSize()
                : Math.min(Math.max(count, 0), properties.getScim().getMaxPageSize());
        if (start >= all.size()) {
            return List.of();
        }
        return all.subList(start, Math.min(all.size(), start + size));
    }

    /** Subset filter: clauses joined by "and", ops eq/co/sw/pr. Unknown attr -> no match. */
    boolean matches(String filter, Function<String, String> attribute) {
        if (filter == null || filter.isBlank()) {
            return true;
        }
        for (String clause : filter.split("(?i)\\s+and\\s+")) {
            Matcher matcher = FILTER_CLAUSE.matcher(clause.trim());
            if (!matcher.matches()) {
                throw new ScimException(400, "invalidFilter", "Unsupported filter: " + filter);
            }
            String attr = matcher.group(1).trim().toLowerCase();
            int bracket = attr.indexOf('[');
            if (bracket >= 0) {
                attr = attr.substring(0, bracket);
            }
            String op = matcher.group(2).toLowerCase();
            String raw = matcher.group(3);
            String expected = raw == null ? null
                    : raw.startsWith("\"") ? raw.substring(1, raw.length() - 1) : raw;
            String actual = attribute.apply(attr);
            boolean ok = switch (op) {
                case "pr" -> actual != null && !actual.isBlank();
                case "eq" -> actual != null && expected != null && actual.equalsIgnoreCase(expected);
                case "co" -> actual != null && expected != null
                        && actual.toLowerCase().contains(expected.toLowerCase());
                case "sw" -> actual != null && expected != null
                        && actual.toLowerCase().startsWith(expected.toLowerCase());
                default -> false;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private String userAttr(UserProfile profile, String attr) {
        return switch (attr) {
            case "username" -> profile.getUserId();
            case "externalid" -> profile.getExternalId();
            case "displayname", "name.formatted" -> profile.getDisplayName();
            case "active" -> String.valueOf(profile.isActive());
            case "id" -> String.valueOf(profile.getId());
            case "emails", "emails.value" -> profile.getEmail();
            case "title" -> profile.getJobTitle();
            default -> attr.endsWith("department") ? profile.getDepartment() : null;
        };
    }

    private String groupAttr(ScimGroup group, String attr) {
        return switch (attr) {
            case "displayname" -> group.getDisplayName();
            case "externalid" -> group.getExternalId();
            case "id" -> String.valueOf(group.getId());
            default -> null;
        };
    }

    private String emailOf(JsonNode body) {
        return emailOfValue(body.path("emails"));
    }

    private String emailOfValue(JsonNode emails) {
        if (emails != null && emails.isArray() && !emails.isEmpty()) {
            for (JsonNode email : emails) {
                if (email.path("primary").asBoolean(false)) {
                    return text(email, "value");
                }
            }
            return text(emails.get(0), "value");
        }
        return emails != null && emails.isTextual() ? emails.asText() : null;
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() || value.asText().isBlank() ? null : value.asText();
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void audit(String action, String tenant, String id, String result) {
        log.info("SCIM_AUDIT action={} tenant={} id={} result={}", action, tenant, id, result);
    }
}
