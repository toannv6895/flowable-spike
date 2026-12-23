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
import com.example.spike.identity.directory.Wso2ScimDirectoryProvider;
import com.example.spike.identity.sync.IdentitySyncEngine;
import com.example.spike.org.api.OrgProfileSync;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * SCIM 2.0 provisioning (RFC 7643/7644): Users + Groups CRUD, PATCH,
 * filter (eq/ne/co/sw/ew/gt/lt/ge/le/pr, and/or/not, parentheses,
 * complex value filters), sorting, attributes/excludedAttributes
 * projection, ETag/If-Match enforcement, Bulk, .search, and multiple
 * provisioners each bound to its own tenant. WSO2 extension attributes
 * (urn:scim:wso2:schema) round-trip. Users land in Org UserProfile
 * (source=scim); DELETE user tombstones (active=false) so task history
 * survives deprovisioning. Bearer provisioner tokens come from
 * secret:// and are compared by SHA-256 hash in constant time. Every
 * mutation writes a SCIM_AUDIT log line.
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
    public static final String WSO2_SCHEMA = "urn:scim:wso2:schema";
    public static final String BULK_SCHEMA =
            "urn:ietf:params:scim:api:messages:2.0:BulkRequest";
    public static final String BULK_RESPONSE_SCHEMA =
            "urn:ietf:params:scim:api:messages:2.0:BulkResponse";
    private static final List<String> EXTENSION_SCHEMAS = List.of(
            WSO2_SCHEMA,
            "urn:ietf:params:scim:schemas:extension:custom:2.0:User",
            "urn:ietf:params:scim:schemas:extension:custom:2.0:Group");


    private final DirectoryProperties properties;
    private final DirectoryHttp http;
    private final OrgProfileSync profiles;
    private final ScimGroupRepository groups;
    private final DirectoryCache cache;
    private final ScimManagedDirectoryProvider readModel;
    private final org.springframework.beans.factory.ObjectProvider<IdentitySyncEngine> syncEngine;
    private final tools.jackson.databind.ObjectMapper jsonMapper =
            new tools.jackson.databind.ObjectMapper();
    /** Provisioner bound by authorize() for this request thread. */
    private final ThreadLocal<String[]> context = new ThreadLocal<>();

    public ScimService(DirectoryProperties properties, DirectoryHttp http,
                       OrgProfileSync profiles, ScimGroupRepository groups,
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
        String[] bound = context.get();
        if (bound != null) {
            return bound[0];
        }
        String configured = properties.getScim().getTenantId();
        return LocalConfigDirectoryProvider.effective(
                configured == null || configured.isBlank() ? properties.getTenantId() : configured);
    }

    public int maxBulkOperations() {
        return properties.getScim().getMaxBulkOperations();
    }

    public int maxPageSize() {
        return properties.getScim().getMaxPageSize();
    }

    public String provisioner() {
        String[] bound = context.get();
        return bound == null ? "default" : bound[1];
    }

    /**
     * Throws 404 when disabled, 401 on missing/wrong bearer token.
     * Multiple provisioners: each token binds its own tenant, so one
     * IdP cannot provision into another tenant.
     */
    public void authorize(String authorizationHeader) {
        context.remove();
        if (!properties.getScim().isEnabled()) {
            throw new ScimException(404, null, "SCIM provisioning is not enabled");
        }
        String presented = authorizationHeader != null
                && authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)
                ? authorizationHeader.substring(7).trim() : "";
        List<String[]> candidates = new ArrayList<>();
        String legacyRef = properties.getScim().getProvisionerTokenRef();
        if (legacyRef != null && !legacyRef.isBlank()) {
            candidates.add(new String[] {legacyRef, tenant(), "default"});
        }
        for (var provisioner : properties.getScim().getProvisioners()) {
            if (provisioner.getTokenRef() != null
                    && !provisioner.getTokenRef().isBlank()) {
                candidates.add(new String[] {provisioner.getTokenRef(),
                        LocalConfigDirectoryProvider.effective(
                                provisioner.getTenantId()),
                        provisioner.getName() == null ? "provisioner"
                                : provisioner.getName()});
            }
        }
        if (candidates.isEmpty()) {
            throw new ScimException(503, null, "SCIM provisioner token not configured (secret://)");
        }
        for (String[] candidate : candidates) {
            String expected = http.secret(candidate[0]);
            if (MessageDigest.isEqual(sha256(expected), sha256(presented))) {
                context.set(new String[] {candidate[1], candidate[2]});
                return;
            }
        }
        audit("auth", tenant(), "-", "denied");
        throw new ScimException(401, null, "Invalid provisioner token");
    }

    // ---------------------------------------------------------------- users

    public Map<String, Object> listUsers(String filter, Integer startIndex, Integer count) {
        return listUsers(filter, startIndex, count, null, null, null, null);
    }

    public Map<String, Object> listUsers(String filter, Integer startIndex,
            Integer count, String sortBy, String sortOrder,
            String attributes, String excludedAttributes) {
        var all = profiles.profilesBySource(tenant(), DirectoryProperties.TYPE_SCIM);
        List<OrgProfileSync.ProfileData> filtered = new ArrayList<>(all.stream()
                .filter(p -> matches(filter, attr -> userAttrs(p, attr))).toList());
        sortUsers(filtered, sortBy, sortOrder);
        return listResponse(page(filtered, startIndex, count).stream()
                        .map(p -> project(userView(p), attributes, excludedAttributes))
                        .toList(),
                filtered.size(), startIndex);
    }

    public Map<String, Object> getUser(String id) {
        return userView(requireUser(id));
    }

    public Map<String, Object> getUser(String id, String attributes,
                                       String excludedAttributes) {
        return project(userView(requireUser(id)), attributes, excludedAttributes);
    }

    public Map<String, Object> createUser(JsonNode body) {
        String userName = stripDomain(text(body, "userName"));
        if (userName == null) {
            throw new ScimException(400, "invalidValue", "userName is required");
        }
        String externalId = text(body, "externalId");
        var existing = profiles.profileByUserId(tenant(), userName);
        if (existing.isPresent() && externalId != null
                && existing.get().externalId() != null
                && !externalId.equals(existing.get().externalId())) {
            throw new ScimException(409, "uniqueness", "userName already exists: " + userName);
        }
        var profile = profiles.saveProfile(applyUser(existing.orElseGet(() ->
                OrgProfileSync.ProfileData.newProfile(tenant(), userName)),
                body));
        audit(existing.isPresent() ? "user.update" : "user.create", tenant(), userName, "ok");
        syncCanonical();
        return userView(profileAfterSync(profile));
    }

    public Map<String, Object> replaceUser(String id, JsonNode body) {
        return replaceUser(id, body, null);
    }

    public Map<String, Object> replaceUser(String id, JsonNode body, String ifMatch) {
        var current = requireUser(id);
        requireIfMatch(ifMatch, etag(userView(current)));
        var profile = profiles.saveProfile(applyUser(current, body));
        audit("user.replace", tenant(), profile.userId(), "ok");
        syncCanonical();
        return userView(profileAfterSync(profile));
    }

    public Map<String, Object> patchUser(String id, JsonNode body) {
        return patchUser(id, body, null);
    }

    public Map<String, Object> patchUser(String id, JsonNode body, String ifMatch) {
        var profile = requireUser(id);
        requireIfMatch(ifMatch, etag(userView(profile)));
        for (JsonNode op : operations(body)) {
            String operation = lower(text(op, "op"));
            String path = text(op, "path");
            JsonNode value = op.path("value");
            if (path == null && value.isObject()) {
                for (var e : value.properties()) {
                    profile = applyUserField(profile, e.getKey(), e.getValue());
                }
            } else if ("active".equalsIgnoreCase(path)) {
                profile = profile.withActive(value.asBoolean(profile.active()));
            } else if (path != null) {
                profile = applyUserField(profile, path, value);
            }
            if ("remove".equals(operation) && path != null && !"active".equalsIgnoreCase(path)) {
                profile = applyUserField(profile, path, null);
            }
        }
        profile = profiles.saveProfile(profile.withLastSyncAt(Instant.now()));
        audit("user.patch", tenant(), profile.userId(), "active=" + profile.active());
        syncCanonical();
        return userView(profileAfterSync(profile));
    }

    /**
     * Post-sync re-read for the create/replace/patch response.
     * Canonical sync may rewrite the stored row (e.g. it drops a
     * manager that does not exist yet); the pre-sync ProfileData
     * snapshot would return a view — and an etag — that no longer
     * matches stored state, so a following If-Match PUT would 412.
     * Freeze returned the managed entity after sync mutated it;
     * re-reading restores that view. Falls back to the snapshot if
     * the row is somehow gone (sync tombstones, never deletes).
     */
    private OrgProfileSync.ProfileData profileAfterSync(
            OrgProfileSync.ProfileData profile) {
        if (profile.id() != null) {
            return profiles.profileById(tenant(), profile.id())
                    .orElse(profile);
        }
        return profiles.profileByUserId(tenant(), profile.userId())
                .orElse(profile);
    }

    /** Deprovision: tombstone, never hard-delete (task history). */
    public void deleteUser(String id) {
        deleteUser(id, null);
    }

    public void deleteUser(String id, String ifMatch) {
        var current = requireUser(id);
        requireIfMatch(ifMatch, etag(userView(current)));
        var profile = profiles.saveProfile(current.withActive(false)
                .withLastSyncAt(Instant.now()));
        audit("user.delete.tombstone", tenant(), profile.userId(), "ok");
        syncCanonical();
    }

    // ---------------------------------------------------------------- groups

    public Map<String, Object> listGroups(String filter, Integer startIndex, Integer count) {
        return listGroups(filter, startIndex, count, null, null, null, null);
    }

    public Map<String, Object> listGroups(String filter, Integer startIndex,
            Integer count, String sortBy, String sortOrder,
            String attributes, String excludedAttributes) {
        List<ScimGroup> all = groups.findByTenantIdOrderByDisplayNameAsc(tenant());
        List<ScimGroup> filtered = new ArrayList<>(all.stream()
                .filter(g -> matches(filter, attr -> groupAttrs(g, attr))).toList());
        sortGroups(filtered, sortBy, sortOrder);
        return listResponse(page(filtered, startIndex, count).stream()
                        .map(g -> project(groupView(g), attributes, excludedAttributes))
                        .toList(),
                filtered.size(), startIndex);
    }

    public Map<String, Object> getGroup(String id) {
        return groupView(requireGroup(id));
    }

    public Map<String, Object> getGroup(String id, String attributes,
                                        String excludedAttributes) {
        return project(groupView(requireGroup(id)), attributes, excludedAttributes);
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
        group.setScimExtensionJson(extensionJson(body, group.getScimExtensionJson()));
        group.setMemberUserIds(memberIds(body.path("members")));
        groups.save(group);
        audit("group.create", tenant(), displayName, "ok");
        syncCanonical();
        return groupView(group);
    }

    public Map<String, Object> replaceGroup(String id, JsonNode body) {
        return replaceGroup(id, body, null);
    }

    public Map<String, Object> replaceGroup(String id, JsonNode body, String ifMatch) {
        ScimGroup group = requireGroup(id);
        requireIfMatch(ifMatch, etag(groupView(group)));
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
        group.setScimExtensionJson(extensionJson(body, group.getScimExtensionJson()));
        group.touch();
        groups.save(group);
        audit("group.replace", tenant(), group.getDisplayName(), "ok");
        syncCanonical();
        return groupView(group);
    }

    public Map<String, Object> patchGroup(String id, JsonNode body) {
        return patchGroup(id, body, null);
    }

    public Map<String, Object> patchGroup(String id, JsonNode body, String ifMatch) {
        ScimGroup group = requireGroup(id);
        requireIfMatch(ifMatch, etag(groupView(group)));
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
        deleteGroup(id, null);
    }

    public void deleteGroup(String id, String ifMatch) {
        ScimGroup group = requireGroup(id);
        requireIfMatch(ifMatch, etag(groupView(group)));
        groups.delete(group);
        audit("group.delete", tenant(), group.getDisplayName(), "ok");
        syncCanonical();
    }

    // ---------------------------------------------------------------- views

    public Map<String, Object> userView(OrgProfileSync.ProfileData profile) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("schemas", List.of(USER_SCHEMA, ENTERPRISE_SCHEMA));
        view.put("id", String.valueOf(profile.id()));
        if (profile.externalId() != null) {
            view.put("externalId", profile.externalId());
        }
        view.put("userName", profile.userId());
        view.put("displayName", profile.displayName());
        Map<String, Object> name = new LinkedHashMap<>();
        name.put("formatted", profile.displayName());
        view.put("name", name);
        if (profile.email() != null) {
            view.put("emails", List.of(Map.of("value", profile.email(), "primary", true)));
        }
        if (profile.jobTitle() != null) {
            view.put("title", profile.jobTitle());
        }
        view.put("active", profile.active());
        Map<String, Object> enterprise = new LinkedHashMap<>();
        if (profile.department() != null) {
            enterprise.put("department", profile.department());
        }
        if (profile.effectiveManagerUserId() != null) {
            enterprise.put("manager", Map.of("value", profile.effectiveManagerUserId(),
                    "displayName", profile.effectiveManagerUserId()));
        }
        view.put(ENTERPRISE_SCHEMA, enterprise);
        List<Map<String, Object>> memberOf = groups.findByTenantIdOrderByDisplayNameAsc(tenant()).stream()
                .filter(g -> g.getMemberUserIds().contains(profile.userId()))
                .map(g -> Map.<String, Object>of("value", String.valueOf(g.getId()),
                        "display", g.getDisplayName()))
                .toList();
        view.put("groups", memberOf);
        putExtensions(view, profile.scimExtensionJson());
        view.put("meta", meta("User", "/scim/v2/Users/" + profile.id(),
                profile.createdAt(), profile.updatedAt(), view));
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
        putExtensions(view, group.getScimExtensionJson());
        view.put("meta", meta("Group", "/scim/v2/Groups/" + group.getId(),
                group.getCreatedAt(), group.getUpdatedAt(), view));
        return view;
    }

    private Map<String, Object> meta(String resourceType, String location,
            Instant created, Instant modified, Map<String, Object> view) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("resourceType", resourceType);
        meta.put("created", String.valueOf(created));
        meta.put("lastModified", String.valueOf(modified));
        meta.put("location", location);
        meta.put("version", etag(view));
        return meta;
    }

    /**
     * Strong-enough ETag: SHA-256 over the canonical resource content
     * (meta excluded), so If-Match detects any field change even within
     * the same millisecond.
     */
    public String etag(Map<String, Object> view) {
        Map<String, Object> copy = new java.util.TreeMap<>(view);
        copy.remove("meta");
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(
                    jsonMapper.writeValueAsString(copy)
                            .getBytes(StandardCharsets.UTF_8));
            return "W/\"" + java.util.HexFormat.of().formatHex(hash, 0, 12) + "\"";
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** If-Match enforcement (412 on mismatch); "*" matches any existing. */
    public void requireIfMatch(String ifMatch, String currentEtag) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return;
        }
        for (String candidate : ifMatch.split(",")) {
            String value = candidate.trim();
            if ("*".equals(value) || normalizeEtag(value)
                    .equals(normalizeEtag(currentEtag))) {
                return;
            }
        }
        throw new ScimException(412, null,
                "If-Match precondition failed: resource was modified");
    }

    public boolean ifNoneMatchMatches(String ifNoneMatch, String currentEtag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String value = candidate.trim();
            if ("*".equals(value) || normalizeEtag(value)
                    .equals(normalizeEtag(currentEtag))) {
                return true;
            }
        }
        return false;
    }

    private String normalizeEtag(String etag) {
        String value = etag.trim();
        if (value.startsWith("W/")) {
            value = value.substring(2);
        }
        return value.replace("\"", "");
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

    private OrgProfileSync.ProfileData applyUser(
            OrgProfileSync.ProfileData profile, JsonNode body) {
        if (text(body, "externalId") != null) {
            profile = profile.withExternalId(text(body, "externalId"));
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
        profile = profile.withDisplayName(display == null ? profile.userId() : display);
        String email = emailOf(body);
        if (email != null) {
            profile = profile.withEmail(email);
        }
        if (body.has("active")) {
            profile = profile.withActive(body.path("active").asBoolean(true));
        }
        if (text(body, "title") != null) {
            profile = profile.withJobTitle(text(body, "title"));
        }
        JsonNode enterprise = body.path(ENTERPRISE_SCHEMA);
        if (text(enterprise, "department") != null) {
            profile = profile.withDepartment(text(enterprise, "department"));
        }
        JsonNode manager = enterprise.path("manager");
        String managerId = text(manager, "displayName");
        if (managerId == null) {
            managerId = resolveManagerValue(text(manager, "value"));
        }
        if (managerId != null) {
            profile = profile.withManagerUserId(managerId);
        }
        return profile
                .withScimExtensionJson(
                        extensionJson(body, profile.scimExtensionJson()))
                .withSource(DirectoryProperties.TYPE_SCIM)
                .withLastSyncAt(Instant.now());
    }

    private OrgProfileSync.ProfileData applyUserField(
            OrgProfileSync.ProfileData profile, String path, JsonNode value) {
        String field = path == null ? "" : path.toLowerCase();
        if (field.endsWith("displayname")) {
            profile = profile.withDisplayName(value == null ? profile.userId() : value.asText(profile.displayName()));
        } else if (field.endsWith("title")) {
            profile = profile.withJobTitle(value == null ? null : value.asText());
        } else if (field.endsWith("department")) {
            profile = profile.withDepartment(value == null ? null : value.asText());
        } else if (field.endsWith("externalid")) {
            profile = profile.withExternalId(value == null ? null : value.asText());
        } else if (field.contains("emails")) {
            profile = profile.withEmail(value == null ? null : emailOfValue(value));
        }
        return profile.withSource(DirectoryProperties.TYPE_SCIM);
    }

    private String resolveManagerValue(String value) {
        if (value == null) {
            return null;
        }
        // Manager value may be our SCIM id or the manager userName/externalId.
        try {
            return profiles.profileById(tenant(), Long.parseLong(value))
                    .map(OrgProfileSync.ProfileData::userId).orElse(value);
        } catch (NumberFormatException e) {
            return profiles.profileByExternalId(tenant(), value)
                    .map(OrgProfileSync.ProfileData::userId).orElse(value);
        }
    }

    private OrgProfileSync.ProfileData requireUser(String id) {
        OrgProfileSync.ProfileData profile = null;
        try {
            profile = profiles.profileById(tenant(), Long.parseLong(id)).orElse(null);
        } catch (NumberFormatException ignored) {
            // fall through to userName/externalId lookup
        }
        if (profile == null) {
            profile = profiles.profileByUserId(tenant(), id)
                    .or(() -> profiles.profileByExternalId(tenant(), id)).orElse(null);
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
            return profiles.profileById(tenant(), Long.parseLong(value))
                    .map(OrgProfileSync.ProfileData::userId).orElse(value);
        } catch (NumberFormatException e) {
            return profiles.profileByExternalId(tenant(), value)
                    .map(OrgProfileSync.ProfileData::userId).orElse(value);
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

    boolean matches(String filter,
                    Function<String, List<String>> attributes) {
        if (filter == null || filter.isBlank()) {
            return true;
        }
        return ScimFilter.parse(filter).test(attributes);
    }

    private List<String> userAttrs(OrgProfileSync.ProfileData profile, String attr) {
        String value = switch (attr) {
            case "username" -> profile.userId();
            case "externalid" -> profile.externalId();
            case "displayname", "name.formatted" -> profile.displayName();
            case "active" -> String.valueOf(profile.active());
            case "id" -> String.valueOf(profile.id());
            case "emails", "emails.value" -> profile.email();
            case "emails.type" -> profile.email() == null ? null : "work";
            case "title" -> profile.jobTitle();
            case "groups", "groups.value", "groups.display" -> null;
            default -> attr.endsWith("department") ? profile.department()
                    : extensionAttr(profile.scimExtensionJson(), attr);
        };
        if (attr.startsWith("groups")) {
            return groups.findByTenantIdOrderByDisplayNameAsc(tenant()).stream()
                    .filter(g -> g.getMemberUserIds().contains(profile.userId()))
                    .map(g -> "groups.value".equals(attr)
                            ? String.valueOf(g.getId()) : g.getDisplayName())
                    .toList();
        }
        return value == null ? List.of() : List.of(value);
    }

    private List<String> groupAttrs(ScimGroup group, String attr) {
        if (attr.startsWith("members")) {
            return group.getMemberUserIds().stream().sorted().toList();
        }
        String value = switch (attr) {
            case "displayname" -> group.getDisplayName();
            case "externalid" -> group.getExternalId();
            case "id" -> String.valueOf(group.getId());
            default -> extensionAttr(group.getScimExtensionJson(), attr);
        };
        return value == null ? List.of() : List.of(value);
    }

    private String extensionAttr(String extensionJson, String attr) {
        if (extensionJson == null) {
            return null;
        }
        try {
            JsonNode root = jsonMapper.readTree(extensionJson);
            String leaf = attr.substring(attr.lastIndexOf('.') + 1);
            for (JsonNode schema : root) {
                JsonNode value = schema.path(leaf);
                if (!value.isMissingNode() && !value.isNull()
                        && value.isValueNode()) {
                    return value.asText();
                }
            }
        } catch (Exception ignored) {
            // stored extension unreadable: no match
        }
        return null;
    }

    // ------------------------------------------------------------ sort/project

    private void sortUsers(List<OrgProfileSync.ProfileData> users,
                           String sortBy, String sortOrder) {
        if (sortBy == null || sortBy.isBlank()) {
            users.sort(java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::userId));
            return;
        }
        java.util.Comparator<OrgProfileSync.ProfileData> comparator =
                switch (sortBy.toLowerCase()) {
            case "displayname" -> java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::displayName,
                    java.util.Comparator.nullsLast(String::compareToIgnoreCase));
            case "externalid" -> java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::externalId,
                    java.util.Comparator.nullsLast(String::compareToIgnoreCase));
            case "active" -> java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::active);
            case "meta.created" -> java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::createdAt);
            case "meta.lastmodified" -> java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::updatedAt);
            default -> java.util.Comparator.comparing(
                    OrgProfileSync.ProfileData::userId,
                    String::compareToIgnoreCase);
        };
        if ("descending".equalsIgnoreCase(sortOrder)) {
            comparator = comparator.reversed();
        }
        users.sort(comparator);
    }

    private void sortGroups(List<ScimGroup> groupList, String sortBy, String sortOrder) {
        java.util.Comparator<ScimGroup> comparator =
                sortBy != null && sortBy.equalsIgnoreCase("externalId")
                        ? java.util.Comparator.comparing(ScimGroup::getExternalId,
                                java.util.Comparator.nullsLast(String::compareToIgnoreCase))
                        : java.util.Comparator.comparing(ScimGroup::getDisplayName,
                                String::compareToIgnoreCase);
        if ("descending".equalsIgnoreCase(sortOrder)) {
            comparator = comparator.reversed();
        }
        groupList.sort(comparator);
    }

    /**
     * attributes / excludedAttributes projection. id, schemas and meta
     * are always returned (RFC 7644 returned=always).
     */
    Map<String, Object> project(Map<String, Object> view, String attributes,
                                String excludedAttributes) {
        if ((attributes == null || attributes.isBlank())
                && (excludedAttributes == null || excludedAttributes.isBlank())) {
            return view;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (attributes != null && !attributes.isBlank()) {
            Set<String> wanted = new LinkedHashSet<>();
            for (String attr : attributes.split(",")) {
                wanted.add(attr.trim().toLowerCase());
            }
            view.forEach((key, value) -> {
                String lower = key.toLowerCase();
                if (wanted.contains(lower) || "id".equals(lower)
                        || "schemas".equals(lower) || "meta".equals(lower)
                        || wanted.stream().anyMatch(w -> w.startsWith(lower + ".")
                                || lower.startsWith(w + "."))) {
                    result.put(key, value);
                }
            });
            return result;
        }
        Set<String> excluded = new LinkedHashSet<>();
        for (String attr : excludedAttributes.split(",")) {
            excluded.add(attr.trim().toLowerCase());
        }
        view.forEach((key, value) -> {
            String lower = key.toLowerCase();
            if (!excluded.contains(lower) && !"id".equals(lower)) {
                result.put(key, value);
            } else if ("id".equals(lower) || "schemas".equals(lower)
                    || "meta".equals(lower)) {
                result.put(key, value);
            }
        });
        return result;
    }

    // ------------------------------------------------------------ bulk/search

    /**
     * Bulk operations (RFC 7644 §3.7): POST/PUT/PATCH/DELETE on
     * /Users|/Groups[/{id}], bulkId references in member values
     * (bulkId:xxx), failOnErrors stops at the Nth error.
     */
    public Map<String, Object> bulk(JsonNode body) {
        JsonNode operations = body == null ? null : body.get("Operations");
        if (operations == null || !operations.isArray()) {
            throw new ScimException(400, "invalidSyntax",
                    "Bulk body must contain Operations");
        }
        int max = properties.getScim().getMaxBulkOperations();
        if (operations.size() > max) {
            throw new ScimException(413, "tooMany",
                    "Bulk operations exceed maxOperations=" + max);
        }
        int failOnErrors = body.path("failOnErrors").asInt(0);
        Map<String, String> bulkIds = new LinkedHashMap<>();
        List<Map<String, Object>> results = new ArrayList<>();
        int errors = 0;
        for (JsonNode operation : operations) {
            String method = lower(text(operation, "method"));
            String path = text(operation, "path");
            String bulkId = text(operation, "bulkId");
            Map<String, Object> result = new LinkedHashMap<>();
            if (bulkId != null) {
                result.put("bulkId", bulkId);
            }
            result.put("method", method == null ? "" : method.toUpperCase());
            try {
                JsonNode data = resolveBulkRefs(operation.path("data"), bulkIds);
                Map<String, Object> response = bulkOne(method, path, data, result);
                if (bulkId != null && response != null
                        && response.get("id") != null) {
                    bulkIds.put(bulkId, String.valueOf(response.get("id")));
                }
                if (response != null) {
                    result.put("response", response);
                }
            } catch (ScimException e) {
                errors++;
                result.put("status", String.valueOf(e.status()));
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("schemas", List.of(ERROR_SCHEMA));
                if (e.scimType() != null) {
                    error.put("scimType", e.scimType());
                }
                error.put("detail", e.getMessage());
                error.put("status", String.valueOf(e.status()));
                result.put("response", error);
                if (failOnErrors > 0 && errors >= failOnErrors) {
                    results.add(result);
                    break;
                }
            }
            results.add(result);
        }
        audit("bulk", tenant(), "-", "ops=" + results.size() + " errors=" + errors);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("schemas", List.of(BULK_RESPONSE_SCHEMA));
        response.put("Operations", results);
        return response;
    }

    private Map<String, Object> bulkOne(String method, String path, JsonNode data,
                                        Map<String, Object> result) {
        if (method == null || path == null) {
            throw new ScimException(400, "invalidSyntax",
                    "Bulk operation needs method and path");
        }
        String normalized = path.startsWith("/scim/v2")
                ? path.substring("/scim/v2".length()) : path;
        boolean users = normalized.startsWith("/Users");
        boolean groupsPath = normalized.startsWith("/Groups");
        if (!users && !groupsPath) {
            throw new ScimException(400, "invalidPath", "Unsupported bulk path: " + path);
        }
        String id = normalized.length() > 7 && normalized.charAt(6) == '/'
                ? normalized.substring(7) : null;
        if (groupsPath) {
            id = normalized.length() > 8 && normalized.charAt(7) == '/'
                    ? normalized.substring(8) : null;
        }
        Map<String, Object> response = switch (method) {
            case "post" -> users ? createUser(data) : createGroup(data);
            case "put" -> users ? replaceUser(requireId(id, path), data)
                    : replaceGroup(requireId(id, path), data);
            case "patch" -> users ? patchUser(requireId(id, path), data)
                    : patchGroup(requireId(id, path), data);
            case "delete" -> {
                if (users) {
                    deleteUser(requireId(id, path));
                } else {
                    deleteGroup(requireId(id, path));
                }
                yield null;
            }
            default -> throw new ScimException(400, "invalidSyntax",
                    "Unsupported bulk method: " + method);
        };
        int status = "post".equals(method) ? 201 : "delete".equals(method) ? 204 : 200;
        result.put("status", String.valueOf(status));
        if (response != null && response.get("meta") instanceof Map<?, ?> meta) {
            result.put("location", meta.get("location"));
            result.put("version", meta.get("version"));
        }
        return response;
    }

    private String requireId(String id, String path) {
        if (id == null || id.isBlank()) {
            throw new ScimException(400, "invalidPath",
                    "Bulk path needs a resource id: " + path);
        }
        return id;
    }

    private JsonNode resolveBulkRefs(JsonNode data, Map<String, String> bulkIds) {
        if (data == null || data.isMissingNode() || bulkIds.isEmpty()) {
            return data;
        }
        try {
            String json = jsonMapper.writeValueAsString(data);
            for (Map.Entry<String, String> entry : bulkIds.entrySet()) {
                json = json.replace("bulkId:" + entry.getKey(), entry.getValue());
            }
            return jsonMapper.readTree(json);
        } catch (Exception e) {
            return data;
        }
    }

    /** POST /.search body -> list query (RFC 7644 §3.4.3). */
    public Map<String, Object> search(boolean users, JsonNode body) {
        String filter = text(body, "filter");
        Integer startIndex = body.has("startIndex")
                ? body.path("startIndex").asInt() : null;
        Integer count = body.has("count") ? body.path("count").asInt() : null;
        String sortBy = text(body, "sortBy");
        String sortOrder = text(body, "sortOrder");
        String attributes = joinAttrArray(body.path("attributes"));
        String excluded = joinAttrArray(body.path("excludedAttributes"));
        return users
                ? listUsers(filter, startIndex, count, sortBy, sortOrder,
                        attributes, excluded)
                : listGroups(filter, startIndex, count, sortBy, sortOrder,
                        attributes, excluded);
    }

    private String joinAttrArray(JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            return null;
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> values.add(item.asText()));
        return String.join(",", values);
    }

    // ------------------------------------------------------------ extensions

    private String extensionJson(JsonNode body, String existing) {
        if (body == null || !body.isObject()) {
            return existing;
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        if (existing != null && !existing.isBlank()) {
            try {
                merged.putAll(jsonMapper.readValue(existing, Map.class));
            } catch (Exception ignored) {
                // replace unreadable extension blob
            }
        }
        boolean changed = false;
        for (String schema : EXTENSION_SCHEMAS) {
            JsonNode node = body.get(schema);
            if (node != null && node.isObject()) {
                try {
                    merged.put(schema, jsonMapper.convertValue(node, Map.class));
                    changed = true;
                } catch (Exception ignored) {
                    // skip unconvertible extension
                }
            }
        }
        if (!changed) {
            return existing;
        }
        try {
            return jsonMapper.writeValueAsString(merged);
        } catch (Exception e) {
            return existing;
        }
    }

    @SuppressWarnings("unchecked")
    private void putExtensions(Map<String, Object> view, String extensionJson) {
        if (extensionJson == null || extensionJson.isBlank()) {
            return;
        }
        try {
            Map<String, Object> extensions =
                    jsonMapper.readValue(extensionJson, Map.class);
            List<String> schemas = new ArrayList<>(
                    (List<String>) view.get("schemas"));
            extensions.forEach((schema, value) -> {
                view.put(schema, value);
                if (!schemas.contains(schema)) {
                    schemas.add(schema);
                }
            });
            view.put("schemas", schemas);
        } catch (Exception ignored) {
            // unreadable extension blob: omit
        }
    }

    static String stripDomain(String value) {
        return value == null ? null
                : Wso2ScimDirectoryProvider.stripDomain(value);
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
        log.info("SCIM_AUDIT action={} tenant={} provisioner={} id={} result={}",
                action, tenant, provisioner(), id, result);
    }
}
