package com.example.spike.workspaceapp.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.api.DesignApps;
import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigRepository;
import com.example.spike.page.api.PageDefinitions;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workspace App mounting configuration per Design app: read/save with
 * validation (url segment grammar + tenant-wide uniqueness, page url
 * uniqueness inside the app, mounted page must exist as a page model
 * or page definition in the tenant), the seed mounting for the sample
 * app, and snapshot/restore for app-package deploy/rollback.
 */
@Service
public class WorkspaceAppConfigService {

    private final WorkspaceAppConfigRepository configs;
    private final DesignApps apps;
    private final PageDefinitions pageDefinitions;
    private final WorkspaceAppConfigCodec codec;

    public WorkspaceAppConfigService(WorkspaceAppConfigRepository configs, DesignApps apps,
                                PageDefinitions pageDefinitions,
                                WorkspaceAppConfigCodec codec) {
        this.configs = configs;
        this.apps = apps;
        this.pageDefinitions = pageDefinitions;
        this.codec = codec;
        seedSample();
    }

    /** Config view for one app; an app without config reads as disabled. */
    public Map<String, Object> getConfig(String tenantId, String appKey) {
        String tenant = tenant(tenantId);
        DesignApps.AppRef app = requireApp(tenant, appKey);
        return configs.findByTenantIdAndAppKey(tenant, appKey)
                .map(config -> view(app, config))
                .orElseGet(() -> defaultView(app));
    }

    @Transactional
    public Map<String, Object> saveConfig(String tenantId, String appKey, JsonNode body) {
        String tenant = tenant(tenantId);
        DesignApps.AppRef app = requireApp(tenant, appKey);
        if (body == null || !body.isObject()) {
            throw invalid("Workspace App config body must be a JSON object");
        }
        boolean enabled = body.path(WorkspaceAppFields.ENABLED).asBoolean(false);
        String requestedUrl = codec.text(body, WorkspaceAppFields.URL_SEGMENT);
        final String urlSegment = requestedUrl == null ? slug(appKey) : requestedUrl;
        requireUrlSegment(urlSegment, "urlSegment");
        configs.findByTenantIdAndUrlSegment(tenant, urlSegment)
                .filter(other -> !other.getAppKey().equals(appKey))
                .ifPresent(other -> {
                    throw new WorkspaceAppException(ErrorCodes.URL_CONFLICT, 409,
                            "urlSegment '" + urlSegment + "' is already used by app '"
                                    + other.getAppKey() + "' in this tenant");
                });
        String icon = orDefault(codec.text(body, WorkspaceAppFields.ICON),
                WorkspaceAppDefaults.DEFAULT_ICON);
        String theme = orDefault(codec.text(body, WorkspaceAppFields.THEME),
                WorkspaceAppDefaults.DEFAULT_THEME);
        if (!WorkspaceAppDefaults.THEMES.contains(theme)) {
            throw invalid("theme must be one of " + WorkspaceAppDefaults.THEMES);
        }
        int order = body.path(WorkspaceAppFields.ORDER).asInt(WorkspaceAppDefaults.DEFAULT_ORDER);
        List<String> usersAccess = codec.strings(body.get(WorkspaceAppFields.USERS_ACCESS));
        List<String> groupsAccess = codec.strings(body.get(WorkspaceAppFields.GROUPS_ACCESS));
        List<WorkspaceAppPageMount> pages = parsePages(tenant, body.get(WorkspaceAppFields.PAGES));
        WorkspaceAppLayout layout = parseLayout(body.get(WorkspaceAppFields.LAYOUT));

        Instant now = Instant.now();
        WorkspaceAppConfigEntity config = configs.findByTenantIdAndAppKey(tenant, appKey)
                .map(existing -> {
                    existing.update(app.workspaceKey(), enabled, urlSegment, icon, theme,
                            order, codec.encodeStrings(usersAccess),
                            codec.encodeStrings(groupsAccess), codec.encodePages(pages),
                            codec.encodeLayout(layout), now);
                    return existing;
                })
                .orElseGet(() -> new WorkspaceAppConfigEntity(tenant, app.workspaceKey(), appKey,
                        enabled, urlSegment, icon, theme, order,
                        codec.encodeStrings(usersAccess), codec.encodeStrings(groupsAccess),
                        codec.encodePages(pages), codec.encodeLayout(layout),
                        1, now));
        return view(app, configs.save(config));
    }

    /** Current config as a package snapshot, or null when unconfigured. */
    public Map<String, Object> snapshot(String tenantId, String appKey) {
        String tenant = tenant(tenantId);
        return configs.findByTenantIdAndAppKey(tenant, appKey)
                .map(config -> apps.latestApp(tenant, appKey)
                        .map(app -> view(app, config))
                        .orElseGet(() -> view(null, config)))
                .orElse(null);
    }

    /**
     * Restores a package snapshot (null removes the mounting). Used by
     * app-package rollback; validation runs through {@link #saveConfig}
     * so a snapshot that no longer validates fails loudly.
     */
    @Transactional
    public void restoreSnapshot(String tenantId, String appKey, JsonNode snapshot) {
        String tenant = tenant(tenantId);
        if (snapshot == null || snapshot.isNull()) {
            configs.deleteByTenantIdAndAppKey(tenant, appKey);
            return;
        }
        saveConfig(tenant, appKey, snapshot);
    }

    /**
     * Gắn Trang mẫu của gói template vào app đích: chưa có cấu
     * hình thì tạo cấu hình bật với trang này; đã có thì chỉ thêm
     * trang còn thiếu, giữ nguyên enabled/url/access người dùng
     * đã cấu hình. Cài lại không nhân bản mount.
     */
    @Transactional
    public void ensurePageMount(String tenantId, String appKey,
                                String pageKey,
                                Map<String, String> labels) {
        String tenant = tenant(tenantId);
        DesignApps.AppRef app = requireApp(tenant, appKey);
        requirePageExists(tenant, pageKey);
        String labelVi = labels == null ? pageKey
                : orDefault(labels.get(WorkspaceAppFields.VI), pageKey);
        String labelEn = labels == null ? labelVi
                : orDefault(labels.get(WorkspaceAppFields.EN), labelVi);
        var existing = configs.findByTenantIdAndAppKey(tenant, appKey);
        Instant now = Instant.now();
        if (existing.isEmpty()) {
            String urlSegment = slug(appKey);
            requireUrlSegment(urlSegment, "urlSegment");
            configs.findByTenantIdAndUrlSegment(tenant, urlSegment)
                    .filter(other -> !other.getAppKey().equals(appKey))
                    .ifPresent(other -> {
                        throw new WorkspaceAppException(
                                ErrorCodes.URL_CONFLICT, 409,
                                "urlSegment '" + urlSegment
                                        + "' is already used by app '"
                                        + other.getAppKey()
                                        + "' in this tenant");
                    });
            configs.save(new WorkspaceAppConfigEntity(tenant,
                    app.workspaceKey(), appKey, true, urlSegment,
                    WorkspaceAppDefaults.DEFAULT_ICON,
                    WorkspaceAppDefaults.DEFAULT_THEME,
                    WorkspaceAppDefaults.DEFAULT_ORDER,
                    codec.encodeStrings(List.of()),
                    codec.encodeStrings(List.of()),
                    codec.encodePages(List.of(
                            new WorkspaceAppPageMount(pageKey,
                                    slug(pageKey), labelVi, labelEn,
                                    WorkspaceAppDefaults.ORDER_STEP,
                                    List.of()))),
                    codec.encodeLayout(WorkspaceAppLayout.DEFAULT),
                    1, now));
            return;
        }
        WorkspaceAppConfigEntity config = existing.get();
        List<WorkspaceAppPageMount> pages = new ArrayList<>(
                codec.decodePages(config.getPagesJson()));
        if (pages.stream().anyMatch(m -> m.pageKey().equals(pageKey))) {
            return;
        }
        String baseUrl = slug(pageKey);
        String urlSegment = baseUrl;
        int suffix = 2;
        while (true) {
            String candidate = urlSegment;
            if (pages.stream().noneMatch(
                    m -> m.urlSegment().equals(candidate))) {
                break;
            }
            urlSegment = baseUrl + "-" + suffix++;
        }
        int order = pages.stream().mapToInt(WorkspaceAppPageMount::order)
                .max().orElse(0) + WorkspaceAppDefaults.ORDER_STEP;
        pages.add(new WorkspaceAppPageMount(pageKey, urlSegment,
                labelVi, labelEn, order, List.of()));
        config.update(config.getWorkspaceKey(), config.isEnabled(),
                config.getUrlSegment(), config.getIcon(),
                config.getTheme(), config.getSortOrder(),
                config.getUsersAccessJson(),
                config.getGroupsAccessJson(),
                codec.encodePages(codec.sorted(pages)),
                config.getLayoutJson(), now);
        configs.save(config);
    }

    // --- validation / parsing ---

    private WorkspaceAppLayout parseLayout(JsonNode node) {
        if (node == null || node.isNull()) {
            return WorkspaceAppLayout.DEFAULT;
        }
        if (!node.isObject()) {
            throw invalid("layout must be an object");
        }
        java.util.Set<String> allowed = java.util.Set.of(
                WorkspaceAppFields.PRESET, WorkspaceAppFields.SIDEBAR_WIDTH,
                WorkspaceAppFields.DEFAULT_COLLAPSED,
                WorkspaceAppFields.SHOW_TITLE, WorkspaceAppFields.SHOW_SEARCH);
        for (var entry : node.properties()) {
            if (!allowed.contains(entry.getKey())) {
                throw invalid("layout has unknown field " + entry.getKey());
            }
        }
        String preset = codec.text(node, WorkspaceAppFields.PRESET);
        if (preset == null) {
            preset = WorkspaceAppLayout.DEFAULT.preset();
        }
        if (!WorkspaceAppLayout.PRESETS.contains(preset)) {
            throw invalid("layout.preset must be one of "
                    + WorkspaceAppLayout.PRESETS);
        }
        JsonNode widthNode = node.get(WorkspaceAppFields.SIDEBAR_WIDTH);
        int width = WorkspaceAppLayout.DEFAULT.sidebarWidth();
        if (widthNode != null && !widthNode.isNull()) {
            if (!widthNode.isIntegralNumber()
                    || widthNode.intValue()
                            < WorkspaceAppLayout.MIN_SIDEBAR_WIDTH
                    || widthNode.intValue()
                            > WorkspaceAppLayout.MAX_SIDEBAR_WIDTH) {
                throw invalid("layout.sidebarWidth must be between "
                        + WorkspaceAppLayout.MIN_SIDEBAR_WIDTH + " and "
                        + WorkspaceAppLayout.MAX_SIDEBAR_WIDTH);
            }
            width = widthNode.intValue();
        }
        return new WorkspaceAppLayout(preset, width,
                boolField(node, WorkspaceAppFields.DEFAULT_COLLAPSED, false),
                boolField(node, WorkspaceAppFields.SHOW_TITLE, true),
                boolField(node, WorkspaceAppFields.SHOW_SEARCH, false));
    }

    private boolean boolField(JsonNode node, String field,
                              boolean fallback) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isBoolean()) {
            throw invalid("layout." + field + " must be a boolean");
        }
        return value.asBoolean();
    }

    private List<WorkspaceAppPageMount> parsePages(String tenant, JsonNode node) {
        List<WorkspaceAppPageMount> pages = new ArrayList<>();
        if (node == null || node.isNull()) {
            return pages;
        }
        if (!node.isArray()) {
            throw invalid("pages must be an array");
        }
        Set<String> seenUrls = new HashSet<>();
        Set<String> seenPageKeys = new HashSet<>();
        int index = 0;
        for (JsonNode item : node) {
            index++;
            String pageKey = codec.text(item, WorkspaceAppFields.PAGE_KEY);
            if (pageKey == null) {
                throw invalid("pages[" + (index - 1) + "].pageKey is required");
            }
            if (!seenPageKeys.add(pageKey)) {
                throw invalid("Page '" + pageKey + "' is mounted twice in this app");
            }
            requirePageExists(tenant, pageKey);
            String urlSegment = codec.text(item, WorkspaceAppFields.URL_SEGMENT);
            if (urlSegment == null) {
                urlSegment = slug(pageKey);
            }
            requireUrlSegment(urlSegment, "pages urlSegment");
            if (!seenUrls.add(urlSegment)) {
                throw new WorkspaceAppException(ErrorCodes.URL_CONFLICT, 409,
                        "Page urlSegment '" + urlSegment + "' is used twice in this app");
            }
            JsonNode label = item.get(WorkspaceAppFields.LABEL);
            String labelVi = label != null && label.isObject()
                    ? codec.text(label, WorkspaceAppFields.VI)
                    : codec.text(item, WorkspaceAppFields.LABEL);
            String labelEn = label != null && label.isObject()
                    ? codec.text(label, WorkspaceAppFields.EN) : null;
            int order = item.path(WorkspaceAppFields.ORDER)
                    .asInt(index * WorkspaceAppDefaults.ORDER_STEP);
            pages.add(new WorkspaceAppPageMount(pageKey, urlSegment,
                    orDefault(labelVi, pageKey), orDefault(labelEn, orDefault(labelVi, pageKey)),
                    order, codec.strings(item.get(WorkspaceAppFields.ACCESS_PERMISSIONS))));
        }
        return codec.sorted(pages);
    }

    private void requirePageExists(String tenant, String pageKey) {
        boolean definition = pageDefinitions.exists(tenant, pageKey);
        boolean model = apps.modelExists(tenant, ModelTypes.PAGE,
                pageKey);
        if (!definition && !model) {
            throw invalid("Page '" + pageKey
                    + "' does not exist as a page model or page definition in this tenant");
        }
    }

    private void requireUrlSegment(String urlSegment, String field) {
        if (!urlSegment.matches(WorkspaceAppDefaults.URL_SEGMENT_PATTERN)) {
            throw invalid(field + " '" + urlSegment + "' must match "
                    + WorkspaceAppDefaults.URL_SEGMENT_PATTERN);
        }
    }

    private DesignApps.AppRef requireApp(String tenant,
                                         String appKey) {
        return apps.latestApp(tenant, appKey)
                .orElseThrow(() -> new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                        "App '" + appKey + "' not found"));
    }

    // --- views ---

    Map<String, Object> view(DesignApps.AppRef app, WorkspaceAppConfigEntity config) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.APP_KEY, config.getAppKey());
        view.put(WorkspaceAppFields.APP_NAME, app == null ? config.getAppKey() : app.name());
        view.put(WorkspaceAppFields.WORKSPACE_KEY, config.getWorkspaceKey());
        view.put(WorkspaceAppFields.TENANT_ID, config.getTenantId());
        view.put(WorkspaceAppFields.ENABLED, config.isEnabled());
        view.put(WorkspaceAppFields.URL_SEGMENT, config.getUrlSegment());
        view.put(WorkspaceAppFields.ICON, config.getIcon());
        view.put(WorkspaceAppFields.THEME, config.getTheme());
        view.put(WorkspaceAppFields.LAYOUT,
                codec.layoutView(codec.decodeLayout(config.getLayoutJson())));
        view.put(WorkspaceAppFields.ORDER, config.getSortOrder());
        view.put(WorkspaceAppFields.USERS_ACCESS, codec.decodeStrings(config.getUsersAccessJson()));
        view.put(WorkspaceAppFields.GROUPS_ACCESS, codec.decodeStrings(config.getGroupsAccessJson()));
        view.put(WorkspaceAppFields.PAGES, codec.decodePages(config.getPagesJson()).stream()
                .map(codec::pageView).toList());
        view.put(WorkspaceAppFields.VERSION, config.getVersion());
        view.put(WorkspaceAppFields.UPDATED_AT, config.getUpdatedAt().toString());
        return view;
    }

    private Map<String, Object> defaultView(DesignApps.AppRef app) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.APP_KEY, app.appKey());
        view.put(WorkspaceAppFields.APP_NAME, app.name());
        view.put(WorkspaceAppFields.WORKSPACE_KEY, app.workspaceKey());
        view.put(WorkspaceAppFields.TENANT_ID, app.tenantId());
        view.put(WorkspaceAppFields.ENABLED, false);
        view.put(WorkspaceAppFields.URL_SEGMENT, slug(app.appKey()));
        view.put(WorkspaceAppFields.ICON, WorkspaceAppDefaults.DEFAULT_ICON);
        view.put(WorkspaceAppFields.THEME, WorkspaceAppDefaults.DEFAULT_THEME);
        view.put(WorkspaceAppFields.LAYOUT,
                codec.layoutView(WorkspaceAppLayout.DEFAULT));
        view.put(WorkspaceAppFields.ORDER, WorkspaceAppDefaults.DEFAULT_ORDER);
        view.put(WorkspaceAppFields.USERS_ACCESS, List.of());
        view.put(WorkspaceAppFields.GROUPS_ACCESS, List.of());
        view.put(WorkspaceAppFields.PAGES, List.of());
        view.put(WorkspaceAppFields.VERSION, 0);
        view.put(WorkspaceAppFields.UPDATED_AT, null);
        return view;
    }

    // --- seed ---

    /** Idempotent seed mounting; never overwrites an existing config. */
    private void seedSample() {
        String tenant = WorkspaceAppDefaults.DEFAULT_TENANT;
        var existing = configs.findByTenantIdAndAppKey(
                tenant, WorkspaceAppDefaults.SEED_APP_KEY);
        if (existing.isPresent()) {
            relabelSeedDemoPage(existing.get());
            return;
        }
        List<WorkspaceAppPageMount> pages = List.of(
                new WorkspaceAppPageMount("operationsDashboard", "dashboard",
                        "Bảng điều khiển", "Dashboard", 10, List.of()),
                new WorkspaceAppPageMount("slaDefinitionsPage", "sla",
                        "SLA", "SLA", 20, List.of()),
                new WorkspaceAppPageMount("loanCasePage", "loan-case",
                        "Case khoản vay", "Loan case", 30, List.of()),
                new WorkspaceAppPageMount("validationEventDemoPage", "validation-event",
                        "Kiểm tra & sự kiện", "Validation demo", 40, List.of()));
        configs.save(new WorkspaceAppConfigEntity(tenant, WorkspaceAppDefaults.SEED_WORKSPACE_KEY,
                WorkspaceAppDefaults.SEED_APP_KEY, true, WorkspaceAppDefaults.SEED_URL_SEGMENT,
                WorkspaceAppDefaults.SEED_ICON, WorkspaceAppDefaults.DEFAULT_THEME,
                WorkspaceAppDefaults.SEED_ORDER, codec.encodeStrings(List.of()),
                codec.encodeStrings(List.of()), codec.encodePages(pages),
                codec.encodeLayout(WorkspaceAppLayout.DEFAULT),
                1, Instant.now()));
    }

    /**
     * One-time seed relabel (finding form-page-qa-ui-5): databases seeded
     * before the VI menu label was fixed still carry the exact old seed
     * label; only that exact seed value is replaced, user edits stay.
     */
    private void relabelSeedDemoPage(WorkspaceAppConfigEntity config) {
        List<WorkspaceAppPageMount> pages = codec.decodePages(config.getPagesJson());
        boolean changed = false;
        List<WorkspaceAppPageMount> relabelled = new ArrayList<>();
        for (WorkspaceAppPageMount mount : pages) {
            if ("validationEventDemoPage".equals(mount.pageKey())
                    && "Demo validation".equals(mount.labelVi())) {
                relabelled.add(new WorkspaceAppPageMount(mount.pageKey(),
                        mount.urlSegment(), "Kiểm tra & sự kiện",
                        mount.labelEn(), mount.order(),
                        mount.accessPermissions()));
                changed = true;
            } else {
                relabelled.add(mount);
            }
        }
        if (changed) {
            config.update(config.getWorkspaceKey(), config.isEnabled(),
                    config.getUrlSegment(), config.getIcon(), config.getTheme(),
                    config.getSortOrder(), config.getUsersAccessJson(),
                    config.getGroupsAccessJson(),
                    codec.encodePages(relabelled), config.getLayoutJson(),
                    Instant.now());
            configs.save(config);
        }
    }

    // --- helpers ---

    static String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? WorkspaceAppDefaults.DEFAULT_TENANT : tenantId;
    }

    /** camelCase key -> kebab-case url segment suggestion. */
    static String slug(String key) {
        String slug = key.replaceAll("([a-z0-9])([A-Z])", "$1-$2")
                .toLowerCase().replaceAll("[^a-z0-9-]", "-")
                .replaceAll("-+", "-").replaceAll("^-|-$", "");
        return slug.isEmpty() ? "app" : slug;
    }

    private String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private WorkspaceAppException invalid(String message) {
        return new WorkspaceAppException(ErrorCodes.INVALID, 400, message);
    }
}
