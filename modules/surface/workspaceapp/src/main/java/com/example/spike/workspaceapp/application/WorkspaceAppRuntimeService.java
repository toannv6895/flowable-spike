package com.example.spike.workspaceapp.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.design.api.DesignApps;
import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigEntity;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppConfigRepository;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppUserPrefEntity;
import com.example.spike.workspaceapp.infrastructure.persistence.WorkspaceAppUserPrefRepository;
import com.example.spike.page.api.PageDefinitions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work-side Workspace App runtime: the menu of apps/pages the current user
 * may see, page resolution by app/page url segment (latest deployed
 * page definition), per-user favorites and homepage, and the
 * page-key access check the page data API uses so a Workspace App viewer
 * does not need the Design-side access-forms permission.
 *
 * <p>Unknown, disabled or not-visible app/page urls are all 404:
 * a deep link must not reveal that a sensitive app/page exists.
 * Everything is tenant-scoped.
 */
@Service
public class WorkspaceAppRuntimeService {

    private static final Logger LOG =
            LoggerFactory.getLogger(WorkspaceAppRuntimeService.class);

    private final WorkspaceAppConfigRepository configs;
    private final WorkspaceAppUserPrefRepository prefs;
    private final DesignApps apps;
    private final PageDefinitions pageDefinitions;
    private final WorkspaceAppConfigCodec codec;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private RbacAccess rbac;

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setRbac(RbacAccess rbac) {
        this.rbac = rbac;
    }

    public WorkspaceAppRuntimeService(WorkspaceAppConfigRepository configs,
                                 WorkspaceAppUserPrefRepository prefs,
                                 DesignApps apps,
                                 PageDefinitions pageDefinitions,
                                 WorkspaceAppConfigCodec codec) {
        this.configs = configs;
        this.prefs = prefs;
        this.apps = apps;
        this.pageDefinitions = pageDefinitions;
        this.codec = codec;
    }

    /** Visible WorkspaceApps + the user's favorites and homepage in one call. */
    public Map<String, Object> listForUser(String tenantId, String userId, Set<String> groups) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        List<Map<String, String>> favorites = favorites(tenant, user);
        List<Map<String, Object>> visibleApps = new ArrayList<>();
        for (WorkspaceAppConfigEntity config : configs
                .findByTenantIdAndEnabledTrueOrderBySortOrderAscUrlSegmentAsc(tenant)) {
            try {
                if (!canSeeApp(config, user, groups)) {
                    continue;
                }
                List<WorkspaceAppPageMount> accessible =
                        accessiblePages(tenant, config, user, groups);
                if (accessible.isEmpty()
                        && !WorkspaceAppAccessPolicy.hasVisibleNavItem(
                                WorkspaceAppAccessPolicy.filterShell(
                                        codec.decodeLayout(
                                                config.getLayoutJson())
                                                .shell(), user, groups))) {
                    // App không page truy cập được và shell cũng
                    // không còn item nào user thấy: ẩn hẳn.
                    continue;
                }
                // Hidden chỉ ẩn khỏi menu (list này), không phải quyền:
                // resolve deep-link/favorite/homepage vẫn theo access.
                // App còn page truy cập được (dù hidden) vẫn có mặt để
                // landing/homepage mở được.
                List<WorkspaceAppPageMount> pages = accessible.stream()
                        .filter(mount -> !mount.hidden())
                        .toList();
                Map<String, Object> appView =
                        appView(tenant, config, accessible, user, groups);
                appView.put(WorkspaceAppFields.PAGES, pages.stream()
                        .map(mount -> pageView(config, mount, favorites))
                        .toList());
                visibleApps.add(appView);
            } catch (WorkspaceAppException corrupt) {
                // Cấu hình hỏng: ẩn app này (fail-closed), các app
                // khác vẫn liệt kê; không mở quyền theo JSON hỏng.
                LOG.warn("Hiding Workspace App {} in tenant {}: {}",
                        config.getAppKey(), tenant, corrupt.getMessage());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(WorkspaceAppFields.APPS, visibleApps);
        result.put(WorkspaceAppFields.FAVORITES, favoritesView(tenant, user, groups, favorites));
        Map<String, String> homepage = visibleHomepage(tenant, user, groups);
        if (homepage != null) {
            result.put(WorkspaceAppFields.HOMEPAGE, homepage);
        }
        return result;
    }

    /** Resolves one mounted page to its latest deployed definition. */
    public Map<String, Object> resolvePage(String tenantId, String userId, Set<String> groups,
                                           String appUrl, String pageUrl) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        Resolved resolved = requireVisiblePage(tenant, user, groups, appUrl, pageUrl);
        JsonNode definition;
        try {
            definition = pageDefinitions.getRequired(
                    tenant, resolved.mount().pageKey(), null);
        } catch (RuntimeException e) {
            // Mounted page without a definition yet: clean 404, never
            // the page module's exception escaping as 500.
            throw new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                    "Page '" + pageUrl + "' has no definition yet");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(WorkspaceAppFields.APP,
                appView(tenant, resolved.config(),
                        accessiblePages(tenant, resolved.config(), user,
                                groups), user, groups));
        result.put(WorkspaceAppFields.PAGE,
                pageView(resolved.config(), resolved.mount(), favorites(tenant, user)));
        result.put(WorkspaceAppFields.DEFINITION, definition);
        Map<String, String> homepage = homepage(tenant, user);
        result.put(WorkspaceAppFields.HOMEPAGE, homepage != null
                && appUrl.equals(homepage.get(WorkspaceAppFields.APP_URL))
                && pageUrl.equals(homepage.get(WorkspaceAppFields.PAGE_URL)));
        return result;
    }

    /**
     * True when the user may view this page definition through any
     * enabled Workspace App mounting it. This is the runtime alternative to
     * the Design-side access-forms permission for page data.
     */
    public boolean canViewPageKey(String tenantId, String userId, Set<String> groups,
                                  String pageKey) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        for (WorkspaceAppConfigEntity config : configs
                .findByTenantIdAndEnabledTrueOrderBySortOrderAscUrlSegmentAsc(tenant)) {
            if (!canSeeApp(config, user, groups)) {
                continue;
            }
            List<WorkspaceAppPageMount> mounts;
            WorkspaceAppShell shell;
            try {
                mounts = codec.decodePages(config.getPagesJson());
                shell = codec.decodeLayout(config.getLayoutJson()).shell();
            } catch (WorkspaceAppException corrupt) {
                LOG.warn("Denying page access via corrupt Workspace App "
                        + "{} in tenant {}", config.getAppKey(), tenant);
                continue;
            }
            for (WorkspaceAppPageMount mount : mounts) {
                if (mount.pageKey().equals(pageKey)
                        && WorkspaceAppAccessPolicy.canSeePage(rbac,
                                tenant, config.getAppKey(), true, mount,
                                user, groups)
                        && WorkspaceAppAccessPolicy.pageKeyAllowed(
                                shell, pageKey, groups)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Resolve placeholder Trang mẫu chi tiết theo persona/group:
     * binding khớp đầu tiên thắng, không khớp thì fallback, không
     * fallback là null (ẩn/chặn, fail-closed).
     */
    static String resolvePlaceholderPage(WorkspaceAppLayout layout,
                                         WorkspaceAppLayout.Placeholder
                                                 placeholder,
                                         Set<String> groups) {
        Set<String> userGroups = groups == null ? Set.of() : groups;
        for (WorkspaceAppLayout.Placeholder.Binding binding
                : placeholder.bindings()) {
            boolean groupMatch = binding.groups().stream()
                    .anyMatch(userGroups::contains);
            boolean personaMatch = binding.personas().stream()
                    .anyMatch(personaKey -> layout.personas().stream()
                            .filter(persona -> persona.key()
                                    .equals(personaKey))
                            .anyMatch(persona -> persona.groups()
                                    .stream()
                                    .anyMatch(userGroups::contains)));
            if (groupMatch || personaMatch) {
                return binding.pageKey();
            }
        }
        return placeholder.fallbackPageKey();
    }

    /** Thay node placeholder trong shell runtime bằng Trang mẫu đích. */
    private WorkspaceAppShell resolvePlaceholders(
            WorkspaceAppShell shell, WorkspaceAppLayout layout,
            Set<String> groups) {
        if (shell == null || layout.placeholders().isEmpty()) {
            return shell;
        }
        return new WorkspaceAppShell(shell.version(), shell.header(),
                resolveNav(shell.navigation(), layout, groups),
                shell.navigationMode(), shell.appearance());
    }

    private List<WorkspaceAppShell.NavNode> resolveNav(
            List<WorkspaceAppShell.NavNode> nodes,
            WorkspaceAppLayout layout, Set<String> groups) {
        List<WorkspaceAppShell.NavNode> out = new ArrayList<>();
        for (WorkspaceAppShell.NavNode node : nodes) {
            if (node.isGroup()) {
                List<WorkspaceAppShell.NavNode> children =
                        resolveNav(node.children(), layout, groups);
                if (!children.isEmpty()) {
                    out.add(node.withChildren(children));
                }
                continue;
            }
            if ("placeholder".equals(node.targetKind())) {
                WorkspaceAppLayout.Placeholder placeholder =
                        layout.placeholders().stream()
                                .filter(item -> item.key().equals(
                                        node.targetKey()))
                                .findFirst().orElse(null);
                String resolved = placeholder == null ? null
                        : resolvePlaceholderPage(layout, placeholder,
                                groups);
                if (resolved == null) {
                    continue;
                }
                out.add(new WorkspaceAppShell.NavNode(node.id(),
                        node.type(), node.label(), node.icon(),
                        WorkspaceAppConfigService.slug(resolved),
                        "page", resolved, node.badge(),
                        node.accessGroups(), node.accessPermissions(),
                        node.hidden(), List.of()));
                continue;
            }
            out.add(node);
        }
        return out;
    }

    // --- favorites + homepage ---

    @Transactional
    public Map<String, Object> setFavorite(String tenantId, String userId, Set<String> groups,
                                           String appUrl, String pageUrl, Boolean favorite) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        requireVisiblePage(tenant, user, groups, appUrl, pageUrl);
        List<Map<String, String>> favorites = new ArrayList<>(favorites(tenant, user));
        boolean present = favorites.stream().anyMatch(f -> matches(f, appUrl, pageUrl));
        boolean target = favorite != null ? favorite : !present;
        favorites.removeIf(f -> matches(f, appUrl, pageUrl));
        if (target) {
            favorites.add(pair(appUrl, pageUrl));
        }
        saveFavorites(tenant, user, favorites);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(WorkspaceAppFields.APP_URL, appUrl);
        result.put(WorkspaceAppFields.PAGE_URL, pageUrl);
        result.put(WorkspaceAppFields.FAVORITE, target);
        result.put(WorkspaceAppFields.FAVORITES, favoritesView(tenant, user, groups, favorites));
        return result;
    }

    @Transactional
    public Map<String, Object> setHomepage(String tenantId, String userId, Set<String> groups,
                                           String appUrl, String pageUrl) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        requireVisiblePage(tenant, user, groups, appUrl, pageUrl);
        WorkspaceAppUserPrefEntity pref = pref(tenant, user);
        pref.updateHomepage(appUrl, pageUrl, Instant.now());
        prefs.save(pref);
        return Map.of(WorkspaceAppFields.HOMEPAGE, pair(appUrl, pageUrl));
    }

    @Transactional
    public Map<String, Object> clearHomepage(String tenantId, String userId) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        prefs.findByTenantIdAndUserId(tenant, user).ifPresent(pref -> {
            pref.updateHomepage(null, null, Instant.now());
            prefs.save(pref);
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(WorkspaceAppFields.HOMEPAGE, null);
        return result;
    }

    /** R109 logo bytes + content type cho GET runtime. */
    public record Logo(byte[] bytes, String contentType) {
    }

    /**
     * Logo chi tra khi user thay duoc app (canSeeApp); khong quyen/
     * chua upload/hong -> 404 fail-closed, khong lo ton tai app.
     */
    public Logo logo(String tenantId, String userId,
                     Set<String> groups, String appUrl) {
        String tenant = WorkspaceAppConfigService.tenant(tenantId);
        String user = user(userId);
        WorkspaceAppConfigEntity config = configs
                .findByTenantIdAndUrlSegment(tenant, appUrl)
                .filter(WorkspaceAppConfigEntity::isEnabled)
                .orElseThrow(() -> new WorkspaceAppException(
                        ErrorCodes.NOT_FOUND, 404,
                        "WorkspaceApp '" + appUrl + "' not found"));
        if (!canSeeApp(config, user, groups)
                || config.getLogoDataUri() == null) {
            throw new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                    "WorkspaceApp '" + appUrl + "' not found");
        }
        String dataUri = config.getLogoDataUri();
        int comma = dataUri.indexOf(',');
        try {
            byte[] bytes = java.util.Base64.getDecoder()
                    .decode(dataUri.substring(comma + 1));
            String type = config.getLogoContentType() != null
                    ? config.getLogoContentType() : "image/png";
            return new Logo(bytes, type);
        } catch (RuntimeException corrupt) {
            throw new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                    "WorkspaceApp '" + appUrl + "' not found");
        }
    }

    // --- internals ---

    private record Resolved(WorkspaceAppConfigEntity config, WorkspaceAppPageMount mount) {
    }

    private Resolved requireVisiblePage(String tenant, String user, Set<String> groups,
                                        String appUrl, String pageUrl) {
        WorkspaceAppConfigEntity config = configs.findByTenantIdAndUrlSegment(tenant, appUrl)
                .filter(WorkspaceAppConfigEntity::isEnabled)
                .orElseThrow(() -> new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                        "WorkspaceApp '" + appUrl + "' not found"));
        if (!canSeeApp(config, user, groups)) {
            recordDeny(tenant, user,
                    WorkspaceAppPermissions.APP_VIEW,
                    "app:" + config.getAppKey());
            throw new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                    "WorkspaceApp '" + appUrl + "' not found");
        }
        List<WorkspaceAppPageMount> mounts;
        WorkspaceAppShell shell;
        WorkspaceAppLayout layout;
        try {
            mounts = codec.decodePages(config.getPagesJson());
            // Layout hỏng cũng đóng app ở runtime, không về mặc định mở.
            layout = codec.decodeLayout(config.getLayoutJson());
            shell = layout.shell();
        } catch (WorkspaceAppException corrupt) {
            LOG.warn("Hiding corrupt Workspace App {} in tenant {}: {}",
                    config.getAppKey(), tenant, corrupt.getMessage());
            throw new WorkspaceAppException(ErrorCodes.NOT_FOUND, 404,
                    "WorkspaceApp '" + appUrl + "' not found");
        }
        String effectivePageUrl = pageUrl;
        for (WorkspaceAppLayout.Placeholder placeholder
                : layout.placeholders()) {
            if (WorkspaceAppConfigService.slug(placeholder.key())
                    .equals(pageUrl)) {
                String resolved = resolvePlaceholderPage(layout,
                        placeholder, groups);
                if (resolved == null) {
                    throw new WorkspaceAppException(
                            ErrorCodes.PAGE_NOT_FOUND, 404,
                            "Page '" + pageUrl
                                    + "' not found in WorkspaceApp '"
                                    + appUrl + "'");
                }
                effectivePageUrl = mounts.stream()
                        .filter(m -> m.pageKey().equals(resolved))
                        .map(WorkspaceAppPageMount::urlSegment)
                        .findFirst()
                        .orElse(WorkspaceAppConfigService.slug(
                                resolved));
                break;
            }
        }
        String mountUrl = effectivePageUrl;
        WorkspaceAppPageMount mount = mounts.stream()
                .filter(m -> m.urlSegment().equals(mountUrl))
                .findFirst()
                .orElseThrow(() -> new WorkspaceAppException(ErrorCodes.PAGE_NOT_FOUND, 404,
                        "Page '" + pageUrl + "' not found in WorkspaceApp '" + appUrl + "'"));
        if (!WorkspaceAppAccessPolicy.canSeePage(rbac, tenant,
                config.getAppKey(), true, mount, user, groups)
                || !WorkspaceAppAccessPolicy.pagePathAllowed(
                        shell, pageUrl, groups)) {
            // Quyền node shell (kể cả tổ tiên) cũng đóng deep-link,
            // không chỉ ẩn khỏi menu.
            recordDeny(tenant, user,
                    WorkspaceAppPermissions.PAGE_VIEW,
                    "page:" + config.getAppKey() + "/"
                            + mount.pageKey());
            throw new WorkspaceAppException(ErrorCodes.PAGE_NOT_FOUND, 404,
                    "Page '" + pageUrl + "' not found in WorkspaceApp '" + appUrl + "'");
        }
        return new Resolved(config, mount);
    }

    private boolean canSeeApp(WorkspaceAppConfigEntity config, String user, Set<String> groups) {
        try {
            WorkspaceAppAccess access = codec.decodeAccess(
                    config.getAccessJson(),
                    codec.decodeStrings(config.getUsersAccessJson()),
                    codec.decodeStrings(config.getGroupsAccessJson()),
                    config.getTenantId(), config.getAppKey());
            return WorkspaceAppAccessPolicy.canSeeApp(rbac,
                    config.getTenantId(), config, access, user, groups);
        } catch (WorkspaceAppException corrupt) {
            // Access JSON hỏng không bao giờ thành "mọi người".
            LOG.warn("Denying corrupt Workspace App {}: {}",
                    config.getAppKey(), corrupt.getMessage());
            return false;
        }
    }

    /** Page user truy cập được (gồm hidden) trong một app. */
    private List<WorkspaceAppPageMount> accessiblePages(
            String tenant, WorkspaceAppConfigEntity config, String user,
            Set<String> groups) {
        WorkspaceAppShell shell =
                codec.decodeLayout(config.getLayoutJson()).shell();
        return codec.decodePages(config.getPagesJson()).stream()
                .filter(mount -> WorkspaceAppAccessPolicy
                        .canSeePage(rbac, tenant, config.getAppKey(),
                                true, mount, user, groups)
                        && WorkspaceAppAccessPolicy.pagePathAllowed(
                                shell, mount.urlSegment(), groups))
                .toList();
    }

    /** Audit deny ở đường deep-link tường minh, không khi lọc list. */
    private void recordDeny(String tenant, String user,
                            String permission, String reason) {
        if (rbac != null) {
            try {
                rbac.recordAccessDeny(tenant, user, permission, reason);
            } catch (RuntimeException e) {
                LOG.warn("Recording Workspace App deny failed", e);
            }
        }
    }

    /**
     * Homepage chỉ trả khi page còn thấy được; mất quyền/gỡ mount thì
     * bỏ khỏi list để client ở lại hộp thư trung tính, không tự mở
     * trang không còn quyền. Pref gốc giữ nguyên nếu quyền được cấp lại.
     */
    private Map<String, String> visibleHomepage(String tenant, String user,
                                                Set<String> groups) {
        Map<String, String> homepage = homepage(tenant, user);
        if (homepage == null) {
            return null;
        }
        try {
            requireVisiblePage(tenant, user, groups,
                    homepage.get(WorkspaceAppFields.APP_URL),
                    homepage.get(WorkspaceAppFields.PAGE_URL));
            return homepage;
        } catch (WorkspaceAppException notVisible) {
            return null;
        }
    }

    /**
     * View runtime của app: landing đã cấu hình chỉ giữ khi user truy
     * cập được page đó (hidden vẫn tính, hidden không phải quyền);
     * mất quyền thì rơi về page hiện đầu tiên user thấy, không còn
     * page hiện nào thì null — không lộ/không mở trang ngoài quyền.
     */
    private Map<String, Object> appView(String tenant,
                                        WorkspaceAppConfigEntity config,
                                        List<WorkspaceAppPageMount> accessible,
                                        String user, Set<String> groups) {
        WorkspaceAppLayout layout =
                codec.decodeLayout(config.getLayoutJson());
        String configuredLanding = layout.landingPageUrl();
        boolean landingAccessible = configuredLanding != null
                && accessible.stream().anyMatch(
                        mount -> mount.urlSegment().equals(configuredLanding));
        String landing = configuredLanding;
        if (!landingAccessible) {
            landing = accessible.stream()
                    .filter(mount -> !mount.hidden())
                    .map(WorkspaceAppPageMount::urlSegment)
                    .findFirst().orElse(null);
            layout = layout.withLanding(landing);
        }
        // Shell runtime đã lọc theo quyền user: node cấm không lộ tên,
        // nhóm rỗng sau lọc bị ẩn (config designer vẫn trả bản đầy đủ).
        layout = layout.withShell(resolvePlaceholders(
                WorkspaceAppAccessPolicy.filterShell(layout.shell(),
                        user, groups),
                layout, groups));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.APP_KEY, config.getAppKey());
        view.put(WorkspaceAppFields.APP_NAME, apps
                .latestApp(tenant, config.getAppKey())
                .map(app -> app.name()).orElse(config.getAppKey()));
        view.put(WorkspaceAppFields.URL_SEGMENT, config.getUrlSegment());
        view.put(WorkspaceAppFields.ICON, config.getIcon());
        view.put(WorkspaceAppFields.THEME, config.getTheme());
        view.put(WorkspaceAppFields.LAYOUT, codec.layoutView(layout));
        view.put(WorkspaceAppFields.ORDER, config.getSortOrder());
        return view;
    }

    private Map<String, Object> pageView(WorkspaceAppConfigEntity config, WorkspaceAppPageMount mount,
                                         List<Map<String, String>> favorites) {
        Map<String, Object> view = codec.pageView(mount);
        // Runtime không lộ chủ thể/scope/predicate hàng cho người
        // xem; chỉ giữ mode để vỏ ứng dụng hiển thị trạng thái khoá.
        view.put(WorkspaceAppFields.ACCESS,
                Map.of(WorkspaceAppFields.MODE, mount.access().mode()));
        view.remove(WorkspaceAppFields.ROW_ACCESS);
        view.put(WorkspaceAppFields.APP_URL, config.getUrlSegment());
        view.put(WorkspaceAppFields.PAGE_URL, mount.urlSegment());
        view.put(WorkspaceAppFields.FAVORITE, favorites.stream()
                .anyMatch(f -> matches(f, config.getUrlSegment(), mount.urlSegment())));
        return view;
    }

    /** Favorite entries enriched with labels; invisible ones are dropped. */
    private List<Map<String, Object>> favoritesView(String tenant, String user,
                                                    Set<String> groups,
                                                    List<Map<String, String>> favorites) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, String> favorite : favorites) {
            try {
                Resolved resolved = requireVisiblePage(tenant, user, groups,
                        favorite.get(WorkspaceAppFields.APP_URL),
                        favorite.get(WorkspaceAppFields.PAGE_URL));
                result.add(pageView(resolved.config(), resolved.mount(), favorites));
            } catch (WorkspaceAppException e) {
                // Page unmounted or access revoked: hide, keep the pref row.
            }
        }
        return result;
    }

    private List<Map<String, String>> favorites(String tenant, String user) {
        return prefs.findByTenantIdAndUserId(tenant, user)
                .map(pref -> decodePairs(pref.getFavoritesJson()))
                .orElseGet(List::of);
    }

    private Map<String, String> homepage(String tenant, String user) {
        return prefs.findByTenantIdAndUserId(tenant, user)
                .filter(pref -> pref.getHomepageAppUrl() != null
                        && pref.getHomepagePageUrl() != null)
                .map(pref -> pair(pref.getHomepageAppUrl(), pref.getHomepagePageUrl()))
                .orElse(null);
    }

    private WorkspaceAppUserPrefEntity pref(String tenant, String user) {
        return prefs.findByTenantIdAndUserId(tenant, user)
                .orElseGet(() -> new WorkspaceAppUserPrefEntity(tenant, user, Instant.now()));
    }

    private void saveFavorites(String tenant, String user, List<Map<String, String>> favorites) {
        WorkspaceAppUserPrefEntity pref = pref(tenant, user);
        ArrayNode array = objectMapper.createArrayNode();
        for (Map<String, String> favorite : favorites) {
            ObjectNode node = array.addObject();
            node.put(WorkspaceAppFields.APP_URL, favorite.get(WorkspaceAppFields.APP_URL));
            node.put(WorkspaceAppFields.PAGE_URL, favorite.get(WorkspaceAppFields.PAGE_URL));
        }
        pref.updateFavorites(array.toString(), Instant.now());
        prefs.save(pref);
    }

    private List<Map<String, String>> decodePairs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Map<String, String>> result = new ArrayList<>();
            for (JsonNode node : objectMapper.readTree(json)) {
                String appUrl = codec.text(node, WorkspaceAppFields.APP_URL);
                String pageUrl = codec.text(node, WorkspaceAppFields.PAGE_URL);
                if (appUrl != null && pageUrl != null) {
                    result.add(pair(appUrl, pageUrl));
                }
            }
            return result;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, String> pair(String appUrl, String pageUrl) {
        Map<String, String> pair = new LinkedHashMap<>();
        pair.put(WorkspaceAppFields.APP_URL, appUrl);
        pair.put(WorkspaceAppFields.PAGE_URL, pageUrl);
        return pair;
    }

    private boolean matches(Map<String, String> pair, String appUrl, String pageUrl) {
        return appUrl.equals(pair.get(WorkspaceAppFields.APP_URL))
                && pageUrl.equals(pair.get(WorkspaceAppFields.PAGE_URL));
    }

    private String user(String userId) {
        return userId == null || userId.isBlank() ? WorkspaceAppDefaults.SYSTEM_USER : userId;
    }
}
