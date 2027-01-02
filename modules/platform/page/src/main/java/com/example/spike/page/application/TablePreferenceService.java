package com.example.spike.page.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.page.infrastructure.persistence.TablePreferenceEntity;
import com.example.spike.page.infrastructure.persistence.TablePreferenceRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persisted grid layout per user/tenant (contract addendum section 6):
 * one personal layout + named favorites (at most 20), deep schema
 * validation, optimistic version with 409 on stale writes, default
 * chain personal &gt; role &gt; tenant &gt; element config, read-only
 * sharing inside the tenant (copy-to-own, owner/admin revoke) and an
 * audit row for every mutation. No new table: role/tenant defaults
 * and shares live as sentinel rows in table_preference (reserved
 * user ids), so cross-tenant lookups simply find nothing (404) and
 * no Flyway migration is needed. The optimistic version is stored
 * inside the JSON document ("_v", stripped on read); a per-key lock
 * serialises check-then-write on this node.
 */
@Service
public class TablePreferenceService {

    /** Structured layout error rendered by the controller. */
    public static class LayoutException extends RuntimeException {
        private final int status;
        private final String code;
        private final transient List<GridLayoutValidator.Problem> problems;
        private final transient JsonNode current;

        LayoutException(int status, String code, String message) {
            this(status, code, message, List.of(), null);
        }

        LayoutException(int status, String code, String message,
                        List<GridLayoutValidator.Problem> problems,
                        JsonNode current) {
            super(message);
            this.status = status;
            this.code = code;
            this.problems = problems;
            this.current = current;
        }

        public int status() { return status; }
        public String code() { return code; }
        public List<GridLayoutValidator.Problem> problems() {
            return problems;
        }
        public JsonNode current() { return current; }
    }

    private static final int MAX_JSON_LENGTH = 20000;
    private static final int MAX_FAVORITES = 20;
    private static final Set<String> KEYS =
            Set.of("columns", "favorites", "layout", "version");
    private static final String TENANT_DEFAULT_USER = "__tenant_default__";
    private static final String ROLE_DEFAULT_PREFIX = "__role_default__:";
    private static final String SHARE_PREFIX = "__share__:";
    private static final Set<String> DESIGN_GROUPS =
            Set.of("admin", "access-design");

    private final TablePreferenceRepository repository;
    private final ObjectProvider<AuditTrail> auditTrail;
    private final ObjectMapper mapper = new ObjectMapper();
    private final GridLayoutValidator validator = new GridLayoutValidator();
    private final ConcurrentHashMap<String, Object> locks =
            new ConcurrentHashMap<>();

    public TablePreferenceService(TablePreferenceRepository repository,
                                  ObjectProvider<AuditTrail> auditTrail) {
        this.repository = repository;
        this.auditTrail = auditTrail;
    }

    public JsonNode get(String tenantId, String userId, Set<String> groups,
                        String scopeKey, String componentId) {
        validateKeys(scopeKey, componentId);
        var personal = find(tenantId, userId, scopeKey, componentId);
        if (personal != null) {
            return view(personal, "personal");
        }
        if (groups != null) {
            for (String group : groups.stream().sorted().toList()) {
                var roleDefault = find(tenantId,
                        ROLE_DEFAULT_PREFIX + group, scopeKey, componentId);
                if (roleDefault != null) {
                    return view(roleDefault, "role-default");
                }
            }
        }
        var tenantDefault = find(tenantId, TENANT_DEFAULT_USER,
                scopeKey, componentId);
        if (tenantDefault != null) {
            return view(tenantDefault, "tenant-default");
        }
        return emptyView("element");
    }

    @Transactional
    public JsonNode put(String tenantId, String userId, String scopeKey,
                        String componentId, JsonNode body) {
        validateKeys(scopeKey, componentId);
        synchronized (lock(tenantId, userId, scopeKey, componentId)) {
            var existing = find(tenantId, userId, scopeKey, componentId);
            ObjectNode stored = mergeAndValidate(existing, body);
            checkVersion(existing, body, "personal");
            int newVersion = versionOf(existing) + 1;
            stored.put("_v", newVersion);
            var saved = save(tenantId, userId, scopeKey, componentId, stored);
            audit(tenantId, userId, "GRID_LAYOUT_PUT", scopeKey, componentId,
                    summary(stored, versionOf(existing), newVersion,
                            "personal"));
            return view(saved, "personal");
        }
    }

    @Transactional
    public void delete(String tenantId, String userId, String scopeKey,
                       String componentId) {
        validateKeys(scopeKey, componentId);
        synchronized (lock(tenantId, userId, scopeKey, componentId)) {
            var existing = find(tenantId, userId, scopeKey, componentId);
            if (existing != null) {
                repository.delete(existing);
                audit(tenantId, userId, "GRID_LAYOUT_DELETE", scopeKey,
                        componentId, "version " + versionOf(existing)
                                + "->0 source personal");
            }
        }
    }

    @Transactional
    public JsonNode putDefault(String tenantId, String userId,
                               Set<String> groups, String scopeKey,
                               String componentId, JsonNode body) {
        validateKeys(scopeKey, componentId);
        requireDesign(groups);
        String targetUser = defaultUser(body);
        String source = targetUser.equals(TENANT_DEFAULT_USER)
                ? "tenant-default" : "role-default";
        synchronized (lock(tenantId, targetUser, scopeKey, componentId)) {
            var existing = find(tenantId, targetUser, scopeKey, componentId);
            ObjectNode stored = mergeAndValidate(existing, body);
            checkVersion(existing, body, source);
            int newVersion = versionOf(existing) + 1;
            stored.put("_v", newVersion);
            var saved = save(tenantId, targetUser, scopeKey, componentId,
                    stored);
            audit(tenantId, userId, "GRID_LAYOUT_DEFAULT_PUT", scopeKey,
                    componentId, summary(stored, versionOf(existing),
                            newVersion, source));
            return view(saved, source);
        }
    }

    @Transactional
    public void deleteDefault(String tenantId, String userId,
                              Set<String> groups, String scopeKey,
                              String componentId, String target,
                              String role) {
        validateKeys(scopeKey, componentId);
        requireDesign(groups);
        ObjectNode probe = mapper.createObjectNode();
        probe.put("target", target == null ? "tenant" : target);
        if (role != null) {
            probe.put("role", role);
        }
        String targetUser = defaultUser(probe);
        synchronized (lock(tenantId, targetUser, scopeKey, componentId)) {
            var existing = find(tenantId, targetUser, scopeKey, componentId);
            if (existing != null) {
                repository.delete(existing);
                audit(tenantId, userId, "GRID_LAYOUT_DEFAULT_DELETE",
                        scopeKey, componentId, "version "
                                + versionOf(existing) + "->0 source "
                                + (targetUser.equals(TENANT_DEFAULT_USER)
                                        ? "tenant-default" : "role-default"));
            }
        }
    }

    @Transactional
    public JsonNode share(String tenantId, String userId, String scopeKey,
                          String componentId, JsonNode body) {
        validateKeys(scopeKey, componentId);
        var personal = find(tenantId, userId, scopeKey, componentId);
        if (personal == null) {
            throw new LayoutException(404, "NOT_FOUND",
                    "Chưa có layout cá nhân để chia sẻ");
        }
        String name = body == null ? null
                : GridLayoutValidator.text(body.get("name"));
        if (name != null && name.length() > 80) {
            throw validation(List.of(new GridLayoutValidator.Problem(
                    "name", "OUT_OF_RANGE", "Tên chia sẻ tối đa 80 ký tự")));
        }
        String shareId = UUID.randomUUID().toString();
        ObjectNode stored = parse(personal.getPreferenceJson());
        stored.remove("_v");
        stored.put("_owner", userId);
        if (name != null) {
            stored.put("_name", name);
        }
        save(tenantId, SHARE_PREFIX + shareId, scopeKey, componentId, stored);
        audit(tenantId, userId, "GRID_LAYOUT_SHARE", scopeKey, componentId,
                "share " + shareId + " " + summary(stored,
                        versionOf(personal), versionOf(personal), "shared"));
        return shareView(shareId, scopeKey, componentId, stored);
    }

    public JsonNode getShare(String tenantId, String shareId) {
        var entity = findShare(tenantId, shareId);
        return shareView(shareId, entity.getScopeKey(),
                entity.getComponentId(), parse(entity.getPreferenceJson()));
    }

    @Transactional
    public JsonNode copyShare(String tenantId, String userId, String shareId) {
        var entity = findShare(tenantId, shareId);
        String scopeKey = entity.getScopeKey();
        String componentId = entity.getComponentId();
        synchronized (lock(tenantId, userId, scopeKey, componentId)) {
            var existing = find(tenantId, userId, scopeKey, componentId);
            ObjectNode stored = parse(entity.getPreferenceJson());
            stored.remove("_owner");
            stored.remove("_name");
            int newVersion = versionOf(existing) + 1;
            stored.put("_v", newVersion);
            var saved = save(tenantId, userId, scopeKey, componentId, stored);
            audit(tenantId, userId, "GRID_LAYOUT_COPY", scopeKey, componentId,
                    "share " + shareId + " " + summary(stored,
                            versionOf(existing), newVersion, "personal"));
            return view(saved, "personal");
        }
    }

    @Transactional
    public void revokeShare(String tenantId, String userId,
                            Set<String> groups, String shareId) {
        var entity = findShare(tenantId, shareId);
        ObjectNode stored = parse(entity.getPreferenceJson());
        String owner = GridLayoutValidator.text(stored.get("_owner"));
        if (!userId.equals(owner) && !isDesign(groups)) {
            throw new LayoutException(403, "FORBIDDEN",
                    "Chỉ chủ sở hữu hoặc quản trị mới thu hồi được chia sẻ");
        }
        repository.delete(entity);
        audit(tenantId, userId, "GRID_LAYOUT_REVOKE", entity.getScopeKey(),
                entity.getComponentId(), "share " + shareId);
    }

    private TablePreferenceEntity findShare(String tenantId, String shareId) {
        if (shareId == null || !shareId.matches("[A-Za-z0-9-]{1,64}")) {
            throw new LayoutException(404, "NOT_FOUND",
                    "Không tìm thấy layout chia sẻ");
        }
        return repository.findByTenantIdAndUserId(
                        tenantId, SHARE_PREFIX + shareId)
                .orElseThrow(() -> new LayoutException(404, "NOT_FOUND",
                        "Không tìm thấy layout chia sẻ"));
    }

    private JsonNode shareView(String shareId, String scopeKey,
                               String componentId, ObjectNode stored) {
        ObjectNode out = mapper.createObjectNode();
        out.put("shareId", shareId);
        out.put("scopeKey", scopeKey);
        out.put("componentId", componentId);
        out.put("owner", GridLayoutValidator.text(stored.get("_owner")));
        String name = GridLayoutValidator.text(stored.get("_name"));
        if (name != null) {
            out.put("name", name);
        }
        copyLayoutFields(stored, out);
        out.put("source", "shared");
        out.put("readOnly", true);
        return out;
    }

    private JsonNode view(TablePreferenceEntity entity, String source) {
        ObjectNode stored = parse(entity.getPreferenceJson());
        ObjectNode out = mapper.createObjectNode();
        copyLayoutFields(stored, out);
        out.put("version", versionOf(entity));
        if (entity.getUpdatedAt() == null) {
            out.putNull("updatedAt");
        } else {
            out.put("updatedAt", entity.getUpdatedAt().toString());
        }
        out.put("source", source);
        return out;
    }

    private void copyLayoutFields(ObjectNode stored, ObjectNode out) {
        for (String key : List.of("columns", "favorites", "layout")) {
            JsonNode value = stored.get(key);
            if (value != null && !value.isNull()) {
                out.set(key, value.deepCopy());
            }
        }
    }

    private ObjectNode mergeAndValidate(TablePreferenceEntity existing,
                                        JsonNode body) {
        List<GridLayoutValidator.Problem> problems = new ArrayList<>();
        if (body != null && !body.isNull() && !body.isObject()) {
            throw validation(List.of(new GridLayoutValidator.Problem(
                    "body", "TYPE", "Nội dung phải là một đối tượng")));
        }
        if (body != null && body.isObject()) {
            body.properties().forEach(entry -> {
                if (!KEYS.contains(entry.getKey())
                        && !entry.getKey().equals("target")
                        && !entry.getKey().equals("role")) {
                    problems.add(new GridLayoutValidator.Problem(
                            entry.getKey(), "UNKNOWN_FIELD",
                            "Trường không được hỗ trợ: " + entry.getKey()));
                }
            });
        }
        ObjectNode stored = existing == null
                ? mapper.createObjectNode()
                : parse(existing.getPreferenceJson());
        stored.remove("_v");
        if (body != null && body.isObject()) {
            for (String key : List.of("columns", "favorites", "layout")) {
                JsonNode value = body.get(key);
                if (value != null) {
                    if (value.isNull()) {
                        stored.remove(key);
                    } else {
                        stored.set(key, value.deepCopy());
                    }
                }
            }
        }
        if ((body == null || body.get("layout") == null)
                && stored.get("columns") != null
                && stored.get("layout") == null) {
            ObjectNode legacy = validator.layoutFromLegacyColumns(
                    stored.get("columns"));
            if (legacy != null) {
                stored.set("layout", legacy);
            }
        }
        JsonNode columns = stored.get("columns");
        if (columns != null && !columns.isObject()) {
            problems.add(new GridLayoutValidator.Problem("columns", "TYPE",
                    "columns phải là đối tượng {order, visible}"));
        }
        problems.addAll(validator.validateLayout(stored.get("layout"),
                "layout"));
        problems.addAll(validateFavorites(stored.get("favorites")));
        if (stored.toString().length() > MAX_JSON_LENGTH) {
            problems.add(new GridLayoutValidator.Problem("body",
                    "TOO_LARGE", "Layout vượt quá giới hạn 20000 ký tự"));
        }
        if (!problems.isEmpty()) {
            throw validation(problems);
        }
        return stored;
    }

    private List<GridLayoutValidator.Problem> validateFavorites(
            JsonNode favorites) {
        List<GridLayoutValidator.Problem> problems = new ArrayList<>();
        if (favorites == null || favorites.isNull()) {
            return problems;
        }
        if (!favorites.isArray() || favorites.size() > MAX_FAVORITES) {
            problems.add(new GridLayoutValidator.Problem("favorites",
                    "TOO_MANY", "Tối đa " + MAX_FAVORITES + " mục yêu thích"));
            return problems;
        }
        for (int i = 0; i < favorites.size(); i++) {
            JsonNode favorite = favorites.get(i);
            String name = favorite == null ? null
                    : GridLayoutValidator.text(favorite.get("name"));
            if (name == null || name.isBlank() || name.length() > 80) {
                problems.add(new GridLayoutValidator.Problem(
                        "favorites[" + i + "].name", "REQUIRED",
                        "Mỗi mục yêu thích cần tên (tối đa 80 ký tự)"));
            }
            if (favorite != null && favorite.get("layout") != null) {
                problems.addAll(validator.validateLayout(
                        favorite.get("layout"), "favorites[" + i + "].layout"));
            }
        }
        return problems;
    }

    private void checkVersion(TablePreferenceEntity existing, JsonNode body,
                              String source) {
        JsonNode sent = body == null ? null : body.get("version");
        if (sent == null || sent.isNull()) {
            return;
        }
        int current = versionOf(existing);
        if (!sent.isIntegralNumber() || sent.asInt() != current) {
            JsonNode currentView = existing == null
                    ? emptyView(source) : view(existing, source);
            throw new LayoutException(409, "GRID_LAYOUT_CONFLICT",
                    "Layout đã bị thay đổi ở nơi khác, hãy tải lại bản mới",
                    List.of(), currentView);
        }
    }

    private JsonNode emptyView(String source) {
        ObjectNode empty = mapper.createObjectNode();
        empty.put("version", 0);
        empty.putNull("updatedAt");
        empty.put("source", source);
        return empty;
    }

    private String defaultUser(JsonNode body) {
        String target = body == null ? null
                : GridLayoutValidator.text(body.get("target"));
        if (target == null || target.equals("tenant")) {
            return TENANT_DEFAULT_USER;
        }
        if (target.equals("role")) {
            String role = GridLayoutValidator.text(body.get("role"));
            if (role == null || !role.matches("[A-Za-z0-9_.-]{1,64}")) {
                throw validation(List.of(new GridLayoutValidator.Problem(
                        "role", "REQUIRED",
                        "Đặt mặc định theo vai trò cần tên vai trò hợp lệ")));
            }
            return ROLE_DEFAULT_PREFIX + role;
        }
        throw validation(List.of(new GridLayoutValidator.Problem(
                "target", "INVALID_VALUE",
                "Mục tiêu mặc định phải là tenant hoặc role")));
    }

    private boolean isDesign(Set<String> groups) {
        return groups != null && groups.stream()
                .anyMatch(DESIGN_GROUPS::contains);
    }

    private void requireDesign(Set<String> groups) {
        if (!isDesign(groups)) {
            throw new LayoutException(403, "FORBIDDEN",
                    "Chỉ quản trị tenant hoặc quyền thiết kế mới đặt được "
                            + "layout mặc định");
        }
    }

    private TablePreferenceEntity find(String tenantId, String userId,
                                       String scopeKey, String componentId) {
        return repository
                .findByTenantIdAndUserIdAndScopeKeyAndComponentId(
                        tenantId, userId, scopeKey, componentId)
                .orElse(null);
    }

    private TablePreferenceEntity save(String tenantId, String userId,
                                       String scopeKey, String componentId,
                                       ObjectNode stored) {
        String json = stored.toString();
        Instant now = Instant.now();
        var entity = find(tenantId, userId, scopeKey, componentId);
        if (entity == null) {
            entity = new TablePreferenceEntity(tenantId, userId, scopeKey,
                    componentId, json, now);
        } else {
            entity.update(json, now);
        }
        return repository.save(entity);
    }

    private int versionOf(TablePreferenceEntity entity) {
        if (entity == null) {
            return 0;
        }
        JsonNode version = parse(entity.getPreferenceJson()).get("_v");
        return version != null && version.isIntegralNumber()
                ? version.asInt() : 1;
    }

    private ObjectNode parse(String json) {
        try {
            JsonNode node = mapper.readTree(json == null ? "{}" : json);
            return node != null && node.isObject()
                    ? (ObjectNode) node : mapper.createObjectNode();
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private void validateKeys(String scopeKey, String componentId) {
        if (scopeKey == null || !scopeKey.matches("[A-Za-z0-9_.-]{1,128}")
                || componentId == null
                || !componentId.matches("[A-Za-z0-9_.-]{1,128}")) {
            throw validation(List.of(new GridLayoutValidator.Problem(
                    "scopeKey", "INVALID_FIELD",
                    "Phạm vi hoặc thành phần không hợp lệ")));
        }
    }

    private LayoutException validation(
            List<GridLayoutValidator.Problem> problems) {
        return new LayoutException(400, "GRID_VALIDATION",
                "Layout không hợp lệ", problems, null);
    }

    private String summary(ObjectNode stored, int oldVersion, int newVersion,
                           String source) {
        JsonNode layout = stored.get("layout");
        int columns = layout != null && layout.get("columns") != null
                && layout.get("columns").isArray()
                ? layout.get("columns").size() : 0;
        int filters = layout != null && layout.get("filters") != null
                && layout.get("filters").isArray()
                ? layout.get("filters").size() : 0;
        int favorites = stored.get("favorites") != null
                && stored.get("favorites").isArray()
                ? stored.get("favorites").size() : 0;
        return "columns=" + columns + " filters=" + filters
                + " favorites=" + favorites + " version " + oldVersion
                + "->" + newVersion + " source " + source;
    }

    private void audit(String tenantId, String actor, String action,
                       String scopeKey, String componentId, String detail) {
        AuditTrail trail = auditTrail.getIfAvailable();
        if (trail != null) {
            trail.record(AuditTrail.AuditEvent.user(tenantId,
                    AuditDefaults.CONFIG, action, actor,
                    "table-preference", scopeKey + "/" + componentId,
                    AuditDefaults.SUCCESS, detail));
        }
    }

    private Object lock(String tenantId, String userId, String scopeKey,
                        String componentId) {
        return locks.computeIfAbsent(
                tenantId + "|" + userId + "|" + scopeKey + "|" + componentId,
                key -> new Object());
    }
}
