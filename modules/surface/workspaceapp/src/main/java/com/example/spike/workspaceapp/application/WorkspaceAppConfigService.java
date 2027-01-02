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
import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigRepository;
import com.example.spike.page.api.PageDefinitions;
import tools.jackson.databind.JsonNode;
import org.springframework.dao.DataIntegrityViolationException;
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
    private WorkspaceAppPermissionSync permissionSync =
            new WorkspaceAppPermissionSync();

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setPermissionSync(WorkspaceAppPermissionSync permissionSync) {
        this.permissionSync = permissionSync;
    }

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

    /**
     * R109 logo backend: validate data URI nhu validator shell
     * (png/jpeg/gif, <=700k, base64 giai duoc), luu cot rieng V84,
     * tra logoUrl runtime. Config chua ton tai -> 404 (luu shell
     * truoc); FE fallback data URI inline co nhan khi loi.
     */
    @Transactional
    public Map<String, Object> storeLogo(String tenantId, String appKey,
                                         String dataUri) {
        String tenant = tenant(tenantId);
        requireApp(tenant, appKey);
        String contentType = logoContentType(dataUri);
        var config = configs.findByTenantIdAndAppKeyForUpdate(
                        tenant, appKey)
                .orElseThrow(() -> new WorkspaceAppException(
                        ErrorCodes.NOT_FOUND, 404,
                        "WorkspaceApp config for '" + appKey
                                + "' not found; save the shell first"));
        config.updateLogo(dataUri, contentType, Instant.now());
        configs.saveAndFlush(config);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(WorkspaceAppFields.LOGO_URL,
                "/api/workspace-apps/" + config.getUrlSegment()
                        + "/logo");
        result.put(WorkspaceAppFields.VERSION, config.getVersion());
        return result;
    }

    static String logoContentType(String dataUri) {
        if (dataUri == null || dataUri.length() > 700_000) {
            throw new WorkspaceAppException(ErrorCodes.INVALID, 400,
                    "logo dataUri must be at most 700000 chars");
        }
        String contentType;
        String prefix;
        if (dataUri.startsWith("data:image/png;base64,")) {
            contentType = "image/png";
            prefix = "data:image/png;base64,";
        } else if (dataUri.startsWith("data:image/jpeg;base64,")) {
            contentType = "image/jpeg";
            prefix = "data:image/jpeg;base64,";
        } else if (dataUri.startsWith("data:image/gif;base64,")) {
            contentType = "image/gif";
            prefix = "data:image/gif;base64,";
        } else {
            throw new WorkspaceAppException(ErrorCodes.INVALID, 400,
                    "logo dataUri must be png/jpeg/gif data URI");
        }
        try {
            byte[] bytes = java.util.Base64.getDecoder()
                    .decode(dataUri.substring(prefix.length()));
            if (bytes.length == 0) {
                throw new IllegalArgumentException("empty");
            }
        } catch (IllegalArgumentException e) {
            throw new WorkspaceAppException(ErrorCodes.INVALID, 400,
                    "logo dataUri is not valid base64");
        }
        return contentType;
    }

    public Map<String, Object> saveConfig(String tenantId, String appKey, JsonNode body) {
        return saveConfig(tenantId, appKey, body, null, Set.of());
    }

    /**
     * Lưu cấu hình kèm actor: đồng bộ Permissions (RBAC managed +
     * rowAccess) chạy trong cùng transaction; rowAccess cần actor
     * quản trị dữ liệu, thiếu quyền thì toàn bộ lần lưu thất bại.
     */
    @Transactional
    public Map<String, Object> saveConfig(String tenantId, String appKey,
                                          JsonNode body, String actorUser,
                                          Set<String> actorGroups) {
        String tenant = tenant(tenantId);
        DesignApps.AppRef app = requireApp(tenant, appKey);
        if (body == null || !body.isObject()) {
            throw invalid("Workspace App config body must be a JSON object");
        }
        // Khoá hàng trước mọi đọc/ghi khác của cấu hình này: kiểm
        // expectedVersion dưới khoá rồi cập nhật cùng hàng trong cùng
        // transaction là nguyên tử; lần lưu đồng thời chờ khoá, thấy
        // version mới và nhận 409 thay vì ghi đè im lặng.
        WorkspaceAppConfigEntity existing = configs
                .findByTenantIdAndAppKeyForUpdate(tenant, appKey)
                .orElse(null);
        int currentVersion = existing == null ? 0 : existing.getVersion();
        WorkspaceAppValidator.requireExpectedVersion(body, currentVersion);
        boolean enabled = WorkspaceAppValidator.boolField(body,
                WorkspaceAppFields.ENABLED, false, "config");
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
        WorkspaceAppValidator.requireIcon(icon, "icon");
        String theme = orDefault(codec.text(body, WorkspaceAppFields.THEME),
                WorkspaceAppDefaults.DEFAULT_THEME);
        if (!WorkspaceAppDefaults.THEMES.contains(theme)) {
            throw invalid("theme must be one of " + WorkspaceAppDefaults.THEMES);
        }
        JsonNode orderNode = body.get(WorkspaceAppFields.ORDER);
        if (orderNode != null && !orderNode.isNull()
                && !orderNode.isIntegralNumber()) {
            throw invalid("order must be an integer");
        }
        int order = body.path(WorkspaceAppFields.ORDER).asInt(WorkspaceAppDefaults.DEFAULT_ORDER);
        List<String> usersAccess = codec.strings(
                body.get(WorkspaceAppFields.USERS_ACCESS),
                WorkspaceAppFields.USERS_ACCESS);
        List<String> groupsAccess = codec.strings(
                body.get(WorkspaceAppFields.GROUPS_ACCESS),
                WorkspaceAppFields.GROUPS_ACCESS);
        // appAccess là nguồn sự thật khi có mặt; vắng mặt thì suy từ
        // legacy. Legacy ghi xuống luôn suy ra từ chủ thể user/group
        // để rollback bản cũ giữ quyền đã khai.
        WorkspaceAppAccess appAccess = WorkspaceAppAccessValidator
                .parse(body.get(WorkspaceAppFields.APP_ACCESS),
                        WorkspaceAppFields.APP_ACCESS,
                        new WorkspaceAppAccessValidator.Context(
                                tenant, appKey, null));
        if (appAccess == null) {
            appAccess = WorkspaceAppAccessValidator.fromLegacyApp(
                    usersAccess, groupsAccess);
        }
        usersAccess = appAccess.legacyUsers();
        groupsAccess = appAccess.legacyGroups();
        // pages gửi kèm mang access/rowAccess từng page; khi có shell,
        // access đó phủ lên projection để không mất quyền đã khai.
        List<WorkspaceAppPageMount> submittedPages = parsePages(tenant,
                appKey, body.get(WorkspaceAppFields.PAGES));
        WorkspaceAppLayout layout = WorkspaceAppValidator.parseLayout(
                body.get(WorkspaceAppFields.LAYOUT),
                rawPageUrlSegments(body.get(WorkspaceAppFields.PAGES)));
        // Designer lưu shell không được làm mất placeholder/persona/
        // hash của gói đã cài khi body không gửi kèm chúng.
        if (existing != null && layout.placeholders().isEmpty()) {
            WorkspaceAppLayout stored = codec.decodeLayout(
                    existing.getLayoutJson());
            if (!stored.placeholders().isEmpty()
                    || stored.templateHash() != null) {
                layout = layout.withTemplate(layout.shell(),
                        stored.placeholders(), stored.personas(),
                        stored.templateHash(),
                        layout.landingPageUrl());
            }
        }
        List<WorkspaceAppPageMount> pages;
        if (layout.shell() != null) {
            // Dual-write: shell là nguồn sự thật, pages[] là
            // projection item page để runtime/client cũ tương thích;
            // pages gửi kèm bị bỏ qua, đích page vẫn phải tồn tại.
            pages = codec.projectPages(layout.shell()).stream()
                    .map(mount -> submittedPages.stream()
                            .filter(sent -> sent.pageKey()
                                    .equals(mount.pageKey()))
                            .findFirst()
                            .map(sent -> new WorkspaceAppPageMount(
                                    mount.pageKey(), mount.urlSegment(),
                                    mount.labelVi(), mount.labelEn(),
                                    mount.order(),
                                    sent.access().legacyGroups(),
                                    mount.icon(), mount.menuGroupVi(),
                                    mount.menuGroupEn(), mount.hidden(),
                                    sent.access()))
                            .orElse(mount))
                    .toList();
            // Mount Trang mẫu đích của placeholder không nằm trong
            // projection shell: giữ mount đã gửi/đã lưu cho chúng.
            if (!layout.placeholders().isEmpty()) {
                Set<String> placeholderPages = new HashSet<>();
                WorkspaceAppLayout effectiveLayout = layout;
                for (WorkspaceAppLayout.Placeholder placeholder
                        : effectiveLayout.placeholders()) {
                    if (placeholder.fallbackPageKey() != null) {
                        placeholderPages.add(
                                placeholder.fallbackPageKey());
                    }
                    placeholder.bindings().forEach(binding ->
                            placeholderPages.add(binding.pageKey()));
                }
                List<WorkspaceAppPageMount> merged =
                        new ArrayList<>(pages);
                Set<String> present = new HashSet<>();
                merged.forEach(mount -> present.add(mount.pageKey()));
                List<WorkspaceAppPageMount> candidates =
                        new ArrayList<>(submittedPages);
                if (existing != null) {
                    candidates.addAll(codec.decodePages(
                            existing.getPagesJson()));
                }
                for (WorkspaceAppPageMount candidate : candidates) {
                    if (placeholderPages.contains(candidate.pageKey())
                            && present.add(candidate.pageKey())) {
                        merged.add(candidate);
                    }
                }
                pages = codec.sorted(merged);
            }
            for (WorkspaceAppPageMount mount : pages) {
                requirePageExists(tenant, mount.pageKey());
            }
        } else {
            pages = submittedPages;
            // Landing kiểm lại trên pages đã parse thật (segment mặc
            // định theo slug đã được rawPageUrlSegments tính trước).
            String landingUrl = layout.landingPageUrl();
            if (landingUrl != null && pages.stream()
                    .noneMatch(m -> m.urlSegment()
                            .equals(landingUrl))) {
                throw invalid("layout.landingPageUrl '"
                        + layout.landingPageUrl()
                        + "' must be the urlSegment of a mounted page");
            }
        }

        WorkspaceAppAccess oldAccess = existing == null
                ? WorkspaceAppAccess.INHERIT
                : codec.decodeAccess(existing.getAccessJson(),
                        codec.decodeStrings(
                                existing.getUsersAccessJson()),
                        codec.decodeStrings(
                                existing.getGroupsAccessJson()),
                        tenant, appKey);
        List<WorkspaceAppPageMount> oldPages = existing == null
                ? List.of() : codec.decodePages(existing.getPagesJson());
        // Đồng bộ trước khi ghi cấu hình, cùng transaction: đồng bộ
        // lỗi thì rollback toàn bộ, không lưu cấu hình chưa đồng bộ.
        permissionSync.sync(tenant, appKey, actorUser, actorGroups,
                oldAccess, oldPages, appAccess, pages);
        Instant now = Instant.now();
        WorkspaceAppConfigEntity config = existing;
        if (config != null) {
            config.update(app.workspaceKey(), enabled, urlSegment, icon,
                    theme, order, codec.encodeStrings(usersAccess),
                    codec.encodeStrings(groupsAccess),
                    codec.encodePages(pages), codec.encodeLayout(layout),
                    codec.encodeAccess(appAccess), now);
        } else {
            config = new WorkspaceAppConfigEntity(tenant,
                    app.workspaceKey(), appKey, enabled, urlSegment, icon,
                    theme, order, codec.encodeStrings(usersAccess),
                    codec.encodeStrings(groupsAccess),
                    codec.encodePages(pages), codec.encodeLayout(layout),
                    codec.encodeAccess(appAccess), 1, now);
        }
        try {
            // Flush trong transaction để đua tạo mới (chưa có hàng để
            // khoá) lộ unique constraint tại đây thành 409 rõ ràng.
            return view(app, configs.saveAndFlush(config));
        } catch (DataIntegrityViolationException race) {
            // Chi che thanh xung dot khi dung la trung url/version:
            // loi du lieu khac (vd cot qua ngan) phai lo ro la 500,
            // khong gia danh 409 trung URL lam sai huong xu ly.
            boolean versioned = body.hasNonNull(
                    WorkspaceAppFields.EXPECTED_VERSION);
            String cause = String.valueOf(race.getMostSpecificCause()
                    .getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (cause.contains("url_segment")) {
                throw new WorkspaceAppException(ErrorCodes.URL_CONFLICT,
                        409, "urlSegment '" + urlSegment
                                + "' is already used in this tenant");
            }
            if (versioned && cause.contains("version")) {
                throw new WorkspaceAppException(
                        ErrorCodes.VERSION_CONFLICT, 409,
                        "Workspace App config changed; reload "
                                + "before saving");
            }
            throw new WorkspaceAppException("WORKSPACE_APP_SAVE_FAILED",
                    500, "Workspace App config could not be saved");
        }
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
            // Gỡ mounting cũng gỡ managed assignment/grant của app;
            // rowAccess cũ cần actor quản trị dữ liệu nên đường
            // rollback không actor sẽ lỗi rõ thay vì để grant mồ côi.
            configs.findByTenantIdAndAppKeyForUpdate(tenant, appKey)
                    .ifPresent(existing -> permissionSync.sync(
                            tenant, appKey, null, Set.of(),
                            codec.decodeAccess(existing.getAccessJson(),
                                    codec.decodeStrings(existing
                                            .getUsersAccessJson()),
                                    codec.decodeStrings(existing
                                            .getGroupsAccessJson()),
                                    tenant, appKey),
                            codec.decodePages(existing.getPagesJson()),
                            WorkspaceAppAccess.INHERIT, List.of()));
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
        var existing = configs.findByTenantIdAndAppKeyForUpdate(
                tenant, appKey);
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
            try {
                configs.saveAndFlush(new WorkspaceAppConfigEntity(tenant,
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
            } catch (DataIntegrityViolationException race) {
                // Đua tạo cấu hình: transaction này đã hỏng sau flush,
                // báo 409 rõ để lần cài lại (idempotent) gắn tiếp trên
                // hàng đội khác vừa tạo, không ghi đè trong tx hỏng.
                throw new WorkspaceAppException(
                        ErrorCodes.URL_CONFLICT, 409,
                        "Workspace App config for '" + appKey
                                + "' was just created concurrently; retry");
            }
            return;
        }
        mountOnExisting(existing.get(), pageKey, labelVi, labelEn, now);
    }

    /** Gắn thêm trang còn thiếu vào cấu hình đã có (hàng đã khoá). */
    private void mountOnExisting(WorkspaceAppConfigEntity config,
                                 String pageKey, String labelVi,
                                 String labelEn, Instant now) {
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
            if (!WorkspaceAppDefaults.RESERVED_SEGMENTS.contains(candidate)
                    && pages.stream().noneMatch(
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
                layoutJsonWithMountedPage(config.getLayoutJson(),
                        pageKey, urlSegment, labelVi, labelEn), now);
        configs.saveAndFlush(config);
    }


    // ---- Marketplace: vỏ ứng dụng của gói template ----

    private static final String TEMPLATE_NODE_PREFIX = "tpl-";

    /** Hash nội dung vỏ gói (appShell + personas) như sổ hạng mục. */
    public static String templateContentHash(String appShellJson,
                                             String personasJson) {
        tools.jackson.databind.ObjectMapper mapper =
                new tools.jackson.databind.ObjectMapper();
        var node = mapper.createObjectNode();
        node.set("appShell", mapper.readTree(appShellJson));
        node.set("personas", mapper.readTree(personasJson));
        return com.example.spike.recordstore.api.TemplateContentHash
                .of(node);
    }

    public String templateAppState(String tenantId, String appKey,
                                   String appShellJson,
                                   String personasJson) {
        String tenant = tenant(tenantId);
        var existing = configs.findByTenantIdAndAppKey(tenant, appKey);
        if (existing.isEmpty()) {
            return "CREATE";
        }
        WorkspaceAppLayout layout = codec.decodeLayout(
                existing.get().getLayoutJson());
        if (layout.templateHash() == null) {
            return "CREATE";
        }
        return layout.templateHash().equals(templateContentHash(
                appShellJson, personasJson))
                ? "ALREADY_INSTALLED" : "CONFLICT";
    }

    public String templateAppHash(String tenantId, String appKey) {
        String tenant = tenant(tenantId);
        return configs.findByTenantIdAndAppKey(tenant, appKey)
                .map(config -> codec.decodeLayout(
                        config.getLayoutJson()).templateHash())
                .orElse(null);
    }

    /**
     * Hợp nhất vỏ ứng dụng của gói: menu/menu con (lá trỏ Trang mẫu
     * chi tiết hoặc placeholder), placeholder binding, persona,
     * access. Node của gói mang id tiền tố {@code tpl-}; node người
     * dùng tự thêm được giữ nguyên khi nâng cấp. Access gói là
     * restricted theo group/persona: hợp nhất chủ thể, không mở
     * inherit khi gói khai restricted.
     */
    @Transactional
    public String applyTemplateApp(String tenantId, String actor,
                                   String workspaceKey, String appKey,
                                   String appShellJson,
                                   String personasJson,
                                   boolean upgrade) {
        String tenant = tenant(tenantId);
        DesignApps.AppRef app = requireApp(tenant, appKey);
        String state = templateAppState(tenant, appKey, appShellJson,
                personasJson);
        if ("CONFLICT".equals(state) && !upgrade) {
            return state;
        }
        tools.jackson.databind.ObjectMapper mapper =
                new tools.jackson.databind.ObjectMapper();
        JsonNode shellNode = mapper.readTree(appShellJson);
        List<WorkspaceAppLayout.Persona> personas =
                codec.decodePersonas(mapper.readTree(personasJson));
        List<WorkspaceAppLayout.Placeholder> placeholders =
                codec.decodePlaceholders(shellNode.get("placeholders"));
        List<WorkspaceAppShell.NavNode> templateNav = new ArrayList<>();
        for (JsonNode node : shellNode.path("menu")) {
            templateNav.add(templateNavNode(node, personas));
        }
        String hash = templateContentHash(appShellJson, personasJson);
        var existing = configs.findByTenantIdAndAppKeyForUpdate(tenant,
                appKey);
        Instant now = Instant.now();
        WorkspaceAppConfigEntity config;
        List<WorkspaceAppPageMount> pages;
        WorkspaceAppLayout layout;
        WorkspaceAppAccess access;
        if (existing.isEmpty()) {
            String urlSegment = slug(appKey);
            requireUrlSegment(urlSegment, "urlSegment");
            pages = templatePageMounts(shellNode, placeholders,
                    List.of());
            layout = WorkspaceAppLayout.DEFAULT.withTemplate(
                    new WorkspaceAppShell(WorkspaceAppShell.VERSION,
                            List.of(), templateNav),
                    placeholders, personas, hash,
                    landingSegment(shellNode, pages));
            access = templateAccess(shellNode, personas,
                    WorkspaceAppAccess.INHERIT);
            config = new WorkspaceAppConfigEntity(tenant,
                    workspaceKey, appKey, true, urlSegment,
                    WorkspaceAppDefaults.DEFAULT_ICON,
                    WorkspaceAppDefaults.DEFAULT_THEME,
                    WorkspaceAppDefaults.DEFAULT_ORDER,
                    codec.encodeStrings(access.legacyUsers()),
                    codec.encodeStrings(access.legacyGroups()),
                    codec.encodePages(pages),
                    codec.encodeLayout(layout),
                    codec.encodeAccess(access), 1, now);
            configs.saveAndFlush(config);
            return "CREATE";
        }
        config = existing.get();
        WorkspaceAppLayout current = codec.decodeLayout(
                config.getLayoutJson());
        List<WorkspaceAppShell.NavNode> mergedNav = new ArrayList<>(
                templateNav);
        if (current.shell() != null) {
            for (WorkspaceAppShell.NavNode node
                    : current.shell().navigation()) {
                if (!node.id().startsWith(TEMPLATE_NODE_PREFIX)) {
                    mergedNav.add(node);
                }
            }
        }
        WorkspaceAppShell shell = new WorkspaceAppShell(
                WorkspaceAppShell.VERSION,
                current.shell() == null ? List.of()
                        : current.shell().header(),
                mergedNav,
                current.shell() == null
                        ? WorkspaceAppShell.NAVIGATION_MENU
                        : current.shell().navigationMode(),
                current.shell() == null
                        ? WorkspaceAppShell.Appearance.DEFAULT
                        : current.shell().appearance());
        pages = templatePageMounts(shellNode, placeholders,
                codec.decodePages(config.getPagesJson()));
        layout = current.withTemplate(shell, placeholders, personas,
                hash, landingSegment(shellNode, pages));
        WorkspaceAppAccess oldAccess = codec.decodeAccess(
                config.getAccessJson(),
                codec.decodeStrings(config.getUsersAccessJson()),
                codec.decodeStrings(config.getGroupsAccessJson()),
                tenant, appKey);
        access = templateAccess(shellNode, personas, oldAccess);
        permissionSync.sync(tenant, appKey, actor, Set.of("admin"),
                oldAccess, codec.decodePages(config.getPagesJson()),
                access, pages);
        config.update(workspaceKey, true, config.getUrlSegment(),
                config.getIcon(), config.getTheme(),
                config.getSortOrder(),
                codec.encodeStrings(access.legacyUsers()),
                codec.encodeStrings(access.legacyGroups()),
                codec.encodePages(pages), codec.encodeLayout(layout),
                codec.encodeAccess(access), now);
        configs.saveAndFlush(config);
        return "ALREADY_INSTALLED".equals(state) ? state : "CREATE";
    }

    private WorkspaceAppShell.NavNode templateNavNode(
            JsonNode node,
            List<WorkspaceAppLayout.Persona> personas) {
        String id = TEMPLATE_NODE_PREFIX
                + node.path("id").asText("node");
        String type = node.path("type").asText("item");
        JsonNode labels = node.path("labels");
        if (labels.isMissingNode()) {
            labels = node.path("label");
        }
        WorkspaceAppShell.Label label = new WorkspaceAppShell.Label(
                codec.text(labels, WorkspaceAppFields.VI),
                codec.text(labels, WorkspaceAppFields.EN));
        List<String> accessGroups = new ArrayList<>(
                codec.strings(node.get("accessGroups"),
                        "accessGroups"));
        accessGroups.addAll(codec.strings(node.get("groups"),
                "groups"));
        for (JsonNode personaKey : node.path("personas")) {
            personas.stream()
                    .filter(persona -> persona.key()
                            .equals(personaKey.asText()))
                    .forEach(persona -> persona.groups().stream()
                            .filter(group -> !accessGroups
                                    .contains(group))
                            .forEach(accessGroups::add));
        }
        List<WorkspaceAppShell.NavNode> children = new ArrayList<>();
        for (JsonNode child : node.path("children")) {
            children.add(templateNavNode(child, personas));
        }
        String pageKey = codec.text(node, "pageKey");
        String placeholderKey = codec.text(node, "placeholderKey");
        String targetKind = null;
        String targetKey = null;
        String path = null;
        if ("item".equals(type)) {
            if (placeholderKey != null) {
                targetKind = "placeholder";
                targetKey = placeholderKey;
                path = slug(placeholderKey);
            } else {
                targetKind = "page";
                targetKey = pageKey;
                path = slug(pageKey);
            }
        }
        return new WorkspaceAppShell.NavNode(id, type, label,
                codec.text(node, "icon"), path, targetKind, targetKey,
                WorkspaceAppShell.BADGE_NONE, accessGroups, List.of(),
                node.path("hidden").asBoolean(false), children);
    }

    /** Mount mọi Trang mẫu menu/placeholder trỏ tới, giữ mount cũ. */
    private List<WorkspaceAppPageMount> templatePageMounts(
            JsonNode shellNode,
            List<WorkspaceAppLayout.Placeholder> placeholders,
            List<WorkspaceAppPageMount> existing) {
        Map<String, WorkspaceAppPageMount> byKey =
                new LinkedHashMap<>();
        existing.forEach(mount -> byKey.put(mount.pageKey(), mount));
        Set<String> wanted = new java.util.LinkedHashSet<>();
        collectMenuPages(shellNode.path("menu"), wanted);
        for (WorkspaceAppLayout.Placeholder placeholder
                : placeholders) {
            if (placeholder.fallbackPageKey() != null) {
                wanted.add(placeholder.fallbackPageKey());
            }
            placeholder.bindings().forEach(binding -> wanted.add(
                    binding.pageKey()));
        }
        int order = byKey.values().stream()
                .mapToInt(WorkspaceAppPageMount::order).max()
                .orElse(0);
        for (String pageKey : wanted) {
            if (pageKey == null || byKey.containsKey(pageKey)) {
                continue;
            }
            order += WorkspaceAppDefaults.ORDER_STEP;
            byKey.put(pageKey, new WorkspaceAppPageMount(pageKey,
                    slug(pageKey), pageKey, pageKey, order, List.of(),
                    WorkspaceAppPageMount.DEFAULT_ICON, null, null,
                    true, null));
        }
        return codec.sorted(new ArrayList<>(byKey.values()));
    }

    private void collectMenuPages(JsonNode nodes, Set<String> wanted) {
        for (JsonNode node : nodes) {
            String pageKey = codec.text(node, "pageKey");
            if (pageKey != null) {
                wanted.add(pageKey);
            }
            collectMenuPages(node.path("children"), wanted);
        }
    }

    private String landingSegment(JsonNode shellNode,
                                  List<WorkspaceAppPageMount> pages) {
        String landing = codec.text(shellNode, "landingPageKey");
        if (landing == null) {
            return null;
        }
        return pages.stream()
                .filter(mount -> mount.pageKey().equals(landing))
                .map(WorkspaceAppPageMount::urlSegment)
                .findFirst().orElse(slug(landing));
    }

    private WorkspaceAppAccess templateAccess(
            JsonNode shellNode,
            List<WorkspaceAppLayout.Persona> personas,
            WorkspaceAppAccess existing) {
        JsonNode accessNode = shellNode.path("access");
        String mode = codec.text(accessNode, "mode");
        if (!WorkspaceAppAccess.MODE_RESTRICTED.equals(mode)) {
            return existing;
        }
        List<WorkspaceAppAccess.Subject> subjects = new ArrayList<>(
                existing.subjects());
        Set<String> groups = new java.util.LinkedHashSet<>(
                codec.strings(accessNode.get("groups"), "groups"));
        for (JsonNode personaKey : accessNode.path("personas")) {
            personas.stream()
                    .filter(persona -> persona.key()
                            .equals(personaKey.asText()))
                    .forEach(persona -> groups.addAll(
                            persona.groups()));
        }
        for (String group : groups) {
            WorkspaceAppAccess.Subject subject =
                    new WorkspaceAppAccess.Subject(
                            WorkspaceAppAccess.SUBJECT_GROUP, group);
            if (!subjects.contains(subject)) {
                subjects.add(subject);
            }
        }
        return new WorkspaceAppAccess(
                WorkspaceAppAccess.MODE_RESTRICTED, subjects,
                existing.scopes(), existing.rowAccess());
    }

    /**
     * Segment page thô từ body (kể cả slug mặc định) chỉ để kiểm
     * landing khi chưa parse pages; parsePages vẫn là cổng thật.
     */
    private java.util.Set<String> rawPageUrlSegments(JsonNode node) {
        java.util.Set<String> segments = new HashSet<>();
        if (node == null || !node.isArray()) {
            return segments;
        }
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String urlSegment = codec.text(item,
                    WorkspaceAppFields.URL_SEGMENT);
            if (urlSegment == null) {
                String pageKey = codec.text(item,
                        WorkspaceAppFields.PAGE_KEY);
                urlSegment = pageKey == null ? null : slug(pageKey);
            }
            if (urlSegment != null) {
                segments.add(urlSegment);
            }
        }
        return segments;
    }

    /**
     * Gắn page của template vào app đã có shell kéo-thả: thêm item
     * điều hướng tương ứng để lần lưu designer sau không làm mất
     * trang (projection từ shell ghi đè pages[]). Không shell thì
     * giữ nguyên layout cũ.
     */
    private String layoutJsonWithMountedPage(String layoutJson,
                                             String pageKey,
                                             String urlSegment,
                                             String labelVi,
                                             String labelEn) {
        WorkspaceAppLayout layout = codec.decodeLayout(layoutJson);
        if (layout.shell() == null
                || shellNavCount(layout.shell())
                        >= WorkspaceAppShell.MAX_NAV_NODES
                || shellHasPath(layout.shell(), urlSegment)) {
            // Shell đầy/trùng path với node không phải page: giữ
            // nguyên shell thay vì ghi bản hỏng bị ẩn ở runtime;
            // page mount cũ vẫn mở được bằng deep-link.
            return layoutJson;
        }
        java.util.Set<String> ids = new HashSet<>();
        collectShellIds(layout.shell(), ids);
        String id = "nav-" + urlSegment;
        int suffix = 2;
        while (!ids.add(id)) {
            id = "nav-" + urlSegment + "-" + suffix++;
        }
        List<WorkspaceAppShell.NavNode> navigation = new ArrayList<>(
                layout.shell().navigation());
        navigation.add(new WorkspaceAppShell.NavNode(id, "item",
                new WorkspaceAppShell.Label(labelVi, labelEn),
                WorkspaceAppPageMount.DEFAULT_ICON, urlSegment, "page",
                pageKey, WorkspaceAppShell.BADGE_NONE, List.of(), List.of(),
                false, List.of()));
        WorkspaceAppShell shell = layout.shell()
                .withNavigation(navigation);
        return codec.encodeLayout(layout.withShell(shell));
    }

    private int shellNavCount(WorkspaceAppShell shell) {
        return shell.navigation().stream()
                .mapToInt(this::shellNavCount).sum();
    }

    private int shellNavCount(WorkspaceAppShell.NavNode node) {
        return 1 + node.children().stream()
                .mapToInt(this::shellNavCount).sum();
    }

    private boolean shellHasPath(WorkspaceAppShell shell, String path) {
        return shell.navigation().stream()
                .anyMatch(node -> shellHasPath(node, path));
    }

    private boolean shellHasPath(WorkspaceAppShell.NavNode node,
                                 String path) {
        return path.equals(node.path()) || node.children().stream()
                .anyMatch(child -> shellHasPath(child, path));
    }

    private void collectShellIds(WorkspaceAppShell shell,
                                 java.util.Set<String> ids) {
        shell.header().forEach(item -> ids.add(item.id()));
        shell.navigation().forEach(node -> collectShellIds(node, ids));
    }

    private void collectShellIds(WorkspaceAppShell.NavNode node,
                                 java.util.Set<String> ids) {
        ids.add(node.id());
        node.children().forEach(child -> collectShellIds(child, ids));
    }

    // --- validation / parsing ---

    private List<WorkspaceAppPageMount> parsePages(String tenant, String appKey, JsonNode node) {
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
            WorkspaceAppValidator.requirePageShape(item, index);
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
            JsonNode accessNode = item.get(WorkspaceAppFields.ACCESS_PERMISSIONS);
            String icon = orDefault(codec.text(item, WorkspaceAppFields.ICON),
                    WorkspaceAppPageMount.DEFAULT_ICON);
            JsonNode group = item.get(WorkspaceAppFields.MENU_GROUP);
            String groupVi = group != null && group.isObject()
                    ? codec.text(group, WorkspaceAppFields.VI) : null;
            String groupEn = group != null && group.isObject()
                    ? codec.text(group, WorkspaceAppFields.EN) : null;
            boolean hidden = WorkspaceAppValidator.boolField(item,
                    WorkspaceAppFields.HIDDEN, false,
                    "pages[" + (index - 1) + "]");
            String at = "pages[" + (index - 1) + "]";
            WorkspaceAppAccess pageAccess = WorkspaceAppAccessValidator
                    .parse(item.get(WorkspaceAppFields.ACCESS),
                            at + ".access",
                            new WorkspaceAppAccessValidator.Context(
                                    tenant, appKey, pageKey));
            if (pageAccess == null) {
                pageAccess = WorkspaceAppAccessValidator.fromLegacyPage(
                        codec.strings(accessNode,
                                at + ".accessPermissions"));
            }
            pageAccess = WorkspaceAppAccessValidator
                    .withExtraRowAccess(pageAccess,
                            item.get(WorkspaceAppFields.ROW_ACCESS),
                            at + ".access",
                            new WorkspaceAppAccessValidator.Context(
                                    tenant, appKey, pageKey));
            pages.add(new WorkspaceAppPageMount(pageKey, urlSegment,
                    orDefault(labelVi, pageKey), orDefault(labelEn, orDefault(labelVi, pageKey)),
                    order, pageAccess.legacyGroups(),
                    icon, groupVi, groupEn, hidden, pageAccess));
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
        WorkspaceAppValidator.requireUrlSegment(urlSegment, field);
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
        List<String> usersAccess = codec.decodeStrings(config.getUsersAccessJson());
        List<String> groupsAccess = codec.decodeStrings(config.getGroupsAccessJson());
        view.put(WorkspaceAppFields.USERS_ACCESS, usersAccess);
        view.put(WorkspaceAppFields.GROUPS_ACCESS, groupsAccess);
        view.put(WorkspaceAppFields.APP_ACCESS, codec.accessView(
                codec.decodeAccess(config.getAccessJson(), usersAccess,
                        groupsAccess, config.getTenantId(),
                        config.getAppKey())));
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
        view.put(WorkspaceAppFields.APP_ACCESS,
                codec.accessView(WorkspaceAppAccess.INHERIT));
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
        List<WorkspaceAppPageMount> pages;
        try {
            pages = codec.decodePages(config.getPagesJson());
        } catch (WorkspaceAppException corrupt) {
            // Cấu hình hỏng: giữ nguyên, runtime ẩn app (fail-closed);
            // seed không ghi đè và không chặn khởi động.
            return;
        }
        boolean changed = false;
        List<WorkspaceAppPageMount> relabelled = new ArrayList<>();
        for (WorkspaceAppPageMount mount : pages) {
            if ("validationEventDemoPage".equals(mount.pageKey())
                    && "Demo validation".equals(mount.labelVi())) {
                relabelled.add(new WorkspaceAppPageMount(mount.pageKey(),
                        mount.urlSegment(), "Kiểm tra & sự kiện",
                        mount.labelEn(), mount.order(),
                        mount.accessPermissions(), mount.icon(),
                        mount.menuGroupVi(), mount.menuGroupEn(),
                        mount.hidden()));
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
