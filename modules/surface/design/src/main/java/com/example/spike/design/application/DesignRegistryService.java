package com.example.spike.design.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.text.Normalizer;

import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.api.DesignException;
import com.example.spike.design.domain.DesignFields;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.infrastructure.persistence.DesignAppEntity;
import com.example.spike.design.infrastructure.persistence.DesignAppRepository;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.design.infrastructure.persistence.DesignPackageRepository;
import com.example.spike.design.infrastructure.persistence.DesignWorkspaceEntity;
import com.example.spike.design.infrastructure.persistence.DesignWorkspaceRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned workspace/app/model registry behind the Design shell. The
 * registry stores metadata and a refKey into the module that owns the real
 * definition; it never replaces those modules' APIs. Every query is scoped
 * to the caller's tenant, so another tenant sees empty lists and 404s.
 * Seeds the default tenant with workspace {@code default}, app
 * {@code loanApp} and models referencing the existing sample definitions,
 * plus bpmn/cmmn/dmn sample models carrying this project's own sample XML
 * and event/channel models referencing the eventregistry seed definitions.
 */
@Service
public class DesignRegistryService {

    /** Column limits mirrored as clean 400s (never a DB 500). */
    static final int MAX_NAME_LENGTH = 255;
    static final int MAX_KEY_LENGTH = 255;
    static final int MAX_DESCRIPTION_LENGTH = 2000;
    static final int MAX_CONTENT_LENGTH = 200000;

    private final DesignWorkspaceRepository workspaces;
    private final DesignAppRepository apps;
    private final DesignModelRepository models;
    private final DesignPackageRepository packages;
    private final ReportDesignModelGuard reportGuard;
    private final tools.jackson.databind.ObjectMapper objectMapper =
            new tools.jackson.databind.ObjectMapper();

    public DesignRegistryService(DesignWorkspaceRepository workspaces, DesignAppRepository apps,
                                 DesignModelRepository models,
                                 DesignPackageRepository packages,
                                 ReportDesignModelGuard reportGuard) {
        this.workspaces = workspaces;
        this.apps = apps;
        this.models = models;
        this.packages = packages;
        this.reportGuard = reportGuard;
        seedSamples();
    }

    // --- workspaces ---

    public List<Map<String, Object>> listWorkspaces(String tenantId) {
        return latestPerKey(workspaces.findByTenantIdOrderByWorkspaceKeyAscVersionDesc(tenant(tenantId)),
                DesignWorkspaceEntity::getWorkspaceKey, this::workspaceView);
    }

    public Map<String, Object> getWorkspace(String tenantId, String key) {
        return workspaces.findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(tenant(tenantId), key)
                .map(this::workspaceView)
                .orElseThrow(() -> notFound("Workspace", key));
    }

    @Transactional
    public Map<String, Object> saveWorkspace(String tenantId, JsonNode body) {
        String tenant = tenant(tenantId);
        String key = requireKey(body);
        String name = text(body, DesignFields.NAME, key);
        requireLength(DesignFields.NAME, name, MAX_NAME_LENGTH);
        requireLength(DesignFields.DESCRIPTION,
                text(body, DesignFields.DESCRIPTION, null),
                MAX_DESCRIPTION_LENGTH);
        int version = workspaces.findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(tenant, key)
                .map(e -> e.getVersion() + 1).orElse(1);
        return workspaceView(workspaces.save(new DesignWorkspaceEntity(tenant, key, name,
                text(body, DesignFields.DESCRIPTION, null), version, Instant.now())));
    }

    // --- apps ---

    public List<Map<String, Object>> listApps(String tenantId, String workspaceKey) {
        List<Map<String, Object>> result = latestPerKey(
                apps.findByTenantIdOrderByAppKeyAscVersionDesc(tenant(tenantId)),
                DesignAppEntity::getAppKey, this::appView);
        if (workspaceKey != null && !workspaceKey.isBlank()) {
            result.removeIf(app -> !workspaceKey.equals(app.get(DesignFields.WORKSPACE_KEY)));
        }
        return result;
    }

    public Map<String, Object> getApp(String tenantId, String key) {
        return apps.findFirstByTenantIdAndAppKeyOrderByVersionDesc(tenant(tenantId), key)
                .map(this::appView)
                .orElseThrow(() -> notFound("App", key));
    }

    @Transactional
    public Map<String, Object> saveApp(String tenantId, JsonNode body) {
        String tenant = tenant(tenantId);
        String key = requireKey(body);
        String workspaceKey = text(body, DesignFields.WORKSPACE_KEY, DesignDefaults.SEED_WORKSPACE_KEY);
        // The workspace must exist in the caller's tenant (404 otherwise, so
        // apps cannot be attached across tenants).
        getWorkspace(tenant, workspaceKey);
        requireLength(DesignFields.NAME,
                text(body, DesignFields.NAME, key), MAX_NAME_LENGTH);
        requireLength(DesignFields.DESCRIPTION,
                text(body, DesignFields.DESCRIPTION, null),
                MAX_DESCRIPTION_LENGTH);
        var previousApp = apps
                .findFirstByTenantIdAndAppKeyOrderByVersionDesc(tenant, key);
        // Moving an app that still owns models would orphan them in the
        // old workspace (list/deploy disagree); refuse instead.
        if (previousApp.isPresent()
                && !previousApp.get().getWorkspaceKey().equals(workspaceKey)
                && models.findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(
                        tenant).stream().anyMatch(m -> key.equals(m.getAppKey()))) {
            throw new DesignException(ErrorCodes.CONFLICT, 409,
                    "App '" + key + "' still has models in workspace '"
                    + previousApp.get().getWorkspaceKey()
                    + "'; move or delete them before moving the app");
        }
        int version = previousApp.map(e -> e.getVersion() + 1).orElse(1);
        return appView(apps.save(new DesignAppEntity(tenant, workspaceKey, key,
                text(body, DesignFields.NAME, key), text(body, DesignFields.DESCRIPTION, null),
                version, Instant.now())));
    }

    // --- models ---

    public List<Map<String, Object>> listModels(String tenantId, String workspaceKey, String appKey,
                                                String type, String query) {
        List<DesignModelEntity> rows =
                models.findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(tenant(tenantId));
        Map<String, DesignModelEntity> latest = new LinkedHashMap<>();
        for (DesignModelEntity row : rows) {
            latest.putIfAbsent(row.getModelType() + "/" + row.getModelKey(), row);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        String needle = query == null ? "" : fold(query.trim());
        for (DesignModelEntity row : latest.values()) {
            if (workspaceKey != null && !workspaceKey.isBlank()
                    && !workspaceKey.equals(row.getWorkspaceKey())) {
                continue;
            }
            if (appKey != null && !appKey.isBlank() && !appKey.equals(row.getAppKey())) {
                continue;
            }
            if (type != null && !type.isBlank() && !type.equals(row.getModelType())) {
                continue;
            }
            if (!needle.isEmpty() && !fold(row.getModelKey()).contains(needle)
                    && !fold(row.getName()).contains(needle)) {
                continue;
            }
            result.add(modelView(row, false,
                    deployedVersions(tenant(tenantId), row)));
        }
        return result;
    }

    public Map<String, Object> getModel(String tenantId, String key, String type) {
        String tenant = tenant(tenantId);
        if (type != null && !type.isBlank()) {
            return models.findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(tenant, type, key)
                    .map(row -> modelView(row, true))
                    .orElseThrow(() -> notFound("Model", key));
        }
        return models.findByTenantIdAndModelKeyOrderByVersionDesc(tenant, key).stream()
                .findFirst()
                .map(row -> modelView(row, true))
                .orElseThrow(() -> notFound("Model", key));
    }

    @Transactional
    public Map<String, Object> saveModel(String tenantId, JsonNode body) {
        return saveModel(tenantId, body, null);
    }

    @Transactional
    public Map<String, Object> saveModel(String tenantId, JsonNode body,
                                         String user) {
        String tenant = tenant(tenantId);
        String key = requireKey(body);
        String type = text(body, DesignFields.TYPE, null);
        if (!ModelTypes.isKnown(type)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown model type '" + type + "'; known types: " + ModelTypes.ALL);
        }
        String workspaceKey = text(body, DesignFields.WORKSPACE_KEY, DesignDefaults.SEED_WORKSPACE_KEY);
        String appKey = text(body, DesignFields.APP_KEY, DesignDefaults.SEED_APP_KEY);
        getWorkspace(tenant, workspaceKey);
        getApp(tenant, appKey);
        var previous = models
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, type, key);
        requireLength(DesignFields.NAME,
                text(body, DesignFields.NAME, key), MAX_NAME_LENGTH);
        requireLength(DesignFields.DESCRIPTION,
                text(body, DesignFields.DESCRIPTION, null),
                MAX_DESCRIPTION_LENGTH);
        requireLength(DesignFields.REF_KEY,
                text(body, DesignFields.REF_KEY, key), MAX_KEY_LENGTH);
        requireLength(DesignFields.CONTENT,
                text(body, DesignFields.CONTENT, null),
                MAX_CONTENT_LENGTH);
        // Vòng 9: a report definition saved straight through the
        // registry must pass the same parameter-default gate as
        // validate/draft/render, before any version bump. Only
        // report models are judged; other types keep their
        // owning-module validation.
        if (ModelTypes.REPORT.equals(type)) {
            reportGuard.requireValidRegistryBody(body);
        }
        int currentVersion = previous.map(e -> e.getVersion()).orElse(0);
        // Overwrite protection is not opt-in (style guide 7.5): updating
        // an existing model requires the version the caller loaded.
        JsonNode expectedNode = body == null ? null
                : body.get(DesignFields.EXPECTED_VERSION);
        if (expectedNode == null || expectedNode.isNull()) {
            if (currentVersion > 0) {
                throw new DesignException(ErrorCodes.CONFLICT, 409,
                        "Model '" + key + "' already exists at version "
                        + currentVersion + "; expectedVersion is required "
                        + "when saving over it");
            }
        } else if (!expectedNode.isNumber()
                || expectedNode.asInt() != currentVersion) {
            throw new DesignException(ErrorCodes.CONFLICT, 409,
                    "Model '" + key + "' was changed by someone else "
                    + "(expectedVersion " + expectedNode.asText()
                    + ", current version " + currentVersion
                    + "); reload before saving");
        }
        // A lock held by someone else blocks save, not just unlock.
        if (previous.isPresent()) {
            String holder = previous.get().getLockedBy();
            if (holder != null && user != null && !holder.equals(user)) {
                throw new DesignException(ErrorCodes.CONFLICT, 409,
                        "Model '" + key + "' is locked by " + holder);
            }
        }
        int version = currentVersion + 1;
        String refKey = text(body, DesignFields.REF_KEY, key);
        DesignModelEntity saved = new DesignModelEntity(tenant,
                workspaceKey, appKey, type, key,
                text(body, DesignFields.NAME, key),
                text(body, DesignFields.DESCRIPTION, null),
                refKey, text(body, DesignFields.CONTENT, null), version,
                Instant.now());
        previous.ifPresent(prev -> {
            saved.setStarred(prev.isStarred());
            saved.setLockedBy(prev.getLockedBy());
        });
        saved.setUpdatedBy(user);
        return modelView(models.save(saved), true);
    }

    /**
     * Đăng ký model vào app mặc định nếu chưa có (model lưu qua modeling
     * API không được thành mồ côi: Ctrl+K/Design home phải tìm thấy).
     * Idempotent: đã có thì không bump version registry.
     */
    @Transactional
    public void ensureModel(String tenantId, String type, String key,
                            String name, String user) {
        String tenant = tenant(tenantId);
        if (!ModelTypes.isKnown(type) || key == null || key.isBlank()) return;
        var existing = models
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, type, key);
        if (existing.isPresent()) {
            // Rename via the modeling API must reach Design home/Ctrl+K:
            // update the display name in place (workspace/app/starred
            // and registry version stay as the user arranged them).
            String display = name == null || name.isBlank() ? key : name;
            DesignModelEntity row = existing.get();
            if (!display.equals(row.getName())) {
                row.setName(display);
                row.setUpdatedBy(user);
                row.setUpdatedAt(Instant.now());
                models.save(row);
            }
            return;
        }
        Instant now = Instant.now();
        if (workspaces.findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(
                tenant, DesignDefaults.SEED_WORKSPACE_KEY).isEmpty()) {
            workspaces.save(new DesignWorkspaceEntity(tenant,
                    DesignDefaults.SEED_WORKSPACE_KEY,
                    DesignDefaults.SEED_WORKSPACE_NAME, null, 1, now));
        }
        if (apps.findFirstByTenantIdAndAppKeyOrderByVersionDesc(
                tenant, DesignDefaults.SEED_APP_KEY).isEmpty()) {
            apps.save(new DesignAppEntity(tenant,
                    DesignDefaults.SEED_WORKSPACE_KEY,
                    DesignDefaults.SEED_APP_KEY,
                    DesignDefaults.SEED_APP_NAME, null, 1, now));
        }
        DesignModelEntity saved = new DesignModelEntity(tenant,
                DesignDefaults.SEED_WORKSPACE_KEY,
                DesignDefaults.SEED_APP_KEY, type, key,
                name == null || name.isBlank() ? key : name,
                null, key, null, 1, now);
        saved.setUpdatedBy(user);
        models.save(saved);
    }

    /**
     * Tạo workspace/app đích của gói template nếu chưa có
     * (idempotent, không đổi tên bản đã có). App đã thuộc
     * workspace khác là xung đột tường minh: cài template không
     * được cướp app của workspace khác.
     */
    @Transactional
    public void ensureWorkspaceApp(String tenantId,
                                   String workspaceKey,
                                   String workspaceName,
                                   String appKey, String appName,
                                   String user) {
        String tenant = tenant(tenantId);
        Instant now = Instant.now();
        if (workspaces
                .findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(
                        tenant, workspaceKey)
                .isEmpty()) {
            workspaces.save(new DesignWorkspaceEntity(tenant,
                    workspaceKey,
                    workspaceName == null || workspaceName.isBlank()
                            ? workspaceKey : workspaceName,
                    null, 1, now));
        }
        var existingApp = apps
                .findFirstByTenantIdAndAppKeyOrderByVersionDesc(
                        tenant, appKey);
        if (existingApp.isPresent()) {
            if (!existingApp.get().getWorkspaceKey()
                    .equals(workspaceKey)) {
                throw new DesignException(ErrorCodes.CONFLICT, 409,
                        "App '" + appKey + "' đã thuộc workspace '"
                                + existingApp.get()
                                        .getWorkspaceKey()
                                + "'; không chuyển app khi cài "
                                + "template");
            }
            return;
        }
        apps.save(new DesignAppEntity(tenant, workspaceKey, appKey,
                appName == null || appName.isBlank() ? appKey
                        : appName,
                null, 1, now));
    }

    /**
     * Đăng ký model vào đúng workspace/app (idempotent): đã đúng
     * chỗ thì không ghi; đang ở app khác (vd app mẫu mặc định do
     * {@link #ensureModel} đăng ký khi deploy) thì chuyển tại chỗ
     * không bump version registry, giữ nguyên starred/lockedBy.
     * Workspace/app không tồn tại hoặc app không thuộc workspace
     * là lỗi tường minh, không đăng ký mồ côi.
     */
    @Transactional
    public void assignModelToApp(String tenantId, String type,
                                 String key, String workspaceKey,
                                 String appKey, String user) {
        String tenant = tenant(tenantId);
        if (!ModelTypes.isKnown(type) || key == null
                || key.isBlank()) {
            return;
        }
        getWorkspace(tenant, workspaceKey);
        Object appWorkspace = getApp(tenant, appKey)
                .get(DesignFields.WORKSPACE_KEY);
        if (!workspaceKey.equals(appWorkspace)) {
            throw new DesignException(ErrorCodes.CONFLICT, 409,
                    "App '" + appKey + "' không thuộc workspace '"
                            + workspaceKey + "'");
        }
        var existing = models
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, type, key);
        if (existing.isPresent()) {
            DesignModelEntity row = existing.get();
            if (!workspaceKey.equals(row.getWorkspaceKey())
                    || !appKey.equals(row.getAppKey())) {
                row.setWorkspaceKey(workspaceKey);
                row.setAppKey(appKey);
                row.setUpdatedBy(user);
                row.setUpdatedAt(Instant.now());
                models.save(row);
            }
            return;
        }
        DesignModelEntity saved = new DesignModelEntity(tenant,
                workspaceKey, appKey, type, key, key, null, key,
                null, 1, Instant.now());
        saved.setUpdatedBy(user);
        models.save(saved);
    }

    /**
     * Removes every registry version of a model whose owning definition
     * was deleted, so Design Home/Recent and Ctrl+K stop listing a ghost
     * (finding form-page-qa-runtime-2, style guide 7.2: the delete
     * response must match the effect everywhere).
     */
    @Transactional
    public void removeModel(String tenantId, String type, String key) {
        if (type == null || key == null || key.isBlank()) return;
        models.deleteByTenantIdAndModelTypeAndModelKey(
                tenant(tenantId), type, key);
    }

    /** Explorer star toggle on the latest version row. */
    @Transactional
    public Map<String, Object> setStarred(String tenantId, String type,
                                          String key, boolean starred) {
        DesignModelEntity row = latestModel(tenantId, type, key);
        row.setStarred(starred);
        return modelView(models.save(row), false,
                deployedVersions(tenant(tenantId), row));
    }

    /**
     * Explorer lock: locking a model another user holds is a 409;
     * only the holder (or admin/system) can unlock [own-decision].
     */
    @Transactional
    public Map<String, Object> setLocked(String tenantId, String type,
                                         String key, String user,
                                         boolean admin, boolean locked) {
        DesignModelEntity row = latestModel(tenantId, type, key);
        String holder = row.getLockedBy();
        if (locked) {
            if (holder != null && !holder.equals(user) && !admin) {
                throw new DesignException(ErrorCodes.CONFLICT, 409,
                        "Model " + key + " is locked by " + holder);
            }
            row.setLockedBy(user);
        } else {
            if (holder != null && !holder.equals(user) && !admin) {
                throw new DesignException(ErrorCodes.CONFLICT, 409,
                        "Model " + key + " is locked by " + holder);
            }
            row.setLockedBy(null);
        }
        return modelView(models.save(row), false,
                deployedVersions(tenant(tenantId), row));
    }

    private DesignModelEntity latestModel(String tenantId, String type,
                                          String key) {
        if (type != null && !type.isBlank()) {
            return models
                    .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                            tenant(tenantId), type, key)
                    .orElseThrow(() -> notFound("Model", key));
        }
        // No type: resolve like getModel instead of a misleading 404;
        // several types sharing the key is a clean 400.
        List<DesignModelEntity> rows = models
                .findByTenantIdAndModelKeyOrderByVersionDesc(
                        tenant(tenantId), key);
        if (rows.isEmpty()) {
            throw notFound("Model", key);
        }
        long types = rows.stream().map(DesignModelEntity::getModelType)
                .distinct().count();
        if (types > 1) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'type' is required: several model types share "
                    + "key '" + key + "'");
        }
        return rows.get(0);
    }

    /** Accent-insensitive fold for Vietnamese search (ho so = Hồ sơ). */
    static String fold(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase();
    }

    private void requireLength(String field, String value, int max) {
        if (value != null && value.length() > max) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field '" + field + "' must be at most " + max
                    + " characters (got " + value.length() + ")");
        }
    }

    /** type/key -> registryVersion in the app's latest package. */
    private Map<String, Integer> deployedVersions(
            String tenant, DesignModelEntity row) {
        Map<String, Integer> deployed = new LinkedHashMap<>();
        packages.findFirstByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, row.getWorkspaceKey(), row.getAppKey())
                .ifPresent(pkg -> {
                    try {
                        JsonNode manifest = objectMapper.readTree(
                                pkg.getManifestJson());
                        for (JsonNode entry : manifest.path("models")) {
                            if ("DEPLOYED".equals(
                                    entry.path("status").asText())
                                    || entry.hasNonNull(
                                            "registryVersion")) {
                                deployed.put(
                                        entry.path("type").asText() + "/"
                                                + entry.path("key")
                                                        .asText(),
                                        entry.path("registryVersion")
                                                .asInt());
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // Unreadable manifest: everything reads modified.
                    }
                });
        return deployed;
    }

    /** Inline XML/JSON that does not parse reads invalid [own]. */
    private boolean invalid(DesignModelEntity e) {
        String content = e.getContent();
        if (content == null || content.isBlank()) {
            return false;
        }
        String trimmed = content.trim();
        if (trimmed.startsWith("<")) {
            try {
                var factory = javax.xml.parsers.DocumentBuilderFactory
                        .newInstance();
                factory.setFeature(
                        "http://apache.org/xml/features/disallow-doctype-decl",
                        true);
                factory.newDocumentBuilder().parse(
                        new java.io.ByteArrayInputStream(content
                                .getBytes(StandardCharsets.UTF_8)));
                return false;
            } catch (Exception ex) {
                return true;
            }
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                objectMapper.readTree(content);
                return false;
            } catch (RuntimeException ex) {
                return true;
            }
        }
        return false;
    }

    // --- views ---

    private Map<String, Object> workspaceView(DesignWorkspaceEntity e) {
        Map<String, Object> view = baseView(e.getWorkspaceKey(), e.getName(), e.getDescription(),
                e.getVersion(), e.getTenantId(), e.getCreatedAt(), e.getUpdatedAt());
        return view;
    }

    private Map<String, Object> appView(DesignAppEntity e) {
        Map<String, Object> view = baseView(e.getAppKey(), e.getName(), e.getDescription(),
                e.getVersion(), e.getTenantId(), e.getCreatedAt(), e.getUpdatedAt());
        view.put(DesignFields.WORKSPACE_KEY, e.getWorkspaceKey());
        return view;
    }

    private Map<String, Object> modelView(DesignModelEntity e,
                                          boolean withContent) {
        return modelView(e, withContent,
                deployedVersions(e.getTenantId(), e));
    }

    private Map<String, Object> modelView(DesignModelEntity e,
                                          boolean withContent,
                                          Map<String, Integer> deployed) {
        Map<String, Object> view = baseView(e.getModelKey(), e.getName(), e.getDescription(),
                e.getVersion(), e.getTenantId(), e.getCreatedAt(), e.getUpdatedAt());
        view.put(DesignFields.TYPE, e.getModelType());
        view.put(DesignFields.WORKSPACE_KEY, e.getWorkspaceKey());
        view.put(DesignFields.APP_KEY, e.getAppKey());
        view.put(DesignFields.REF_KEY, e.getRefKey());
        view.put("starred", e.isStarred());
        view.put("lockedBy", e.getLockedBy());
        view.put("updatedBy", e.getUpdatedBy());
        Integer deployedVersion = deployed.get(
                e.getModelType() + "/" + e.getModelKey());
        view.put("deployedVersion", deployedVersion);
        boolean invalid = invalid(e);
        view.put("invalid", invalid);
        view.put("main", !invalid && (deployed.isEmpty()
                || deployedVersion != null));
        view.put("status", invalid ? "invalid"
                : deployedVersion != null
                        && deployedVersion >= e.getVersion()
                        ? "deployed" : "modified");
        if (withContent) {
            view.put(DesignFields.CONTENT, e.getContent());
        }
        return view;
    }

    private Map<String, Object> baseView(String key, String name, String description, int version,
                                         String tenantId, Instant createdAt, Instant updatedAt) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(DesignFields.KEY, key);
        view.put(DesignFields.NAME, name);
        view.put(DesignFields.DESCRIPTION, description);
        view.put(DesignFields.VERSION, version);
        view.put(DesignFields.TENANT_ID, tenantId);
        view.put(DesignFields.CREATED_AT, createdAt.toString());
        view.put(DesignFields.UPDATED_AT, updatedAt.toString());
        return view;
    }

    private <T> List<Map<String, Object>> latestPerKey(List<T> rows, Function<T, String> keyOf,
                                                       Function<T, Map<String, Object>> viewOf) {
        Map<String, T> latest = new LinkedHashMap<>();
        for (T row : rows) {
            latest.putIfAbsent(keyOf.apply(row), row);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        latest.values().forEach(row -> result.add(viewOf.apply(row)));
        return result;
    }

    // --- helpers ---

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }

    private String requireKey(JsonNode body) {
        String key = text(body, DesignFields.KEY, null);
        requireLength(DesignFields.KEY, key, MAX_KEY_LENGTH);
        if (key == null || !key.matches(DesignDefaults.KEY_PATTERN)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'key' is required and must match " + DesignDefaults.KEY_PATTERN);
        }
        return key;
    }

    private String text(JsonNode body, String field, String fallback) {
        if (body == null || !body.isObject()) {
            return fallback;
        }
        JsonNode node = body.get(field);
        return node == null || node.isNull() || !node.isString() || node.asString().isBlank()
                ? fallback : node.asString();
    }

    private DesignException notFound(String what, String key) {
        return new DesignException(ErrorCodes.NOT_FOUND, 404, what + " '" + key + "' not found");
    }

    // --- seed ---

    private void seedSamples() {
        String tenant = DesignDefaults.DEFAULT_TENANT;
        Instant now = Instant.now();
        // Idempotent per row: a database seeded before a model type existed
        // (e.g. event/channel) still gains the new seed models on restart.
        if (workspaces.findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(
                tenant, DesignDefaults.SEED_WORKSPACE_KEY).isEmpty()) {
            workspaces.save(new DesignWorkspaceEntity(tenant, DesignDefaults.SEED_WORKSPACE_KEY,
                    DesignDefaults.SEED_WORKSPACE_NAME, "Workspace mặc định chứa app mẫu", 1, now));
        }
        if (apps.findFirstByTenantIdAndAppKeyOrderByVersionDesc(
                tenant, DesignDefaults.SEED_APP_KEY).isEmpty()) {
            apps.save(new DesignAppEntity(tenant, DesignDefaults.SEED_WORKSPACE_KEY,
                    DesignDefaults.SEED_APP_KEY, DesignDefaults.SEED_APP_NAME,
                    "App mẫu: các model tham chiếu definition hiện có", 1, now));
        }
        seedModel(ModelTypes.FORM, "loanApplication", "Loan Application Form", null);
        seedModel(ModelTypes.FORM, "loanProcessOverview", "Loan Process Overview Form", null);
        seedModel(ModelTypes.FORM, "loanCaseOverview", "Loan Case Overview Form", null);
        seedModel(ModelTypes.PAGE, "slaDefinitionsPage", "SLA Definitions Page", null);
        seedModel(ModelTypes.PAGE, "operationsDashboard", "Operations Dashboard Page", null);
        seedModel(ModelTypes.PAGE, "loanCasePage", "Loan Case Page", null);
        seedModel(ModelTypes.SERVICE, "customerService", "Customer Service", null);
        seedModel(ModelTypes.DATA_DICTIONARY, "customerDictionary", "Customer Dictionary", null);
        seedModel(ModelTypes.DATA_OBJECT, "customer", "Customer Data Object", null);
        seedModel(ModelTypes.MASTER_DATA, "businessTypes", "Business Types", null);
        seedModel(ModelTypes.SLA, "loanApplicationSLA", "Loan Application SLA", null);
        seedModel(ModelTypes.BPMN, "customerOnboarding", "Customer Onboarding Process",
                resourceText("processes/customer-onboarding.bpmn20.xml"));
        seedModel(ModelTypes.CMMN, "customerCase", "Customer Case",
                resourceText("cmmn/customer-case.cmmn"));
        seedModel(ModelTypes.DMN, "riskDecision", "Risk Decision",
                resourceText("decisions/risk-decision.dmn.xml"));
        // Modeling module seeds the real editor definitions for these.
        seedModel(ModelTypes.BPMN, "loanApproval", "Loan Approval Process", null);
        seedModel(ModelTypes.DMN, "loanDecision", "Loan Decision", null);
        seedModel(ModelTypes.CMMN, "loanCase", "Loan Case", null);
        // Channel/Event seed definitions (eventregistry module seeds the
        // real definitions; the registry only references them by refKey).
        seedModel(ModelTypes.EVENT, "loanApproved", "Loan Approved Event", null);
        seedModel(ModelTypes.EVENT, "loanDisbursed", "Loan Disbursed Event", null);
        seedModel(ModelTypes.EVENT, "orderPlaced", "Order Placed Event", null);
        seedModel(ModelTypes.CHANNEL, "loanInternalInbound", "Loan Internal Inbound", null);
        seedModel(ModelTypes.CHANNEL, "loanInternalOutbound", "Loan Internal Outbound", null);
        seedModel(ModelTypes.CHANNEL, "orderWebhookInbound", "Order Webhook Inbound", null);
        // Model types đợt 1: registry references the owning-module
        // seeds (action/query definition tables, security/sequence
        // registries seed lazily per tenant).
        seedModel(ModelTypes.ACTION, "createLoanCaseAction",
                "Create Loan Case", null);
        seedModel(ModelTypes.ACTION, "cancelCaseAction",
                "Cancel Case", null);
        seedModel(ModelTypes.QUERY, "loanCaseQuery",
                "Loan Case Query", null);
        seedModel(ModelTypes.SECURITY, "defaultSecurityPolicy",
                "Default Security Policy", null);
        seedModel(ModelTypes.SEQUENCE, "caseSequence",
                "Case Sequence", null);
        // Model types đợt 2: registry references owning-module seeds.
        seedModel(ModelTypes.DASHBOARD_COMPONENT, "loanCasesByStatus",
                "Loan Cases by Status", null);
        seedModel(ModelTypes.NOTIFICATION, "loanTaskNotification",
                "Loan Task Notification", null);
        seedModel(ModelTypes.DECISION_SERVICE, "loanDecisionService",
                "Loan Decision Service", null);
        // Model types đợt 3: registry references owning-module seeds.
        seedModel(ModelTypes.USER, "defaultUser", "Default User", null);
        seedModel(ModelTypes.BUSINESS_API, "loanBusinessApi",
                "Loan Business API", null);
        seedModel(ModelTypes.TEST, "loanDecisionTest",
                "Loan Decision Test", null);
    }

    private void seedModel(String type, String key, String name, String content) {
        if (models.findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                DesignDefaults.DEFAULT_TENANT, type, key).isPresent()) {
            return;
        }
        models.save(new DesignModelEntity(DesignDefaults.DEFAULT_TENANT,
                DesignDefaults.SEED_WORKSPACE_KEY, DesignDefaults.SEED_APP_KEY, type, key, name,
                null, key, content, 1, Instant.now()));
    }

    private String resourceText(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
