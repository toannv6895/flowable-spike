package com.example.spike.workspaceapp.application;

import java.util.Set;

import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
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
            WorkspaceAppFields.LANDING_PAGE_URL);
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
        String landing = textField(node,
                WorkspaceAppFields.LANDING_PAGE_URL, "layout");
        if (landing != null
                && (pageUrlSegments == null
                        || !pageUrlSegments.contains(landing))) {
            throw invalid("layout.landingPageUrl '" + landing
                    + "' must be the urlSegment of a mounted page");
        }
        return new WorkspaceAppLayout(preset, width,
                boolField(node, WorkspaceAppFields.DEFAULT_COLLAPSED,
                        false, "layout"),
                showTitle,
                boolField(node, WorkspaceAppFields.SHOW_SEARCH,
                        false, "layout"),
                appKind, header, navigation, landing);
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
}
