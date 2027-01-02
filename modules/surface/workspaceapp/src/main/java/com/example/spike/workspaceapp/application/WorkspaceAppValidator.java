package com.example.spike.workspaceapp.application;

import java.util.Set;

import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import tools.jackson.databind.JsonNode;

/**
 * Validator fail-closed cho cấu hình Workspace App (đường ghi): trường lạ
 * trong layout/header/navigation/page, enum/boolean sai kiểu, icon ngoài
 * registry, segment dành riêng của shell, landing không trỏ tới page đã
 * gắn, label/nhóm quá dài và expectedVersion lệch đều bị từ chối toàn bộ
 * lần lưu. Thuần (không DB) để test trực tiếp; service lo phần tồn tại
 * page/app và duy nhất URL trong tenant.
 */
public final class WorkspaceAppValidator {

    static final Set<String> LAYOUT_FIELDS = Set.of(
            WorkspaceAppFields.PRESET, WorkspaceAppFields.SIDEBAR_WIDTH,
            WorkspaceAppFields.DEFAULT_COLLAPSED,
            WorkspaceAppFields.SHOW_TITLE, WorkspaceAppFields.SHOW_SEARCH,
            WorkspaceAppFields.APP_KIND, WorkspaceAppFields.HEADER,
            WorkspaceAppFields.NAVIGATION,
            WorkspaceAppFields.LANDING_PAGE_URL,
            WorkspaceAppFields.SHELL,
            WorkspaceAppFields.PLACEHOLDERS,
            WorkspaceAppFields.PERSONAS,
            WorkspaceAppFields.TEMPLATE_HASH);
    static final Set<String> HEADER_FIELDS = Set.of(
            WorkspaceAppFields.HEADER_ENABLED,
            WorkspaceAppFields.SHOW_APP_NAME,
            WorkspaceAppFields.SHOW_PAGE_TITLE,
            WorkspaceAppFields.SHOW_USER);
    static final Set<String> NAVIGATION_FIELDS = Set.of(
            WorkspaceAppFields.SHOW_INBOX,
            WorkspaceAppFields.SHOW_FAVORITES);
    static final Set<String> PAGE_FIELDS = Set.of(
            WorkspaceAppFields.PAGE_KEY, WorkspaceAppFields.URL_SEGMENT,
            WorkspaceAppFields.LABEL, WorkspaceAppFields.ORDER,
            WorkspaceAppFields.ACCESS_PERMISSIONS,
            WorkspaceAppFields.ICON, WorkspaceAppFields.MENU_GROUP,
            WorkspaceAppFields.HIDDEN, WorkspaceAppFields.ACCESS,
            WorkspaceAppFields.ROW_ACCESS);
    static final Set<String> LOCALIZED_FIELDS = Set.of(
            WorkspaceAppFields.VI, WorkspaceAppFields.EN);

    private WorkspaceAppValidator() {
    }

    /**
     * Parse + kiểm layout; {@code pageUrlSegments} là url của các page đã
     * gắn trong cùng lần lưu, landing phải thuộc tập này.
     */
    public static WorkspaceAppLayout parseLayout(JsonNode node,
                                                 Set<String> pageUrlSegments) {
        if (node == null || node.isNull()) {
            return WorkspaceAppLayout.DEFAULT;
        }
        if (!node.isObject()) {
            throw invalid("layout must be an object");
        }
        requireOnlyFields(node, LAYOUT_FIELDS, "layout");
        String preset = textField(node, WorkspaceAppFields.PRESET, "layout");
        if (preset == null) {
            preset = WorkspaceAppLayout.DEFAULT.preset();
        }
        if (!WorkspaceAppLayout.PRESETS.contains(preset)) {
            throw invalid("layout.preset must be one of "
                    + WorkspaceAppLayout.PRESETS);
        }
        String appKind = textField(node, WorkspaceAppFields.APP_KIND, "layout");
        if (appKind == null) {
            appKind = WorkspaceAppLayout.DEFAULT_APP_KIND;
        }
        if (!WorkspaceAppLayout.APP_KINDS.contains(appKind)) {
            throw invalid("layout.appKind must be one of "
                    + WorkspaceAppLayout.APP_KINDS);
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
        boolean showTitle = boolField(node, WorkspaceAppFields.SHOW_TITLE,
                true, "layout");
        WorkspaceAppLayout.Header header = parseHeader(
                node.get(WorkspaceAppFields.HEADER), showTitle);
        WorkspaceAppLayout.Navigation navigation = parseNavigation(
                node.get(WorkspaceAppFields.NAVIGATION));
        WorkspaceAppShell shell = parseShell(
                node.get(WorkspaceAppFields.SHELL));
        String landing = textField(node,
                WorkspaceAppFields.LANDING_PAGE_URL, "layout");
        // Có shell thì pages[] là projection của shell: landing phải
        // trỏ tới item page trong shell, không tính pages gửi kèm.
        java.util.Set<String> effectiveSegments = shell == null
                ? pageUrlSegments
                : shellPagePaths(shell);
        if (landing != null
                && (effectiveSegments == null
                        || !effectiveSegments.contains(landing))) {
            throw invalid("layout.landingPageUrl '" + landing
                    + "' must be the urlSegment of a mounted page");
        }
        return new WorkspaceAppLayout(preset, width,
                boolField(node, WorkspaceAppFields.DEFAULT_COLLAPSED,
                        false, "layout"),
                showTitle,
                boolField(node, WorkspaceAppFields.SHOW_SEARCH,
                        false, "layout"),
                appKind, header, navigation, landing, shell,
                parsePlaceholders(node.get(
                        WorkspaceAppFields.PLACEHOLDERS)),
                parsePersonas(node.get(WorkspaceAppFields.PERSONAS)),
                textField(node, WorkspaceAppFields.TEMPLATE_HASH,
                        "layout"));
    }

    /** Placeholder Trang mẫu chi tiết từ layout designer/gói. */
    static java.util.List<WorkspaceAppLayout.Placeholder>
            parsePlaceholders(JsonNode node) {
        if (node == null || node.isNull()) {
            return java.util.List.of();
        }
        if (!node.isArray()) {
            throw invalid("layout.placeholders must be an array");
        }
        java.util.List<WorkspaceAppLayout.Placeholder> out =
                new java.util.ArrayList<>();
        for (JsonNode entry : node) {
            if (!entry.isObject()) {
                throw invalid("layout.placeholders[] must be object");
            }
            String key = textField(entry, WorkspaceAppFields.KEY,
                    "layout.placeholders");
            if (key == null || key.isBlank()) {
                throw invalid("placeholder thiếu key");
            }
            JsonNode label = entry.path(WorkspaceAppFields.LABEL);
            java.util.List<WorkspaceAppLayout.Placeholder.Binding>
                    bindings = new java.util.ArrayList<>();
            for (JsonNode binding : entry.path(
                    WorkspaceAppFields.BINDINGS)) {
                bindings.add(new WorkspaceAppLayout.Placeholder
                        .Binding(
                                stringList(binding,
                                        WorkspaceAppFields.PERSONAS),
                                stringList(binding,
                                        WorkspaceAppFields.GROUPS),
                                textField(binding,
                                        WorkspaceAppFields.PAGE_KEY,
                                        "layout.placeholders")));
            }
            out.add(new WorkspaceAppLayout.Placeholder(key,
                    textField(label, WorkspaceAppFields.VI,
                            "layout.placeholders.label"),
                    textField(label, WorkspaceAppFields.EN,
                            "layout.placeholders.label"),
                    textField(entry,
                            WorkspaceAppFields.FALLBACK_PAGE_KEY,
                            "layout.placeholders"),
                    bindings));
        }
        return out;
    }

    static java.util.List<WorkspaceAppLayout.Persona> parsePersonas(
            JsonNode node) {
        if (node == null || node.isNull()) {
            return java.util.List.of();
        }
        if (!node.isArray()) {
            throw invalid("layout.personas must be an array");
        }
        java.util.List<WorkspaceAppLayout.Persona> out =
                new java.util.ArrayList<>();
        for (JsonNode entry : node) {
            JsonNode label = entry.path(WorkspaceAppFields.LABEL);
            if (label.isMissingNode()) {
                label = entry.path("labels");
            }
            out.add(new WorkspaceAppLayout.Persona(
                    textField(entry, WorkspaceAppFields.KEY,
                            "layout.personas"),
                    textField(label, WorkspaceAppFields.VI,
                            "layout.personas.label"),
                    textField(label, WorkspaceAppFields.EN,
                            "layout.personas.label"),
                    stringList(entry, WorkspaceAppFields.GROUPS),
                    stringList(entry, WorkspaceAppFields.ROLES)));
        }
        return out;
    }

    private static java.util.List<String> stringList(JsonNode node,
                                                     String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return java.util.List.of();
        }
        if (!value.isArray()) {
            throw invalid(field + " must be an array");
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isString() || item.asString().isBlank()) {
                throw invalid(field + " must contain strings");
            }
            out.add(item.asString().trim());
        }
        return out;
    }

    private static WorkspaceAppLayout.Header parseHeader(JsonNode node,
                                                         boolean showTitle) {
        if (node == null || node.isNull()) {
            return new WorkspaceAppLayout.Header(true, showTitle, true, true);
        }
        if (!node.isObject()) {
            throw invalid("layout.header must be an object");
        }
        requireOnlyFields(node, HEADER_FIELDS, "layout.header");
        return new WorkspaceAppLayout.Header(
                boolField(node, WorkspaceAppFields.HEADER_ENABLED,
                        true, "layout.header"),
                boolField(node, WorkspaceAppFields.SHOW_APP_NAME,
                        showTitle, "layout.header"),
                boolField(node, WorkspaceAppFields.SHOW_PAGE_TITLE,
                        true, "layout.header"),
                boolField(node, WorkspaceAppFields.SHOW_USER,
                        true, "layout.header"));
    }

    private static WorkspaceAppLayout.Navigation parseNavigation(JsonNode node) {
        if (node == null || node.isNull()) {
            return new WorkspaceAppLayout.Navigation(true, true);
        }
        if (!node.isObject()) {
            throw invalid("layout.navigation must be an object");
        }
        requireOnlyFields(node, NAVIGATION_FIELDS, "layout.navigation");
        return new WorkspaceAppLayout.Navigation(
                boolField(node, WorkspaceAppFields.SHOW_INBOX,
                        true, "layout.navigation"),
                boolField(node, WorkspaceAppFields.SHOW_FAVORITES,
                        true, "layout.navigation"));
    }

    /** Kiểm một page mount: trường lạ, icon, hidden, label, menuGroup. */
    public static void requirePageShape(JsonNode item, int index) {
        String at = "pages[" + index + "]";
        if (item == null || !item.isObject()) {
            throw invalid(at + " must be an object");
        }
        requireOnlyFields(item, PAGE_FIELDS, at);
        String icon = textField(item, WorkspaceAppFields.ICON, at);
        if (icon != null) {
            requireIcon(icon, at + ".icon");
        }
        boolField(item, WorkspaceAppFields.HIDDEN, false, at);
        JsonNode label = item.get(WorkspaceAppFields.LABEL);
        if (label != null && !label.isNull()) {
            if (label.isObject()) {
                requireOnlyFields(label, LOCALIZED_FIELDS, at + ".label");
                requireLength(textField(label, WorkspaceAppFields.VI,
                        at + ".label"), WorkspaceAppDefaults.MAX_LABEL_LENGTH,
                        at + ".label.vi");
                requireLength(textField(label, WorkspaceAppFields.EN,
                        at + ".label"), WorkspaceAppDefaults.MAX_LABEL_LENGTH,
                        at + ".label.en");
            } else if (label.isString()) {
                requireLength(label.asString().trim(),
                        WorkspaceAppDefaults.MAX_LABEL_LENGTH, at + ".label");
            } else {
                throw invalid(at + ".label must be an object or a string");
            }
        }
        JsonNode group = item.get(WorkspaceAppFields.MENU_GROUP);
        if (group != null && !group.isNull()) {
            if (!group.isObject()) {
                throw invalid(at + ".menuGroup must be an object or null");
            }
            requireOnlyFields(group, LOCALIZED_FIELDS, at + ".menuGroup");
            requireLength(textField(group, WorkspaceAppFields.VI,
                    at + ".menuGroup"),
                    WorkspaceAppDefaults.MAX_MENU_GROUP_LENGTH,
                    at + ".menuGroup.vi");
            requireLength(textField(group, WorkspaceAppFields.EN,
                    at + ".menuGroup"),
                    WorkspaceAppDefaults.MAX_MENU_GROUP_LENGTH,
                    at + ".menuGroup.en");
        }
        JsonNode order = item.get(WorkspaceAppFields.ORDER);
        if (order != null && !order.isNull() && !order.isIntegralNumber()) {
            throw invalid(at + ".order must be an integer");
        }
    }

    /** Segment hợp lệ: đúng grammar và không thuộc shell. */
    public static void requireUrlSegment(String urlSegment, String field) {
        if (urlSegment == null
                || !urlSegment.matches(
                        WorkspaceAppDefaults.URL_SEGMENT_PATTERN)) {
            throw invalid(field + " '" + urlSegment + "' must match "
                    + WorkspaceAppDefaults.URL_SEGMENT_PATTERN);
        }
        if (WorkspaceAppDefaults.RESERVED_SEGMENTS.contains(urlSegment)) {
            throw invalid(field + " '" + urlSegment
                    + "' is reserved by the shell");
        }
    }

    public static void requireIcon(String icon, String field) {
        if (!WorkspaceAppDefaults.ICONS.contains(icon)) {
            throw invalid(field + " must be one of "
                    + WorkspaceAppDefaults.ICONS);
        }
    }

    /**
     * expectedVersion nếu gửi phải khớp version hiện tại (0 khi chưa có
     * cấu hình); lệch = 409, không ghi đè im lặng. Không gửi = hành vi cũ
     * (client cũ/snapshot restore).
     */
    public static void requireExpectedVersion(JsonNode body,
                                              int currentVersion) {
        JsonNode node = body == null ? null
                : body.get(WorkspaceAppFields.EXPECTED_VERSION);
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isIntegralNumber()) {
            throw invalid("expectedVersion must be an integer");
        }
        if (node.intValue() != currentVersion) {
            throw new WorkspaceAppException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Workspace App config changed (version " + currentVersion
                            + "); reload before saving");
        }
    }

    static void requireOnlyFields(JsonNode node, Set<String> allowed,
                                  String at) {
        for (var entry : node.properties()) {
            if (!allowed.contains(entry.getKey())) {
                throw invalid(at + " has unknown field " + entry.getKey());
            }
        }
    }

    /** Chuỗi đã trim, null khi thiếu/rỗng; sai kiểu = lỗi (fail-closed). */
    static String textField(JsonNode node, String field, String at) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid(at + "." + field + " must be a string");
        }
        String text = value.asString().trim();
        return text.isEmpty() ? null : text;
    }

    static boolean boolField(JsonNode node, String field, boolean fallback,
                             String at) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isBoolean()) {
            throw invalid(at + "." + field + " must be a boolean");
        }
        return value.asBoolean();
    }

    private static void requireLength(String value, int max, String at) {
        if (value != null && value.length() > max) {
            throw invalid(at + " must be at most " + max + " characters");
        }
    }

    static WorkspaceAppException invalid(String message) {
        return new WorkspaceAppException(ErrorCodes.INVALID, 400, message);
    }

    // --- layout.shell (Application designer kéo-thả, contract v1) ---

    static final Set<String> SHELL_FIELDS = Set.of(
            WorkspaceAppFields.VERSION_FIELD, WorkspaceAppFields.HEADER,
            WorkspaceAppFields.NAVIGATION,
            WorkspaceAppFields.NAVIGATION_MODE,
            WorkspaceAppFields.APPEARANCE);
    static final Set<String> APPEARANCE_FIELDS = Set.of(
            WorkspaceAppFields.APPBAR_STICKY,
            WorkspaceAppFields.ACCENT_COLOR,
            WorkspaceAppFields.SIDEBAR_COLLAPSIBLE,
            WorkspaceAppFields.SIDEBAR_SHOW_ICONS,
            WorkspaceAppFields.SIDEBAR_SHOW_BADGES,
            WorkspaceAppFields.SIDEBAR_GROUPED);
    static final Set<String> SHELL_ITEM_FIELDS = Set.of(
            WorkspaceAppFields.ID, WorkspaceAppFields.TYPE,
            WorkspaceAppFields.LABEL, WorkspaceAppFields.ICON,
            WorkspaceAppFields.ACTION, WorkspaceAppFields.BADGE,
            WorkspaceAppFields.ACCESS_GROUPS,
            WorkspaceAppFields.ACCESS_PERMISSIONS,
            WorkspaceAppFields.VARIANT, WorkspaceAppFields.LOGO_URL);
    static final Set<String> SHELL_ACTION_FIELDS = Set.of(
            WorkspaceAppFields.KIND, WorkspaceAppFields.PATH,
            WorkspaceAppFields.TARGET_KEY);
    static final Set<String> NAV_NODE_FIELDS = Set.of(
            WorkspaceAppFields.ID, WorkspaceAppFields.TYPE,
            WorkspaceAppFields.LABEL, WorkspaceAppFields.ICON,
            WorkspaceAppFields.PATH, WorkspaceAppFields.TARGET_KIND,
            WorkspaceAppFields.TARGET_KEY, WorkspaceAppFields.TARGET_ID,
            WorkspaceAppFields.TARGET_VERSION,
            WorkspaceAppFields.BINDING, WorkspaceAppFields.BADGE,
            WorkspaceAppFields.ACCESS_GROUPS,
            WorkspaceAppFields.ACCESS_PERMISSIONS,
            WorkspaceAppFields.HIDDEN, WorkspaceAppFields.CHILDREN);

    private static final java.util.regex.Pattern ID_PATTERN =
            java.util.regex.Pattern.compile(
                    "[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final java.util.regex.Pattern TARGET_KEY_PATTERN =
            java.util.regex.Pattern.compile(
                    "[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final java.util.regex.Pattern GROUP_PATTERN =
            java.util.regex.Pattern.compile(
                    "[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final java.util.regex.Pattern PERMISSION_PATTERN =
            java.util.regex.Pattern.compile(
                    "[A-Za-z][A-Za-z0-9._:-]{0,127}");
    static final Set<String> BINDING_FIELDS = Set.of(
            WorkspaceAppFields.MODE, WorkspaceAppFields.RULES,
            WorkspaceAppFields.FALLBACK);
    static final Set<String> BINDING_RULE_FIELDS = Set.of(
            WorkspaceAppFields.SUBJECT_TYPE,
            WorkspaceAppFields.SUBJECT_ID, WorkspaceAppFields.TARGET_KIND,
            WorkspaceAppFields.TARGET_ID, WorkspaceAppFields.TARGET_KEY,
            WorkspaceAppFields.TARGET_VERSION);
    static final Set<String> TARGET_REF_FIELDS = Set.of(
            WorkspaceAppFields.TARGET_KIND, WorkspaceAppFields.TARGET_ID,
            WorkspaceAppFields.TARGET_KEY,
            WorkspaceAppFields.TARGET_VERSION);
    private static final java.util.regex.Pattern VARIANT_PATTERN =
            java.util.regex.Pattern.compile(
                    "[a-z][a-zA-Z0-9-]{0,31}");
    private static final java.util.regex.Pattern INTERNAL_PATH_PATTERN =
            java.util.regex.Pattern.compile(
                    "/?[A-Za-z0-9._~-]+(/[A-Za-z0-9._~-]+)*");

    /**
     * Parse + kiểm {@code layout.shell} fail-closed: enum/icon ngoài
     * registry, trường lạ, id/path trùng, path dành riêng, depth quá 3,
     * quá 200 node điều hướng / 12 mục header, thiếu label vi ở mục
     * cần nhãn, item thiếu targetKey, action path không phải đường
     * nội bộ an toàn, chuỗi quyền quá dài/sai dạng đều từ chối toàn bộ
     * lần lưu. {@code null} = chưa cấu hình shell (dữ liệu cũ).
     */
    public static WorkspaceAppShell
            parseShell(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw invalid("layout.shell must be an object");
        }
        requireOnlyFields(node, SHELL_FIELDS, "layout.shell");
        JsonNode version = node.get(WorkspaceAppFields.VERSION_FIELD);
        if (version != null && !version.isNull()
                && (!version.isIntegralNumber()
                        || version.intValue()
                                != com.example.spike.workspaceapp.domain
                                        .WorkspaceAppShell.VERSION)) {
            throw invalid("layout.shell.version must be "
                    + WorkspaceAppShell.VERSION);
        }
        java.util.Set<String> ids = new java.util.HashSet<>();
        java.util.Set<String> paths = new java.util.HashSet<>();
        java.util.List<com.example.spike.workspaceapp.domain
                .WorkspaceAppShell.ShellItem> header = new java.util.ArrayList<>();
        JsonNode headerNode = node.get(WorkspaceAppFields.HEADER);
        if (headerNode != null && !headerNode.isNull()) {
            if (!headerNode.isArray()) {
                throw invalid("layout.shell.header must be an array");
            }
            if (headerNode.size() > com.example.spike.workspaceapp.domain
                    .WorkspaceAppShell.MAX_HEADER_ITEMS) {
                throw invalid("layout.shell.header must have at most "
                        + com.example.spike.workspaceapp.domain
                                .WorkspaceAppShell.MAX_HEADER_ITEMS
                        + " items");
            }
            int index = 0;
            java.util.Set<String> singletonSeen = new java.util.HashSet<>();
            for (JsonNode item : headerNode) {
                var parsed = parseShellItem(item,
                        "layout.shell.header[" + index++ + "]", ids);
                // Singleton (logo/title/pageTitle/search/user) toi da 1:
                // FE da chan, backend la nguon su that khi goi API truc tiep.
                if (java.util.Set.of("logo", "title", "pageTitle",
                        "search", "user").contains(parsed.type())
                        && !singletonSeen.add(parsed.type())) {
                    throw invalid("layout.shell.header type '"
                            + parsed.type() + "' may appear at most once");
                }
                header.add(parsed);
            }
        }
        java.util.List<com.example.spike.workspaceapp.domain
                .WorkspaceAppShell.NavNode> navigation =
                new java.util.ArrayList<>();
        JsonNode navNode = node.get(WorkspaceAppFields.NAVIGATION);
        int[] count = {0};
        if (navNode != null && !navNode.isNull()) {
            if (!navNode.isArray()) {
                throw invalid("layout.shell.navigation must be an array");
            }
            int index = 0;
            for (JsonNode item : navNode) {
                navigation.add(parseNavNode(item,
                        "layout.shell.navigation[" + index++ + "]",
                        1, ids, paths, count));
            }
        }
        String navigationMode = textField(node,
                WorkspaceAppFields.NAVIGATION_MODE, "layout.shell");
        if (navigationMode == null) {
            navigationMode = WorkspaceAppShell.NAVIGATION_MENU;
        }
        if (!WorkspaceAppShell.NAVIGATION_MODES
                .contains(navigationMode)) {
            throw invalid("layout.shell.navigationMode must be one of "
                    + WorkspaceAppShell.NAVIGATION_MODES);
        }
        return new WorkspaceAppShell(
                WorkspaceAppShell.VERSION,
                header, navigation, navigationMode,
                parseAppearance(node.get(WorkspaceAppFields.APPEARANCE)));
    }

    private static WorkspaceAppShell.Appearance parseAppearance(
            JsonNode node) {
        if (node == null || node.isNull()) {
            return WorkspaceAppShell.Appearance.DEFAULT;
        }
        if (!node.isObject()) {
            throw invalid("layout.shell.appearance must be an object");
        }
        requireOnlyFields(node, APPEARANCE_FIELDS,
                "layout.shell.appearance");
        String accent = textField(node, WorkspaceAppFields.ACCENT_COLOR,
                "layout.shell.appearance");
        if (accent != null && !accent.matches("#[0-9a-fA-F]{6}")) {
            throw invalid("layout.shell.appearance.accentColor"
                    + " must be #rrggbb");
        }
        var d = WorkspaceAppShell.Appearance.DEFAULT;
        return new WorkspaceAppShell.Appearance(
                boolField(node, WorkspaceAppFields.APPBAR_STICKY,
                        d.appbarSticky(), "layout.shell.appearance"),
                accent,
                boolField(node, WorkspaceAppFields.SIDEBAR_COLLAPSIBLE,
                        d.sidebarCollapsible(), "layout.shell.appearance"),
                boolField(node, WorkspaceAppFields.SIDEBAR_SHOW_ICONS,
                        d.sidebarShowIcons(), "layout.shell.appearance"),
                boolField(node, WorkspaceAppFields.SIDEBAR_SHOW_BADGES,
                        d.sidebarShowBadges(), "layout.shell.appearance"),
                boolField(node, WorkspaceAppFields.SIDEBAR_GROUPED,
                        d.sidebarGrouped(), "layout.shell.appearance"));
    }

    private static WorkspaceAppShell.ShellItem parseShellItem(JsonNode item, String at,
                                      java.util.Set<String> ids) {
        if (item == null || !item.isObject()) {
            throw invalid(at + " must be an object");
        }
        requireOnlyFields(item, SHELL_ITEM_FIELDS, at);
        String id = requireId(item, at, ids);
        String type = requireEnum(item, WorkspaceAppFields.TYPE, at,
                WorkspaceAppShell.HEADER_TYPES);
        var label = parseShellLabel(item.get(WorkspaceAppFields.LABEL),
                at, "button".equals(type)
                        || "iconButton".equals(type));
        String icon = textField(item, WorkspaceAppFields.ICON, at);
        if (icon != null) {
            requireIcon(icon, at + ".icon");
        }
        var action = parseShellAction(item.get(WorkspaceAppFields.ACTION),
                at);
        if (action == null
                && ("button".equals(type) || "iconButton".equals(type))) {
            throw invalid(at + ".action is required for " + type);
        }
        if (("divider".equals(type) || "spacer".equals(type))
                && action != null) {
            throw invalid(at + ".action is not allowed for " + type);
        }
        String badge = parseBadge(item, at);
        if (("divider".equals(type) || "spacer".equals(type))
                && !WorkspaceAppShell.BADGE_NONE.equals(badge)) {
            throw invalid(at + ".badge is not allowed for " + type);
        }
        String variant = textField(item, WorkspaceAppFields.VARIANT, at);
        if (variant != null
                && !VARIANT_PATTERN.matcher(variant).matches()) {
            throw invalid(at + ".variant has an unsupported form");
        }
        String logoUrl = textField(item, WorkspaceAppFields.LOGO_URL, at);
        if (logoUrl != null && (!"logo".equals(type)
                || logoUrl.length() > 700_000
                || !(logoUrl.startsWith("data:image/png;base64,")
                || logoUrl.startsWith("data:image/jpeg;base64,")
                || logoUrl.startsWith("data:image/gif;base64,")
                || logoUrl.startsWith("https://")
                || logoUrl.matches(
                        "/api/workspace-apps/[A-Za-z0-9._~-]+/logo")))) {
            throw invalid(at + ".logoUrl must be a logo image data URI"
                    + " or https URL up to 700000 chars");
        }
        return new WorkspaceAppShell.ShellItem(id, type, label, icon, action,
                        badge,
                        parseAccess(item, WorkspaceAppFields.ACCESS_GROUPS,
                                at, GROUP_PATTERN),
                        parseAccess(item,
                                WorkspaceAppFields.ACCESS_PERMISSIONS,
                                at, PERMISSION_PATTERN),
                        variant, logoUrl);
    }

    private static WorkspaceAppShell.Action parseShellAction(JsonNode node, String at) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw invalid(at + ".action must be an object");
        }
        requireOnlyFields(node, SHELL_ACTION_FIELDS, at + ".action");
        String kind = requireEnum(node, WorkspaceAppFields.KIND,
                at + ".action",
                WorkspaceAppShell.ACTION_KINDS);
        String path = textField(node, WorkspaceAppFields.PATH,
                at + ".action");
        String targetKey = textField(node, WorkspaceAppFields.TARGET_KEY,
                at + ".action");
        if (path != null) {
            requireInternalPath(path, at + ".action.path");
        }
        if (targetKey != null
                && !TARGET_KEY_PATTERN.matcher(targetKey).matches()) {
            throw invalid(at + ".action.targetKey has an unsupported form");
        }
        if ("navigate".equals(kind) && path == null) {
            throw invalid(at + ".action.path is required for navigate");
        }
        if (("createCase".equals(kind) || "customEvent".equals(kind))
                && targetKey == null) {
            throw invalid(at + ".action.targetKey is required for " + kind);
        }
        return new WorkspaceAppShell.Action(kind, path, targetKey);
    }

    private static WorkspaceAppShell.NavNode parseNavNode(JsonNode item, String at, int depth,
                                  java.util.Set<String> ids,
                                  java.util.Set<String> paths, int[] count) {
        if (depth > com.example.spike.workspaceapp.domain
                .WorkspaceAppShell.MAX_DEPTH) {
            throw invalid(at + " exceeds the maximum navigation depth "
                    + WorkspaceAppShell.MAX_DEPTH);
        }
        if (++count[0] > com.example.spike.workspaceapp.domain
                .WorkspaceAppShell.MAX_NAV_NODES) {
            throw invalid("layout.shell.navigation must have at most "
                    + WorkspaceAppShell.MAX_NAV_NODES + " nodes");
        }
        if (item == null || !item.isObject()) {
            throw invalid(at + " must be an object");
        }
        requireOnlyFields(item, NAV_NODE_FIELDS, at);
        String id = requireId(item, at, ids);
        String type = requireEnum(item, WorkspaceAppFields.TYPE, at,
                WorkspaceAppShell.NAV_TYPES);
        boolean isItem = "item".equals(type);
        boolean isGroup = "menu".equals(type) || "submenu".equals(type);
        // Cap theo loai (khop FE validateShell): menu chi cap 1,
        // submenu chi trong menu (cap 2); item/divider cap 1-3.
        if ("menu".equals(type) && depth != 1) {
            throw invalid(at + ".type 'menu' is only allowed at depth 1");
        }
        if ("submenu".equals(type) && depth != 2) {
            throw invalid(at
                    + ".type 'submenu' is only allowed at depth 2");
        }
        var label = parseShellLabel(item.get(WorkspaceAppFields.LABEL),
                at, isItem || isGroup);
        String icon = textField(item, WorkspaceAppFields.ICON, at);
        if (icon != null) {
            requireIcon(icon, at + ".icon");
        }
        String path = textField(item, WorkspaceAppFields.PATH, at);
        String targetKind = textField(item, WorkspaceAppFields.TARGET_KIND,
                at);
        String targetKey = textField(item, WorkspaceAppFields.TARGET_KEY,
                at);
        String targetId = textField(item, WorkspaceAppFields.TARGET_ID,
                at);
        Integer targetVersion = parseTargetVersion(item, at);
        var binding = parseBinding(item.get(WorkspaceAppFields.BINDING),
                at, targetKind);
        if (isItem) {
            if (path == null) {
                throw invalid(at + ".path is required for item");
            }
            requireUrlSegment(path, at + ".path");
            if (!paths.add(path)) {
                throw invalid(at + ".path '" + path
                        + "' is used twice in this app");
            }
            if (targetKind == null || !WorkspaceAppShell.TARGET_KINDS
                    .contains(targetKind)) {
                throw invalid(at + ".targetKind must be one of "
                        + com.example.spike.workspaceapp.domain
                                .WorkspaceAppShell.TARGET_KINDS);
            }
            if (targetKey == null) {
                throw invalid(at + ".targetKey is required for item");
            }
            if (!TARGET_KEY_PATTERN.matcher(targetKey).matches()) {
                throw invalid(at + ".targetKey has an unsupported form");
            }
            if (targetId != null
                    && !TARGET_KEY_PATTERN.matcher(targetId).matches()) {
                throw invalid(at + ".targetId has an unsupported form");
            }
        } else {
            if (targetKind != null || targetKey != null
                    || targetId != null || targetVersion != null
                    || binding != null) {
                throw invalid(at + ".targetKind/targetKey/targetId/"
                        + "targetVersion/binding are only for item");
            }
            if (path != null) {
                // Nhóm/divider không mở trang: path nếu gửi vẫn phải
                // hợp lệ và duy nhất, tránh hai nguồn sự thật về route.
                requireUrlSegment(path, at + ".path");
                if (!paths.add(path)) {
                    throw invalid(at + ".path '" + path
                            + "' is used twice in this app");
                }
            }
        }
        java.util.List<com.example.spike.workspaceapp.domain
                .WorkspaceAppShell.NavNode> children =
                new java.util.ArrayList<>();
        JsonNode childrenNode = item.get(WorkspaceAppFields.CHILDREN);
        if (childrenNode != null && !childrenNode.isNull()) {
            if (!childrenNode.isArray()) {
                throw invalid(at + ".children must be an array");
            }
            if (!childrenNode.isEmpty() && !isGroup) {
                throw invalid(at + ".children are only for menu/submenu");
            }
            int index = 0;
            for (JsonNode child : childrenNode) {
                children.add(parseNavNode(child,
                        at + ".children[" + index++ + "]", depth + 1,
                        ids, paths, count));
            }
        }
        String badge = parseBadge(item, at);
        if ("divider".equals(type)
                && !WorkspaceAppShell.BADGE_NONE.equals(badge)) {
            throw invalid(at + ".badge is not allowed for divider");
        }
        return new WorkspaceAppShell.NavNode(id, type, label, icon, path, targetKind, targetKey,
                        badge,
                        parseAccess(item, WorkspaceAppFields.ACCESS_GROUPS,
                                at, GROUP_PATTERN),
                        parseAccess(item,
                                WorkspaceAppFields.ACCESS_PERMISSIONS,
                                at, PERMISSION_PATTERN),
                        boolField(item, WorkspaceAppFields.HIDDEN, false, at),
                        children, targetId, targetVersion, binding);
    }

    /** targetVersion: vắng/null = mới nhất; có mặt phải là số >= 1. */
    private static Integer parseTargetVersion(JsonNode item, String at) {
        JsonNode node = item.get(WorkspaceAppFields.TARGET_VERSION);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || node.intValue() < 1
                || node.intValue() > 100000) {
            throw invalid(at + ".targetVersion must be an integer >= 1"
                    + " or null for latest");
        }
        return node.intValue();
    }

    private static WorkspaceAppShell.TargetRef parseTargetRef(
            JsonNode node, String at, String nodeTargetKind,
            Set<String> fields) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw invalid(at + " must be an object");
        }
        requireOnlyFields(node, fields, at);
        String kind = textField(node, WorkspaceAppFields.TARGET_KIND, at);
        if (kind != null && !WorkspaceAppShell.TARGET_KINDS.contains(kind)) {
            throw invalid(at + ".targetKind must be one of "
                    + WorkspaceAppShell.TARGET_KINDS);
        }
        // Xung đột loại: placeholder một loại không được trỏ đích loại
        // khác qua rule/fallback (runtime sẽ mở sai bề mặt).
        if (kind != null && nodeTargetKind != null
                && !kind.equals(nodeTargetKind)) {
            throw invalid(at + ".targetKind '" + kind
                    + "' conflicts with placeholder targetKind '"
                    + nodeTargetKind + "'");
        }
        String id = textField(node, WorkspaceAppFields.TARGET_ID, at);
        String key = textField(node, WorkspaceAppFields.TARGET_KEY, at);
        if (id != null && !TARGET_KEY_PATTERN.matcher(id).matches()) {
            throw invalid(at + ".targetId has an unsupported form");
        }
        if (key != null && !TARGET_KEY_PATTERN.matcher(key).matches()) {
            throw invalid(at + ".targetKey has an unsupported form");
        }
        if (id == null && key == null) {
            throw invalid(at + " requires targetId or targetKey");
        }
        return new WorkspaceAppShell.TargetRef(
                kind == null ? nodeTargetKind : kind, id, key,
                parseTargetVersion(node, at));
    }

    /**
     * Binding placeholder: static không luật; dynamic bắt buộc >= 1
     * luật, tối đa {@code MAX_BINDING_RULES}, hai luật cùng
     * (subjectType, subjectId) là xung đột và bị từ chối toàn bộ lần
     * lưu thay vì chọn lặng một luật.
     */
    private static WorkspaceAppShell.PlaceholderBinding parseBinding(
            JsonNode node, String at, String nodeTargetKind) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw invalid(at + ".binding must be an object");
        }
        requireOnlyFields(node, BINDING_FIELDS, at + ".binding");
        String mode = textField(node, WorkspaceAppFields.MODE,
                at + ".binding");
        if (mode == null) {
            mode = "static";
        }
        if (!WorkspaceAppShell.BINDING_MODES.contains(mode)) {
            throw invalid(at + ".binding.mode must be one of "
                    + WorkspaceAppShell.BINDING_MODES);
        }
        JsonNode rulesNode = node.get(WorkspaceAppFields.RULES);
        java.util.List<WorkspaceAppShell.BindingRule> rules =
                new java.util.ArrayList<>();
        if (rulesNode != null && !rulesNode.isNull()) {
            if (!rulesNode.isArray()) {
                throw invalid(at + ".binding.rules must be an array");
            }
            if (rulesNode.size() > WorkspaceAppShell.MAX_BINDING_RULES) {
                throw invalid(at + ".binding.rules must have at most "
                        + WorkspaceAppShell.MAX_BINDING_RULES + " rules");
            }
            java.util.Set<String> subjects = new java.util.HashSet<>();
            int index = 0;
            for (JsonNode rule : rulesNode) {
                String rat = at + ".binding.rules[" + index++ + "]";
                if (!rule.isObject()) {
                    throw invalid(rat + " must be an object");
                }
                requireOnlyFields(rule, BINDING_RULE_FIELDS, rat);
                String subjectType = textField(rule,
                        WorkspaceAppFields.SUBJECT_TYPE, rat);
                if (subjectType == null
                        || !WorkspaceAppShell.BINDING_SUBJECT_TYPES
                                .contains(subjectType)) {
                    throw invalid(rat + ".subjectType must be one of "
                            + WorkspaceAppShell.BINDING_SUBJECT_TYPES);
                }
                String subjectId = textField(rule,
                        WorkspaceAppFields.SUBJECT_ID, rat);
                if (subjectId == null
                        || !TARGET_KEY_PATTERN.matcher(subjectId)
                                .matches()) {
                    throw invalid(rat
                            + ".subjectId has an unsupported form");
                }
                if (!subjects.add(subjectType + ":" + subjectId)) {
                    throw invalid(rat + " conflicts with an earlier"
                            + " binding rule for " + subjectType + " '"
                            + subjectId + "'");
                }
                var target = parseTargetRef(rule, rat, nodeTargetKind,
                        BINDING_RULE_FIELDS);
                rules.add(new WorkspaceAppShell.BindingRule(
                        subjectType, subjectId, target));
            }
        }
        if ("dynamic".equals(mode) && rules.isEmpty()) {
            throw invalid(at + ".binding.rules is required for"
                    + " dynamic binding");
        }
        if ("static".equals(mode) && !rules.isEmpty()) {
            throw invalid(at + ".binding.rules are only for"
                    + " dynamic binding");
        }
        var fallback = parseTargetRef(
                node.get(WorkspaceAppFields.FALLBACK),
                at + ".binding.fallback", nodeTargetKind,
                TARGET_REF_FIELDS);
        return new WorkspaceAppShell.PlaceholderBinding(
                mode, rules, fallback);
    }

    private static String requireId(JsonNode item, String at,
                                    java.util.Set<String> ids) {
        String id = textField(item, WorkspaceAppFields.ID, at);
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw invalid(at + ".id is required and must match "
                    + ID_PATTERN.pattern());
        }
        if (!ids.add(id)) {
            throw invalid(at + ".id '" + id + "' is used twice in the shell");
        }
        return id;
    }

    private static String requireEnum(JsonNode item, String field, String at,
                                      Set<String> allowed) {
        String value = textField(item, field, at);
        if (value == null || !allowed.contains(value)) {
            throw invalid(at + "." + field + " must be one of " + allowed);
        }
        return value;
    }

    private static String parseBadge(JsonNode item, String at) {
        String badge = textField(item, WorkspaceAppFields.BADGE, at);
        if (badge == null) {
            return WorkspaceAppShell.BADGE_NONE;
        }
        if (!WorkspaceAppShell.BADGES
                .contains(badge)) {
            throw invalid(at + ".badge must be one of "
                    + WorkspaceAppShell.BADGES);
        }
        return badge;
    }

    private static WorkspaceAppShell.Label parseShellLabel(JsonNode node, String at,
                                   boolean viRequired) {
        if (node == null || node.isNull()) {
            if (viRequired) {
                throw invalid(at + ".label.vi is required");
            }
            return new com.example.spike.workspaceapp.domain
                    .WorkspaceAppShell.Label(null, null);
        }
        if (!node.isObject()) {
            throw invalid(at + ".label must be an object");
        }
        requireOnlyFields(node, LOCALIZED_FIELDS, at + ".label");
        String vi = textField(node, WorkspaceAppFields.VI, at + ".label");
        String en = textField(node, WorkspaceAppFields.EN, at + ".label");
        if (viRequired && vi == null) {
            throw invalid(at + ".label.vi is required");
        }
        requireLength(vi, WorkspaceAppDefaults.MAX_LABEL_LENGTH,
                at + ".label.vi");
        requireLength(en, WorkspaceAppDefaults.MAX_LABEL_LENGTH,
                at + ".label.en");
        return new WorkspaceAppShell.Label(vi, en);
    }

    private static java.util.List<String> parseAccess(
            JsonNode item, String field, String at,
            java.util.regex.Pattern pattern) {
        JsonNode node = item.get(field);
        if (node == null || node.isNull()) {
            return java.util.List.of();
        }
        if (!node.isArray()) {
            throw invalid(at + "." + field + " must be an array of strings");
        }
        if (node.size() > com.example.spike.workspaceapp.domain
                .WorkspaceAppShell.MAX_ACCESS_ENTRIES) {
            throw invalid(at + "." + field + " must have at most "
                    + WorkspaceAppShell.MAX_ACCESS_ENTRIES
                    + " entries");
        }
        java.util.List<String> result = new java.util.ArrayList<>();
        for (JsonNode entry : node) {
            if (!entry.isString() || entry.asString().isBlank()) {
                throw invalid(at + "." + field
                        + " entries must be non-blank strings");
            }
            String value = entry.asString().trim();
            if (!pattern.matcher(value).matches()) {
                throw invalid(at + "." + field + " entry '" + value
                        + "' has an unsupported form");
            }
            if (!result.contains(value)) {
                result.add(value);
            }
        }
        return result;
    }

    /**
     * Đường nội bộ an toàn cho action navigate: không scheme, không
     * {@code //host}, không backslash/query/fragment, không đoạn
     * {@code ..}/{@code .}. Segment shell (tasks/work/...) được phép
     * vì đây là đích điều hướng nội bộ, không phải url của app/page.
     */
    static void requireInternalPath(String path, String field) {
        if (path.length() > 200
                || !INTERNAL_PATH_PATTERN.matcher(path).matches()) {
            throw invalid(field + " must be a safe internal path");
        }
        for (String segment : path.split("/")) {
            if (segment.equals("..") || segment.equals(".")) {
                throw invalid(field + " must be a safe internal path");
            }
        }
    }

    /** Path của các item page trong shell (đích landing hợp lệ). */
    static java.util.Set<String> shellPagePaths(WorkspaceAppShell shell) {
        java.util.Set<String> paths = new java.util.HashSet<>();
        for (WorkspaceAppShell.NavNode node : shell.navigation()) {
            collectPagePaths(node, paths);
        }
        return paths;
    }

    private static void collectPagePaths(WorkspaceAppShell.NavNode node,
                                         java.util.Set<String> paths) {
        if (node.isItem() && "page".equals(node.targetKind())) {
            paths.add(node.path());
        }
        for (WorkspaceAppShell.NavNode child : node.children()) {
            collectPagePaths(child, paths);
        }
    }
}
