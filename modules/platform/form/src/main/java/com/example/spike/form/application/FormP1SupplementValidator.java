package com.example.spike.form.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;

/**
 * P1 bổ sung: navigationBar/recordSummary/mediaViewer/operationsPanel.
 * Bốn type hợp nhất (breadcrumb/menu/filter chips; summary/persona/
 * related/activity; gallery/annotation/video/spreadsheet-view;
 * approval/bulk/jobs/versions/duplicates). Config đặt sai type, khoá
 * lạ, href/src ngoài allowlist và giá trị nộp ngoài danh sách khai
 * báo đều fail-closed. recordSummary display-only, nguồn thật qua
 * API bản ghi (tenant/RBAC/ABAC phía server), không vào payload.
 */
final class FormP1SupplementValidator {

    private static final Set<String> TYPES = Set.of(
            ComponentTypes.NAVIGATION_BAR, ComponentTypes.RECORD_SUMMARY,
            ComponentTypes.MEDIA_VIEWER, ComponentTypes.OPERATIONS_PANEL,
            ComponentTypes.COMMAND_BAR, ComponentTypes.SIDE_PANEL);
    private static final Set<String> BADGE_TONES = Set.of("neutral",
            "primary", "success", "warning", "danger");
    private static final Set<String> ICONS = Set.of("plus", "refresh",
            "search", "filter", "download", "upload", "print", "check",
            "close", "edit", "delete", "more", "settings", "home",
            "file", "menu");
    private static final Pattern ID =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$");
    private static final Pattern KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]{0,63}$");
    private static final Pattern HREF =
            Pattern.compile("^#/[A-Za-z0-9/_?&=%.,:;-]*$");
    private static final Pattern MEDIA_SRC = Pattern.compile(
            "^(data:(image/(png|jpeg|gif|webp|svg\\+xml)"
                    + "|video/(mp4|webm));base64,[A-Za-z0-9+/=]+"
                    + "|/api/(files|media|content|attachments)"
                    + "/[A-Za-z0-9/_?&=%.,:;-]+)$");

    private FormP1SupplementValidator() {
    }

    static boolean isInput(String type) {
        return ComponentTypes.NAVIGATION_BAR.equals(type)
                || ComponentTypes.MEDIA_VIEWER.equals(type)
                || ComponentTypes.OPERATIONS_PANEL.equals(type);
    }

    static boolean isSupplement(String type) {
        return TYPES.contains(type);
    }

    static void validateDefinition(JsonNode component, String type,
                                   List<ValidationProblem> problems) {
        for (String field : TYPES) {
            if (!field.equals(type) && component.hasNonNull(field)) {
                invalid(problems, field + " config is only allowed on "
                        + field + " components");
            }
        }
        switch (type == null ? "" : type) {
            case ComponentTypes.NAVIGATION_BAR ->
                    validateNavigation(component, problems);
            case ComponentTypes.RECORD_SUMMARY ->
                    validateSummary(component, problems);
            case ComponentTypes.MEDIA_VIEWER ->
                    validateMedia(component, problems);
            case ComponentTypes.OPERATIONS_PANEL ->
                    validateOperations(component, problems);
            case ComponentTypes.COMMAND_BAR ->
                    validateCommandBar(component, problems);
            case ComponentTypes.SIDE_PANEL ->
                    validateSidePanel(component, problems);
            default -> {
            }
        }
    }

    /** Giá trị nộp: null = hợp lệ (đã chuẩn hoá), khác null = lỗi. */
    static String checkValue(JsonNode component, String type, JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        return switch (type == null ? "" : type) {
            case ComponentTypes.NAVIGATION_BAR ->
                    checkSelection(component, ComponentTypes.NAVIGATION_BAR,
                            value, true);
            case ComponentTypes.OPERATIONS_PANEL ->
                    checkSelection(component, ComponentTypes.OPERATIONS_PANEL,
                            value, false);
            case ComponentTypes.MEDIA_VIEWER -> checkAnnotations(component, value);
            case ComponentTypes.RECORD_SUMMARY ->
                    "recordSummary is display-only";
            case ComponentTypes.COMMAND_BAR ->
                    "commandBar is display-only";
            case ComponentTypes.SIDE_PANEL ->
                    "sidePanel is display-only";
            default -> null;
        };
    }

    private static String checkSelection(JsonNode component, String field,
                                         JsonNode value,
                                         boolean respectDisabled) {
        if (!value.isArray() || value.size() > 200) {
            return field + " value must be an array of item ids";
        }
        JsonNode cfg = component.get(field);
        String mode = cfg == null ? null : text(cfg, "mode");
        boolean selectable = ComponentTypes.NAVIGATION_BAR.equals(field)
                ? !"breadcrumb".equals(mode)
                : cfg != null && cfg.path("selectable").asBoolean(false)
                        && !"approval".equals(mode)
                        && !"versions".equals(mode);
        if (!selectable && !value.isEmpty()) {
            return field + " is display-only in this mode";
        }
        Set<String> allowed = new HashSet<>();
        JsonNode items = cfg == null ? null : cfg.get("items");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                String id = text(item, "id");
                boolean disabled = item.path("disabled").asBoolean(false);
                if (id != null && (!respectDisabled || !disabled)) {
                    allowed.add(id);
                }
            }
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode entry : value) {
            if (!entry.isString() || !allowed.contains(entry.asString())
                    || !seen.add(entry.asString())) {
                return field + " value contains unknown or duplicate id";
            }
        }
        boolean multi = cfg != null
                && (cfg.path("multiSelect").asBoolean(false)
                || cfg.path("selectable").asBoolean(false));
        if (ComponentTypes.NAVIGATION_BAR.equals(field) && !multi
                && value.size() > 1) {
            return field + " value allows a single selection";
        }
        return null;
    }

    private static String checkAnnotations(JsonNode component, JsonNode value) {
        if (!value.isArray()) {
            return "mediaViewer value must be an array of annotations";
        }
        JsonNode cfg = component.get(ComponentTypes.MEDIA_VIEWER);
        if ((cfg == null || !cfg.path("allowAnnotate").asBoolean(false))
                && !value.isEmpty()) {
            return "mediaViewer annotations are not enabled";
        }
        int max = cfg == null ? 50 : cfg.path("maxAnnotations").asInt(50);
        if (value.size() > Math.min(200, Math.max(0, max))) {
            return "mediaViewer annotations exceed maxAnnotations";
        }
        Set<String> mediaIds = new HashSet<>();
        JsonNode items = cfg == null ? null : cfg.get("items");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                String id = text(item, "id");
                if (id != null) {
                    mediaIds.add(id);
                }
            }
        }
        Set<String> seen = new HashSet<>();
        Set<String> keys = Set.of("id", "mediaId", "x", "y", "text");
        for (JsonNode note : value) {
            if (!note.isObject()) {
                return "mediaViewer annotation must be an object";
            }
            for (var entry : note.properties()) {
                if (!keys.contains(entry.getKey())) {
                    return "mediaViewer annotation has unknown field "
                            + entry.getKey();
                }
            }
            String id = text(note, "id");
            String mediaId = text(note, "mediaId");
            String text = text(note, "text");
            JsonNode x = note.get("x");
            JsonNode y = note.get("y");
            if (id == null || !ID.matcher(id).matches() || !seen.add(id)
                    || mediaId == null || !mediaIds.contains(mediaId)
                    || x == null || !x.isNumber()
                    || x.doubleValue() < 0 || x.doubleValue() > 100
                    || y == null || !y.isNumber()
                    || y.doubleValue() < 0 || y.doubleValue() > 100
                    || text == null || text.isBlank() || text.length() > 500) {
                return "mediaViewer annotation is invalid";
            }
        }
        return null;
    }

    private static void validateNavigation(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ComponentTypes.NAVIGATION_BAR,
                Set.of("mode", "orientation", "variant", "items",
                        "maxVisible", "multiSelect", "clearable",
                        "activeId", "collapsible", "defaultCollapsed"),
                problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "mode", Set.of("breadcrumb", "menu", "filters",
                "tabs", "rail"), ComponentTypes.NAVIGATION_BAR, problems);
        enumOk(cfg, "variant", Set.of("breadcrumb", "menu", "chips",
                "tabs", "rail"), ComponentTypes.NAVIGATION_BAR, problems);
        enumOk(cfg, "orientation", Set.of("horizontal", "vertical"),
                ComponentTypes.NAVIGATION_BAR, problems);
        intRange(cfg, "maxVisible", 1, 20,
                ComponentTypes.NAVIGATION_BAR, problems);
        boolOk(cfg, "multiSelect", ComponentTypes.NAVIGATION_BAR, problems);
        boolOk(cfg, "clearable", ComponentTypes.NAVIGATION_BAR, problems);
        boolOk(cfg, "collapsible", ComponentTypes.NAVIGATION_BAR, problems);
        boolOk(cfg, "defaultCollapsed", ComponentTypes.NAVIGATION_BAR,
                problems);
        textOk(cfg, "activeId", 64, ComponentTypes.NAVIGATION_BAR, problems);
        for (JsonNode item : items(cfg, "items", 100,
                ComponentTypes.NAVIGATION_BAR, problems)) {
            validateNavigationItem(item, 1, problems);
        }
        for (JsonNode item : List.<JsonNode>of()) {
            keysOk(item, Set.of("id", "label", "href", "badge", "disabled",
                    "danger"), "navigationBar item", problems);
            labelOk(item, "navigationBar item", problems);
            boolOk(item, "disabled", "navigationBar item", problems);
            boolOk(item, "danger", "navigationBar item", problems);
            if (item.hasNonNull("badge")
                    && !localized(item.get("badge"))
                    && !(item.get("badge").isNumber()
                    && item.get("badge").doubleValue() >= 0
                    && item.get("badge").doubleValue() <= 9999)) {
                invalid(problems, "navigationBar badge is invalid");
            }
            String href = text(item, "href");
            if (item.hasNonNull("href")
                    && (href == null || (!href.isEmpty()
                    && !HREF.matcher(href).matches()))) {
                invalid(problems,
                        "navigationBar href must be an internal hash route");
            }
        }
    }

    private static void validateSummary(JsonNode component,
                                        List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ComponentTypes.RECORD_SUMMARY,
                Set.of("sourceTypeKey", "sourceIdVariable", "titleField",
                        "statusField", "fields", "people", "rating",
                        "progress", "related", "activity", "maxPeople"),
                problems);
        if (cfg == null) {
            return;
        }
        for (String key : List.of("sourceTypeKey", "sourceIdVariable",
                "titleField", "statusField")) {
            String value = text(cfg, key);
            if (cfg.hasNonNull(key)
                    && (value == null || !KEY.matcher(value).matches())) {
                invalid(problems, "recordSummary " + key + " is invalid");
            }
        }
        numberRange(cfg, "rating", 0, 5,
                ComponentTypes.RECORD_SUMMARY, problems);
        numberRange(cfg, "progress", 0, 100,
                ComponentTypes.RECORD_SUMMARY, problems);
        intRange(cfg, "maxPeople", 1, 20,
                ComponentTypes.RECORD_SUMMARY, problems);
        JsonNode fields = cfg.get("fields");
        if (fields != null && !fields.isNull()) {
            if (!fields.isArray() || fields.size() > 50) {
                invalid(problems,
                        "recordSummary fields must be an array of at most 50");
            } else {
                for (JsonNode field : fields) {
                    keysOk(field, Set.of("key", "label", "value"),
                            "recordSummary field", problems);
                    String key = text(field, "key");
                    if (key == null || !KEY.matcher(key).matches()) {
                        invalid(problems,
                                "recordSummary field key is invalid");
                    }
                    labelOk(field, "recordSummary field", problems);
                    textOk(field, "value", 500, "recordSummary field",
                            problems);
                }
            }
        }
        for (JsonNode person : items(cfg, "people", 100,
                "recordSummary.people", problems)) {
            keysOk(person, Set.of("id", "name", "role", "presence"),
                    "recordSummary person", problems);
            if (!localized(person.get("name"))) {
                invalid(problems, "recordSummary person name is required");
            }
            enumOk(person, "presence", Set.of("online", "away", "offline"),
                    "recordSummary person", problems);
            if (person.hasNonNull("role")
                    && !localized(person.get("role"))) {
                invalid(problems, "recordSummary person role is invalid");
            }
        }
        for (JsonNode item : items(cfg, "related", 100,
                "recordSummary.related", problems)) {
            keysOk(item, Set.of("id", "label", "status"),
                    "recordSummary related", problems);
            labelOk(item, "recordSummary related", problems);
            if (item.hasNonNull("status")
                    && !localized(item.get("status"))) {
                invalid(problems, "recordSummary related status is invalid");
            }
        }
        for (JsonNode item : items(cfg, "activity", 200,
                "recordSummary.activity", problems)) {
            keysOk(item, Set.of("id", "label", "at"),
                    "recordSummary activity", problems);
            labelOk(item, "recordSummary activity", problems);
            textOk(item, "at", 64, "recordSummary activity", problems);
        }
    }

    private static void validateMedia(JsonNode component,
                                      List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ComponentTypes.MEDIA_VIEWER,
                Set.of("layout", "items", "allowAnnotate", "maxAnnotations"),
                problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "layout", Set.of("gallery", "single", "spreadsheet"),
                ComponentTypes.MEDIA_VIEWER, problems);
        boolOk(cfg, "allowAnnotate", ComponentTypes.MEDIA_VIEWER, problems);
        intRange(cfg, "maxAnnotations", 0, 200,
                ComponentTypes.MEDIA_VIEWER, problems);
        long totalSrc = 0;
        long totalCells = 0;
        for (JsonNode item : items(cfg, "items", 100,
                ComponentTypes.MEDIA_VIEWER, problems)) {
            keysOk(item, Set.of("id", "kind", "title", "src", "rows"),
                    "mediaViewer item", problems);
            enumOk(item, "kind",
                    Set.of("image", "video", "spreadsheet", "document"),
                    "mediaViewer item", problems);
            if (!localized(item.get("title"))) {
                invalid(problems, "mediaViewer item title is required");
            }
            String src = text(item, "src");
            totalSrc += src == null ? 0 : src.length();
            if (item.hasNonNull("src")
                    && (src == null || src.length() > 2_000_000
                    || !MEDIA_SRC.matcher(src).matches())) {
                invalid(problems,
                        "mediaViewer src must be data media or /api path");
            }
            JsonNode rows = item.get("rows");
            if (rows != null && !rows.isNull()) {
                boolean bad = !rows.isArray() || rows.size() > 200;
                if (!bad) {
                    for (JsonNode row : rows) {
                        if (!row.isArray() || row.size() > 30) {
                            bad = true;
                            break;
                        }
                        totalCells += row.size();
                        for (JsonNode cell : row) {
                            if (!cell.isString()
                                    || cell.asString().length() > 500) {
                                bad = true;
                                break;
                            }
                        }
                    }
                }
                if (bad) {
                    invalid(problems, "mediaViewer rows are invalid");
                }
            }
        }
        if (totalSrc > 2_000_000) {
            invalid(problems,
                    "mediaViewer src total exceeds 2000000 characters");
        }
        if (totalCells > 10_000) {
            invalid(problems, "mediaViewer rows exceed 10000 cells");
        }
    }

    private static void validateOperations(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ComponentTypes.OPERATIONS_PANEL,
                Set.of("mode", "items", "selectable", "maxVisible",
                        "approvalBindingKey", "recordIdVariable"),
                problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "mode",
                Set.of("approval", "bulk", "jobs", "versions", "duplicates"),
                ComponentTypes.OPERATIONS_PANEL, problems);
        boolOk(cfg, "selectable", ComponentTypes.OPERATIONS_PANEL, problems);
        textOk(cfg, "approvalBindingKey", 128,
                ComponentTypes.OPERATIONS_PANEL, problems);
        textOk(cfg, "recordIdVariable", 128,
                ComponentTypes.OPERATIONS_PANEL, problems);
        intRange(cfg, "maxVisible", 1, 100,
                ComponentTypes.OPERATIONS_PANEL, problems);
        for (JsonNode item : items(cfg, "items", 500,
                ComponentTypes.OPERATIONS_PANEL, problems)) {
            keysOk(item, Set.of("id", "label", "status", "detail",
                    "progress", "version", "fingerprint"),
                    "operationsPanel item", problems);
            labelOk(item, "operationsPanel item", problems);
            enumOk(item, "status", Set.of("pending", "running", "done",
                    "failed", "approved", "rejected"),
                    "operationsPanel item", problems);
            numberRange(item, "progress", 0, 100,
                    "operationsPanel item", problems);
            if (item.hasNonNull("detail")
                    && !localized(item.get("detail"))) {
                invalid(problems, "operationsPanel detail is invalid");
            }
            textOk(item, "version", 64, "operationsPanel item", problems);
            textOk(item, "fingerprint", 256, "operationsPanel item",
                    problems);
        }
    }


    private static void validateNavigationItem(JsonNode item, int depth,
                                               List<ValidationProblem> problems) {
        if (depth > 2) {
            invalid(problems, "navigationBar children depth exceeds 2");
            return;
        }
        keysOk(item, Set.of("id", "label", "href", "badge", "badgeTone",
                "disabled", "danger", "icon", "permissionGroups",
                "children"), "navigationBar item", problems);
        enumOk(item, "badgeTone", BADGE_TONES, "navigationBar item",
                problems);
        labelOk(item, "navigationBar item", problems);
        boolOk(item, "disabled", "navigationBar item", problems);
        boolOk(item, "danger", "navigationBar item", problems);
        enumOk(item, "icon", ICONS, "navigationBar item", problems);
        groupsOk(item, "navigationBar item", problems);
        if (item.hasNonNull("badge") && !localized(item.get("badge"))
                && !(item.get("badge").isNumber()
                && item.get("badge").doubleValue() >= 0
                && item.get("badge").doubleValue() <= 9999)) {
            invalid(problems, "navigationBar badge is invalid");
        }
        String href = text(item, "href");
        if (item.hasNonNull("href") && (href == null
                || (!href.isEmpty() && !HREF.matcher(href).matches()))) {
            invalid(problems,
                    "navigationBar href must be an internal hash route");
        }
        JsonNode children = item.get("children");
        if (children != null && !children.isNull()) {
            if (!children.isArray() || children.size() > 50) {
                invalid(problems, "navigationBar children are invalid");
            } else {
                for (JsonNode child : children) {
                    if (child.isObject()) {
                        validateNavigationItem(child, depth + 1, problems);
                    } else {
                        invalid(problems,
                                "navigationBar child must be an object");
                    }
                }
            }
        }
    }

    private static void validateCommandBar(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ComponentTypes.COMMAND_BAR,
                Set.of("variant", "position", "items", "maxVisible",
                        "searchVariable"), problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "variant", Set.of("toolbar", "menu", "floating"),
                ComponentTypes.COMMAND_BAR, problems);
        enumOk(cfg, "position", Set.of("top", "inline", "sticky-top",
                "sticky-bottom"), ComponentTypes.COMMAND_BAR, problems);
        intRange(cfg, "maxVisible", 1, 20,
                ComponentTypes.COMMAND_BAR, problems);
        String searchVariable = text(cfg, "searchVariable");
        if (cfg.hasNonNull("searchVariable") && (searchVariable == null
                || !KEY.matcher(searchVariable).matches())) {
            invalid(problems, "commandBar searchVariable is invalid");
        }
        int[] primaries = {0};
        for (JsonNode item : items(cfg, "items", 100,
                ComponentTypes.COMMAND_BAR, problems)) {
            validateCommandItem(item, 1, primaries, problems);
        }
        if (primaries[0] > 1) {
            invalid(problems, "commandBar allows a single primary item");
        }
    }

    private static void validateCommandItem(JsonNode item, int depth,
                                            int[] primaries,
                                            List<ValidationProblem> problems) {
        if (depth > 2) {
            invalid(problems, "commandBar children depth exceeds 2");
            return;
        }
        keysOk(item, Set.of("id", "label", "kind", "icon", "action",
                "primary", "danger", "disabled", "disabledReason",
                "confirm", "badge", "badgeTone", "priority", "shortcut",
                "permissionGroups", "children"),
                "commandBar item", problems);
        enumOk(item, "badgeTone", BADGE_TONES, "commandBar item",
                problems);
        labelOk(item, "commandBar item", problems);
        enumOk(item, "kind", Set.of("action", "menu", "toggle",
                "separator", "search", "filter"),
                "commandBar item", problems);
        enumOk(item, "icon", ICONS, "commandBar item", problems);
        for (String field : List.of("primary", "danger", "disabled")) {
            boolOk(item, field, "commandBar item", problems);
        }
        if (item.path("primary").asBoolean(false)) {
            primaries[0]++;
        }
        intRange(item, "priority", -1000, 1000,
                "commandBar item", problems);
        textOk(item, "shortcut", 32, "commandBar item", problems);
        groupsOk(item, "commandBar item", problems);
        for (String field : List.of("disabledReason", "confirm", "badge")) {
            if (item.hasNonNull(field) && !localized(item.get(field))) {
                invalid(problems, "commandBar " + field + " is invalid");
            }
        }
        JsonNode action = item.get("action");
        if (action != null && !action.isNull()) {
            if (!action.isObject()) {
                invalid(problems, "commandBar action must be an object");
            } else {
                keysOk(action, Set.of("kind", "href", "eventName"),
                        "commandBar action", problems);
                enumOk(action, "kind", Set.of("navigate", "refresh",
                        "customEvent"), "commandBar action", problems);
                String kind = text(action, "kind");
                if ("navigate".equals(kind)) {
                    String href = text(action, "href");
                    if (href == null || !HREF.matcher(href).matches()) {
                        invalid(problems, "commandBar href must be an "
                                + "internal hash route");
                    }
                }
                if ("customEvent".equals(kind)) {
                    String event = text(action, "eventName");
                    if (event == null || !KEY.matcher(event).matches()) {
                        invalid(problems,
                                "commandBar eventName is invalid");
                    }
                }
            }
        }
        JsonNode children = item.get("children");
        if (children != null && !children.isNull()) {
            if (!children.isArray() || children.size() > 50) {
                invalid(problems, "commandBar children are invalid");
            } else {
                for (JsonNode child : children) {
                    if (child.isObject()) {
                        validateCommandItem(child, depth + 1, primaries,
                                problems);
                    } else {
                        invalid(problems,
                                "commandBar child must be an object");
                    }
                }
            }
        }
    }

    private static void validateSidePanel(JsonNode component,
                                          List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ComponentTypes.SIDE_PANEL,
                Set.of("side", "width", "collapsible", "defaultOpen",
                        "sticky"), problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "side", Set.of("left", "right"),
                ComponentTypes.SIDE_PANEL, problems);
        intRange(cfg, "width", 180, 520,
                ComponentTypes.SIDE_PANEL, problems);
        for (String field : List.of("collapsible", "defaultOpen",
                "sticky")) {
            boolOk(cfg, field, ComponentTypes.SIDE_PANEL, problems);
        }
        JsonNode children = component.get("components");
        if (children != null && children.isArray()) {
            for (JsonNode child : children) {
                if (ComponentTypes.SIDE_PANEL.equals(text(child, "type"))) {
                    invalid(problems, "sidePanel cannot nest sidePanel");
                }
            }
        }
    }

    private static void groupsOk(JsonNode item, String name,
                                 List<ValidationProblem> problems) {
        JsonNode groups = item.get("permissionGroups");
        if (groups == null || groups.isNull()) {
            return;
        }
        if (!groups.isArray() || groups.size() > 50) {
            invalid(problems, name + " permissionGroups are invalid");
            return;
        }
        for (JsonNode group : groups) {
            if (!group.isString() || !KEY.matcher(group.asString()).matches()) {
                invalid(problems, name + " permissionGroups are invalid");
                return;
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private static void invalid(List<ValidationProblem> problems,
                                String message) {
        problems.add(ValidationProblem.of(
                ProblemIds.INVALID_COMPONENT_PROPS, message));
    }

    private static JsonNode config(JsonNode component, String field,
                                   Set<String> allowed,
                                   List<ValidationProblem> problems) {
        JsonNode node = component.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            invalid(problems, field + " config must be an object");
            return null;
        }
        keysOk(node, allowed, field + " config", problems);
        return node;
    }

    private static void keysOk(JsonNode node, Set<String> allowed, String name,
                               List<ValidationProblem> problems) {
        if (node == null || !node.isObject()) {
            invalid(problems, name + " must be an object");
            return;
        }
        for (var entry : node.properties()) {
            if (!allowed.contains(entry.getKey())) {
                invalid(problems, name + " has unknown field "
                        + entry.getKey());
            }
        }
    }

    private static List<JsonNode> items(JsonNode cfg, String field, int max,
                                        String name,
                                        List<ValidationProblem> problems) {
        JsonNode node = cfg.get(field);
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > max) {
            invalid(problems, name + " " + field
                    + " must be an array of at most " + max);
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        java.util.ArrayList<JsonNode> out = new java.util.ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isObject()) {
                invalid(problems, name + " item must be an object");
                continue;
            }
            String id = text(item, "id");
            if (id == null || !ID.matcher(id).matches() || !seen.add(id)) {
                invalid(problems, name + " item id is invalid or duplicate");
            }
            out.add(item);
        }
        return out;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private static void textOk(JsonNode node, String field, int max,
                               String name,
                               List<ValidationProblem> problems) {
        if (node.hasNonNull(field)) {
            String value = text(node, field);
            if (value == null || value.length() > max) {
                invalid(problems, name + " " + field + " is invalid");
            }
        }
    }

    private static boolean localized(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isString()) {
            return !node.asString().isBlank() && node.asString().length() <= 500;
        }
        if (!node.isObject()) {
            return false;
        }
        boolean any = false;
        for (var entry : node.properties()) {
            if (!Set.of("vi", "en").contains(entry.getKey())
                    || !entry.getValue().isString()
                    || entry.getValue().asString().length() > 500) {
                return false;
            }
            any = any || !entry.getValue().asString().isBlank();
        }
        return any;
    }

    private static void labelOk(JsonNode item, String name,
                                List<ValidationProblem> problems) {
        if (!localized(item.get("label"))) {
            invalid(problems, name + " label is required");
        }
    }

    private static void enumOk(JsonNode node, String field, Set<String> values,
                               String name,
                               List<ValidationProblem> problems) {
        if (node.hasNonNull(field)) {
            String value = text(node, field);
            if (value == null || !values.contains(value)) {
                invalid(problems, name + " " + field + " is invalid");
            }
        }
    }

    private static void boolOk(JsonNode node, String field, String name,
                               List<ValidationProblem> problems) {
        JsonNode value = node.get(field);
        if (value != null && !value.isNull() && !value.isBoolean()) {
            invalid(problems, name + " " + field + " must be a boolean");
        }
    }

    private static void intRange(JsonNode node, String field, int min, int max,
                                 String name,
                                 List<ValidationProblem> problems) {
        JsonNode value = node.get(field);
        if (value != null && !value.isNull()
                && (!value.isIntegralNumber()
                || value.intValue() < min || value.intValue() > max)) {
            invalid(problems, name + " " + field + " must be between "
                    + min + " and " + max);
        }
    }

    private static void numberRange(JsonNode node, String field,
                                    double min, double max, String name,
                                    List<ValidationProblem> problems) {
        JsonNode value = node.get(field);
        if (value != null && !value.isNull()
                && (!value.isNumber() || value.doubleValue() < min
                || value.doubleValue() > max)) {
            invalid(problems, name + " " + field + " must be between "
                    + min + " and " + max);
        }
    }
}
