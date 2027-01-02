package com.example.spike.workspaceapp.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * JSON encoding for the Workspace App config blobs (access lists, mounted
 * pages) and the page-mount view shape shared by config and runtime.
 * Additive fields (appKind/header/navigation/landing, page icon/menuGroup/
 * hidden) encode/decode/view đầy đủ; dữ liệu cũ thiếu trường đọc về mặc
 * định tương thích.
 */
@Component
public class WorkspaceAppConfigCodec {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public String encodeStrings(List<String> values) {
        ArrayNode array = objectMapper.createArrayNode();
        values.forEach(array::add);
        return array.toString();
    }

    /**
     * Danh sách quyền đã lưu: null/rỗng là dữ liệu cũ chưa cấu hình
     * (rỗng = mọi user trong tenant theo hợp đồng cũ); JSON hỏng hoặc
     * sai kiểu là CONFIG_CORRUPT — tuyệt đối không suy thành rỗng,
     * vì rỗng nghĩa là mở quyền cho mọi người (fail-open).
     */
    public List<String> decodeStrings(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode root = parseStored(json, "access list");
        if (!root.isArray()) {
            throw corrupt("access list must be a JSON array");
        }
        List<String> result = new ArrayList<>();
        for (JsonNode node : root) {
            if (!node.isString() || node.asString().isBlank()) {
                throw corrupt("access list entries must be non-blank strings");
            }
            String value = node.asString().trim();
            if (!result.contains(value)) {
                result.add(value);
            }
        }
        return result;
    }

    public String encodePages(List<WorkspaceAppPageMount> pages) {
        ArrayNode array = objectMapper.createArrayNode();
        for (WorkspaceAppPageMount mount : sorted(pages)) {
            ObjectNode node = array.addObject();
            node.put(WorkspaceAppFields.PAGE_KEY, mount.pageKey());
            node.put(WorkspaceAppFields.URL_SEGMENT, mount.urlSegment());
            ObjectNode label = node.putObject(WorkspaceAppFields.LABEL);
            label.put(WorkspaceAppFields.VI, mount.labelVi());
            label.put(WorkspaceAppFields.EN, mount.labelEn());
            node.put(WorkspaceAppFields.ORDER, mount.order());
            ArrayNode access = node.putArray(WorkspaceAppFields.ACCESS_PERMISSIONS);
            mount.accessPermissions().forEach(access::add);
            node.put(WorkspaceAppFields.ICON, mount.icon());
            if (mount.hasMenuGroup()) {
                ObjectNode group = node.putObject(WorkspaceAppFields.MENU_GROUP);
                group.put(WorkspaceAppFields.VI, mount.menuGroupVi());
                group.put(WorkspaceAppFields.EN, mount.menuGroupEn());
            } else {
                node.putNull(WorkspaceAppFields.MENU_GROUP);
            }
            node.put(WorkspaceAppFields.HIDDEN, mount.hidden());
            node.set(WorkspaceAppFields.ACCESS,
                    accessNode(mount.access()));
            node.set(WorkspaceAppFields.ROW_ACCESS,
                    rowAccessNode(mount.access().rowAccess()));
        }
        return array.toString();
    }

    /**
     * Page mount đã lưu: hỏng/sai kiểu (kể cả accessPermissions không
     * phải mảng chuỗi) là CONFIG_CORRUPT, không trả danh sách rỗng
     * hay quyền rỗng. Thiếu trường additive của dữ liệu cũ vẫn đọc
     * về mặc định; thiếu pageKey/urlSegment là hỏng.
     */
    public List<WorkspaceAppPageMount> decodePages(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode root = parseStored(json, "pages");
        if (!root.isArray()) {
            throw corrupt("pages must be a JSON array");
        }
        List<WorkspaceAppPageMount> result = new ArrayList<>();
        for (JsonNode node : root) {
            if (!node.isObject()) {
                throw corrupt("each mounted page must be an object");
            }
            String pageKey = text(node, WorkspaceAppFields.PAGE_KEY);
            String urlSegment = text(node, WorkspaceAppFields.URL_SEGMENT);
            if (pageKey == null || urlSegment == null) {
                throw corrupt("mounted page needs pageKey and urlSegment");
            }
            String icon = text(node, WorkspaceAppFields.ICON);
            if (icon == null
                    || !WorkspaceAppDefaults.ICONS.contains(icon)) {
                icon = WorkspaceAppPageMount.DEFAULT_ICON;
            }
            JsonNode label = node.get(WorkspaceAppFields.LABEL);
            if (label != null && !label.isNull()
                    && !label.isObject() && !label.isString()) {
                throw corrupt("mounted page label must be an object");
            }
            JsonNode order = node.get(WorkspaceAppFields.ORDER);
            if (order != null && !order.isNull()
                    && !order.isIntegralNumber()) {
                throw corrupt("mounted page order must be an integer");
            }
            JsonNode hidden = node.get(WorkspaceAppFields.HIDDEN);
            if (hidden != null && !hidden.isNull()
                    && !hidden.isBoolean()) {
                throw corrupt("mounted page hidden must be a boolean");
            }
            JsonNode group = node.path(WorkspaceAppFields.MENU_GROUP);
            if (!group.isMissingNode() && !group.isNull()
                    && !group.isObject()) {
                throw corrupt("mounted page menuGroup must be an object");
            }
            WorkspaceAppAccess access = storedPageAccess(node,
                    pageKey);
            result.add(new WorkspaceAppPageMount(
                    pageKey, urlSegment,
                    label != null && label.isString()
                            ? label.asString().trim()
                            : text(node.path(WorkspaceAppFields.LABEL),
                                    WorkspaceAppFields.VI),
                    text(node.path(WorkspaceAppFields.LABEL),
                            WorkspaceAppFields.EN),
                    node.path(WorkspaceAppFields.ORDER).asInt(0),
                    storedAccess(node.get(
                            WorkspaceAppFields.ACCESS_PERMISSIONS)),
                    icon,
                    group.isObject()
                            ? text(group, WorkspaceAppFields.VI) : null,
                    group.isObject()
                            ? text(group, WorkspaceAppFields.EN) : null,
                    node.path(WorkspaceAppFields.HIDDEN).asBoolean(false),
                    access));
        }
        return sorted(result);
    }

    public String encodeLayout(WorkspaceAppLayout layout) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(WorkspaceAppFields.PRESET, layout.preset());
        node.put(WorkspaceAppFields.SIDEBAR_WIDTH, layout.sidebarWidth());
        node.put(WorkspaceAppFields.DEFAULT_COLLAPSED,
                layout.defaultCollapsed());
        node.put(WorkspaceAppFields.SHOW_TITLE, layout.showTitle());
        node.put(WorkspaceAppFields.SHOW_SEARCH, layout.showSearch());
        node.put(WorkspaceAppFields.APP_KIND, layout.appKind());
        ObjectNode header = node.putObject(WorkspaceAppFields.HEADER);
        header.put(WorkspaceAppFields.HEADER_ENABLED, layout.header().enabled());
        header.put(WorkspaceAppFields.SHOW_APP_NAME,
                layout.header().showAppName());
        header.put(WorkspaceAppFields.SHOW_PAGE_TITLE,
                layout.header().showPageTitle());
        header.put(WorkspaceAppFields.SHOW_USER, layout.header().showUser());
        ObjectNode navigation = node.putObject(WorkspaceAppFields.NAVIGATION);
        navigation.put(WorkspaceAppFields.SHOW_INBOX,
                layout.navigation().showInbox());
        navigation.put(WorkspaceAppFields.SHOW_FAVORITES,
                layout.navigation().showFavorites());
        if (layout.landingPageUrl() == null) {
            node.putNull(WorkspaceAppFields.LANDING_PAGE_URL);
        } else {
            node.put(WorkspaceAppFields.LANDING_PAGE_URL,
                    layout.landingPageUrl());
        }
        if (layout.shell() != null) {
            node.set(WorkspaceAppFields.SHELL, encodeShell(layout.shell()));
        }
        if (!layout.placeholders().isEmpty()) {
            node.set(WorkspaceAppFields.PLACEHOLDERS,
                    encodePlaceholders(layout.placeholders()));
        }
        if (!layout.personas().isEmpty()) {
            node.set(WorkspaceAppFields.PERSONAS,
                    encodePersonas(layout.personas()));
        }
        if (layout.templateHash() != null) {
            node.put(WorkspaceAppFields.TEMPLATE_HASH,
                    layout.templateHash());
        }
        return node.toString();
    }

    /**
     * Layout đã lưu: thiếu trường (dữ liệu cũ) đọc về mặc định; JSON
     * hỏng/sai kiểu là CONFIG_CORRUPT để runtime ẩn app và designer
     * báo lỗi rõ, không âm thầm về mặc định mở sẵn inbox/favorites.
     */
    public WorkspaceAppLayout decodeLayout(String json) {
        if (json == null || json.isBlank()) {
            return WorkspaceAppLayout.DEFAULT;
        }
        JsonNode node = parseStored(json, "layout");
        if (!node.isObject()) {
            throw corrupt("layout must be a JSON object");
        }
        String preset = text(node, WorkspaceAppFields.PRESET);
        if (preset == null) {
            preset = WorkspaceAppLayout.DEFAULT.preset();
        }
        JsonNode widthNode = node.get(WorkspaceAppFields.SIDEBAR_WIDTH);
        int width = WorkspaceAppLayout.DEFAULT.sidebarWidth();
        if (widthNode != null && !widthNode.isNull()) {
            if (!widthNode.isIntegralNumber()) {
                throw corrupt("layout.sidebarWidth must be an integer");
            }
            width = widthNode.intValue();
        }
        if (!WorkspaceAppLayout.PRESETS.contains(preset)
                || width < WorkspaceAppLayout.MIN_SIDEBAR_WIDTH
                || width > WorkspaceAppLayout.MAX_SIDEBAR_WIDTH) {
            throw corrupt("layout preset/sidebarWidth out of range");
        }
        String appKind = text(node, WorkspaceAppFields.APP_KIND);
        if (appKind != null
                && !WorkspaceAppLayout.APP_KINDS.contains(appKind)) {
            throw corrupt("layout.appKind is unknown");
        }
        JsonNode landingNode = node.get(WorkspaceAppFields.LANDING_PAGE_URL);
        if (landingNode != null && !landingNode.isNull()
                && !landingNode.isString()) {
            throw corrupt("layout.landingPageUrl must be a string");
        }
        boolean showTitle = storedBool(node, WorkspaceAppFields.SHOW_TITLE,
                true, "layout");
        JsonNode header = node.path(WorkspaceAppFields.HEADER);
        JsonNode navigation = node.path(WorkspaceAppFields.NAVIGATION);
        if ((!header.isMissingNode() && !header.isNull()
                && !header.isObject())
                || (!navigation.isMissingNode() && !navigation.isNull()
                        && !navigation.isObject())) {
            throw corrupt("layout header/navigation must be objects");
        }
        return new WorkspaceAppLayout(preset, width,
                storedBool(node, WorkspaceAppFields.DEFAULT_COLLAPSED,
                        false, "layout"),
                showTitle,
                storedBool(node, WorkspaceAppFields.SHOW_SEARCH,
                        false, "layout"),
                appKind,
                new WorkspaceAppLayout.Header(
                        storedBool(header, WorkspaceAppFields.HEADER_ENABLED,
                                true, "layout.header"),
                        storedBool(header, WorkspaceAppFields.SHOW_APP_NAME,
                                showTitle, "layout.header"),
                        storedBool(header, WorkspaceAppFields.SHOW_PAGE_TITLE,
                                true, "layout.header"),
                        storedBool(header, WorkspaceAppFields.SHOW_USER,
                                true, "layout.header")),
                new WorkspaceAppLayout.Navigation(
                        storedBool(navigation, WorkspaceAppFields.SHOW_INBOX,
                                true, "layout.navigation"),
                        storedBool(navigation,
                                WorkspaceAppFields.SHOW_FAVORITES,
                                true, "layout.navigation")),
                text(node, WorkspaceAppFields.LANDING_PAGE_URL),
                decodeShell(node.get(WorkspaceAppFields.SHELL)),
                decodePlaceholders(
                        node.get(WorkspaceAppFields.PLACEHOLDERS)),
                decodePersonas(node.get(WorkspaceAppFields.PERSONAS)),
                text(node, WorkspaceAppFields.TEMPLATE_HASH));
    }

    public Map<String, Object> layoutView(WorkspaceAppLayout layout) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.PRESET, layout.preset());
        view.put(WorkspaceAppFields.SIDEBAR_WIDTH, layout.sidebarWidth());
        view.put(WorkspaceAppFields.DEFAULT_COLLAPSED,
                layout.defaultCollapsed());
        view.put(WorkspaceAppFields.SHOW_TITLE, layout.showTitle());
        view.put(WorkspaceAppFields.SHOW_SEARCH, layout.showSearch());
        view.put(WorkspaceAppFields.APP_KIND, layout.appKind());
        Map<String, Object> header = new LinkedHashMap<>();
        header.put(WorkspaceAppFields.HEADER_ENABLED, layout.header().enabled());
        header.put(WorkspaceAppFields.SHOW_APP_NAME,
                layout.header().showAppName());
        header.put(WorkspaceAppFields.SHOW_PAGE_TITLE,
                layout.header().showPageTitle());
        header.put(WorkspaceAppFields.SHOW_USER, layout.header().showUser());
        view.put(WorkspaceAppFields.HEADER, header);
        Map<String, Object> navigation = new LinkedHashMap<>();
        navigation.put(WorkspaceAppFields.SHOW_INBOX,
                layout.navigation().showInbox());
        navigation.put(WorkspaceAppFields.SHOW_FAVORITES,
                layout.navigation().showFavorites());
        view.put(WorkspaceAppFields.NAVIGATION, navigation);
        view.put(WorkspaceAppFields.LANDING_PAGE_URL, layout.landingPageUrl());
        view.put(WorkspaceAppFields.SHELL, shellView(layout.shell()));
        view.put(WorkspaceAppFields.PLACEHOLDERS,
                placeholderView(layout.placeholders()));
        view.put(WorkspaceAppFields.PERSONAS,
                personaView(layout.personas()));
        return view;
    }

    /** Mounts in menu order (order, then url segment for stability). */
    public List<WorkspaceAppPageMount> sorted(List<WorkspaceAppPageMount> pages) {
        List<WorkspaceAppPageMount> copy = new ArrayList<>(pages);
        copy.sort(Comparator.comparingInt(WorkspaceAppPageMount::order)
                .thenComparing(m -> m.urlSegment() == null ? "" : m.urlSegment()));
        return copy;
    }

    public Map<String, Object> pageView(WorkspaceAppPageMount mount) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.PAGE_KEY, mount.pageKey());
        view.put(WorkspaceAppFields.URL_SEGMENT, mount.urlSegment());
        Map<String, Object> label = new LinkedHashMap<>();
        label.put(WorkspaceAppFields.VI, mount.labelVi());
        label.put(WorkspaceAppFields.EN, mount.labelEn());
        view.put(WorkspaceAppFields.LABEL, label);
        view.put(WorkspaceAppFields.ORDER, mount.order());
        view.put(WorkspaceAppFields.ACCESS_PERMISSIONS, mount.accessPermissions());
        view.put(WorkspaceAppFields.ICON, mount.icon());
        if (mount.hasMenuGroup()) {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put(WorkspaceAppFields.VI, mount.menuGroupVi());
            group.put(WorkspaceAppFields.EN, mount.menuGroupEn());
            view.put(WorkspaceAppFields.MENU_GROUP, group);
        } else {
            view.put(WorkspaceAppFields.MENU_GROUP, null);
        }
        view.put(WorkspaceAppFields.HIDDEN, mount.hidden());
        view.put(WorkspaceAppFields.ACCESS, accessView(mount.access()));
        view.put(WorkspaceAppFields.ROW_ACCESS,
                rowAccessView(mount.access().rowAccess()));
        return view;
    }

    /** appAccess đã lưu -> JSON cột access_json. */
    public String encodeAccess(WorkspaceAppAccess access) {
        return accessNode(access).toString();
    }

    /**
     * appAccess đã lưu: null/rỗng là bản ghi cũ, suy từ legacy
     * users/groups; JSON hỏng/sai hình dạng là CONFIG_CORRUPT —
     * không suy thành inherit (mở quyền cho mọi người).
     */
    public WorkspaceAppAccess decodeAccess(String json,
                                           List<String> legacyUsers,
                                           List<String> legacyGroups,
                                           String tenantId,
                                           String appKey) {
        if (json == null || json.isBlank()) {
            return WorkspaceAppAccessValidator.fromLegacyApp(
                    legacyUsers, legacyGroups);
        }
        JsonNode node = parseStored(json, "appAccess");
        try {
            WorkspaceAppAccess access = WorkspaceAppAccessValidator
                    .parse(node, WorkspaceAppFields.APP_ACCESS,
                            new WorkspaceAppAccessValidator.Context(
                                    tenantId, appKey, null));
            if (access == null) {
                throw corrupt("appAccess must be an object");
            }
            return access;
        } catch (WorkspaceAppException invalid) {
            if (ErrorCodes.CONFIG_CORRUPT.equals(
                    invalid.getErrorCode())) {
                throw invalid;
            }
            throw corrupt("stored appAccess is invalid: "
                    + invalid.getMessage());
        }
    }

    /** Access đã lưu trong page mount; vắng = suy từ legacy groups. */
    private WorkspaceAppAccess storedPageAccess(JsonNode node,
                                                String pageKey) {
        List<String> legacy = storedAccess(node.get(
                WorkspaceAppFields.ACCESS_PERMISSIONS));
        JsonNode accessNode = node.get(WorkspaceAppFields.ACCESS);
        JsonNode rowNode = node.get(WorkspaceAppFields.ROW_ACCESS);
        if ((accessNode == null || accessNode.isNull())
                && (rowNode == null || rowNode.isNull())) {
            return WorkspaceAppAccessValidator.fromLegacyPage(legacy);
        }
        try {
            WorkspaceAppAccess access = WorkspaceAppAccessValidator
                    .parse(accessNode, WorkspaceAppFields.ACCESS,
                            new WorkspaceAppAccessValidator.Context(
                                    null, null, pageKey));
            if (access == null) {
                access = WorkspaceAppAccessValidator
                        .fromLegacyPage(legacy);
            }
            return WorkspaceAppAccessValidator.withExtraRowAccess(
                    access, rowNode, WorkspaceAppFields.ACCESS,
                    new WorkspaceAppAccessValidator.Context(
                            null, null, pageKey));
        } catch (WorkspaceAppException invalid) {
            throw corrupt("stored page access is invalid: "
                    + invalid.getMessage());
        }
    }

    public Map<String, Object> accessView(WorkspaceAppAccess access) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.MODE, access.mode());
        view.put(WorkspaceAppFields.SUBJECTS, access.subjects().stream()
                .map(subject -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put(WorkspaceAppFields.TYPE, subject.type());
                    entry.put(WorkspaceAppFields.ID, subject.id());
                    return entry;
                }).toList());
        view.put(WorkspaceAppFields.SCOPES, access.scopes().stream()
                .map(scope -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put(WorkspaceAppFields.TYPE, scope.type());
                    entry.put(WorkspaceAppFields.KEY, scope.key());
                    return entry;
                }).toList());
        view.put(WorkspaceAppFields.ROW_ACCESS,
                rowAccessView(access.rowAccess()));
        return view;
    }

    public List<Map<String, Object>> rowAccessView(
            List<WorkspaceAppAccess.RowAccess> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(WorkspaceAppFields.TYPE_KEY, row.typeKey());
            entry.put(WorkspaceAppFields.OPERATIONS, row.operations());
            entry.put(WorkspaceAppFields.PREDICATE,
                    parseStored(row.predicate(), "rowAccess predicate"));
            return entry;
        }).toList();
    }

    private ObjectNode accessNode(WorkspaceAppAccess access) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(WorkspaceAppFields.MODE, access.mode());
        ArrayNode subjects = node.putArray(WorkspaceAppFields.SUBJECTS);
        for (WorkspaceAppAccess.Subject subject : access.subjects()) {
            ObjectNode entry = subjects.addObject();
            entry.put(WorkspaceAppFields.TYPE, subject.type());
            entry.put(WorkspaceAppFields.ID, subject.id());
        }
        ArrayNode scopes = node.putArray(WorkspaceAppFields.SCOPES);
        for (WorkspaceAppAccess.ScopeRef scope : access.scopes()) {
            ObjectNode entry = scopes.addObject();
            entry.put(WorkspaceAppFields.TYPE, scope.type());
            entry.put(WorkspaceAppFields.KEY, scope.key());
        }
        node.set(WorkspaceAppFields.ROW_ACCESS,
                rowAccessNode(access.rowAccess()));
        return node;
    }

    private ArrayNode rowAccessNode(
            List<WorkspaceAppAccess.RowAccess> rows) {
        ArrayNode array = objectMapper.createArrayNode();
        for (WorkspaceAppAccess.RowAccess row : rows) {
            ObjectNode entry = array.addObject();
            entry.put(WorkspaceAppFields.TYPE_KEY, row.typeKey());
            ArrayNode operations = entry.putArray(
                    WorkspaceAppFields.OPERATIONS);
            row.operations().forEach(operations::add);
            entry.set(WorkspaceAppFields.PREDICATE,
                    parseStored(row.predicate(), "rowAccess predicate"));
        }
        return array;
    }

    /**
     * Danh sách quyền từ body ghi: mảng chuỗi hoặc CSV; sai kiểu
     * (số/object/phần tử không phải chuỗi) bị từ chối 400 — không
     * suy thành rỗng vì rỗng nghĩa là mở cho mọi người.
     */
    public List<String> strings(JsonNode node, String field) {
        List<String> result = new ArrayList<>();
        if (node == null || node.isNull()) {
            return result;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (!item.isString() || item.asString().isBlank()) {
                    throw new WorkspaceAppException(ErrorCodes.INVALID, 400,
                            field + " must be an array of non-blank strings");
                }
                String value = item.asString().trim();
                if (!result.contains(value)) {
                    result.add(value);
                }
            }
            return result;
        }
        if (node.isString()) {
            for (String part : node.asString().split(",")) {
                String value = part.trim();
                if (!value.isEmpty() && !result.contains(value)) {
                    result.add(value);
                }
            }
            return result;
        }
        throw new WorkspaceAppException(ErrorCodes.INVALID, 400,
                field + " must be an array of strings");
    }

    /** accessPermissions đã lưu: thiếu/null = rỗng cũ, còn lại phải đúng mảng chuỗi. */
    private List<String> storedAccess(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw corrupt("page accessPermissions must be a JSON array");
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isString() || item.asString().isBlank()) {
                throw corrupt(
                        "page accessPermissions entries must be strings");
            }
            String value = item.asString().trim();
            if (!result.contains(value)) {
                result.add(value);
            }
        }
        return result;
    }

    private boolean storedBool(JsonNode node, String field,
                               boolean fallback, String at) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isBoolean()) {
            throw corrupt(at + "." + field + " must be a boolean");
        }
        return value.asBoolean();
    }

    private JsonNode parseStored(String json, String what) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw corrupt("stored " + what + " JSON is unreadable");
        }
    }

    static WorkspaceAppException corrupt(String detail) {
        return new WorkspaceAppException(ErrorCodes.CONFIG_CORRUPT, 500,
                "Workspace App config is corrupt: " + detail);
    }

    public String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() || !value.isString()
                || value.asString().isBlank() ? null : value.asString().trim();
    }

    // --- layout.shell: encode/decode/view + projection pages ---

    /** Node shell vào JSON đã lưu; mọi trường contract đều ghi rõ. */
    public ObjectNode encodeShell(WorkspaceAppShell shell) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(WorkspaceAppFields.VERSION_FIELD, shell.version());
        node.put(WorkspaceAppFields.NAVIGATION_MODE,
                shell.navigationMode());
        node.set(WorkspaceAppFields.APPEARANCE,
                encodeAppearance(shell.appearance()));
        ArrayNode header = node.putArray(WorkspaceAppFields.HEADER);
        for (WorkspaceAppShell.ShellItem item : shell.header()) {
            ObjectNode entry = header.addObject();
            entry.put(WorkspaceAppFields.ID, item.id());
            entry.put(WorkspaceAppFields.TYPE, item.type());
            putLabel(entry, item.label());
            putNullable(entry, WorkspaceAppFields.ICON, item.icon());
            if (item.action() == null) {
                entry.putNull(WorkspaceAppFields.ACTION);
            } else {
                ObjectNode action = entry.putObject(WorkspaceAppFields.ACTION);
                action.put(WorkspaceAppFields.KIND, item.action().kind());
                putNullable(action, WorkspaceAppFields.PATH,
                        item.action().path());
                putNullable(action, WorkspaceAppFields.TARGET_KEY,
                        item.action().targetKey());
            }
            entry.put(WorkspaceAppFields.BADGE, item.badge());
            putStrings(entry, WorkspaceAppFields.ACCESS_GROUPS,
                    item.accessGroups());
            putStrings(entry, WorkspaceAppFields.ACCESS_PERMISSIONS,
                    item.accessPermissions());
            putNullable(entry, WorkspaceAppFields.VARIANT, item.variant());
            putNullable(entry, WorkspaceAppFields.LOGO_URL, item.logoUrl());
        }
        ArrayNode navigation = node.putArray(WorkspaceAppFields.NAVIGATION);
        for (WorkspaceAppShell.NavNode nav : shell.navigation()) {
            navigation.add(encodeNavNode(nav));
        }
        return node;
    }

    private ObjectNode encodeAppearance(
            WorkspaceAppShell.Appearance appearance) {
        var a = appearance == null
                ? WorkspaceAppShell.Appearance.DEFAULT : appearance;
        ObjectNode node = objectMapper.createObjectNode();
        node.put(WorkspaceAppFields.APPBAR_STICKY, a.appbarSticky());
        putNullable(node, WorkspaceAppFields.ACCENT_COLOR,
                a.accentColor());
        node.put(WorkspaceAppFields.SIDEBAR_COLLAPSIBLE,
                a.sidebarCollapsible());
        node.put(WorkspaceAppFields.SIDEBAR_SHOW_ICONS,
                a.sidebarShowIcons());
        node.put(WorkspaceAppFields.SIDEBAR_SHOW_BADGES,
                a.sidebarShowBadges());
        node.put(WorkspaceAppFields.SIDEBAR_GROUPED, a.sidebarGrouped());
        return node;
    }

    private Map<String, Object> appearanceView(
            WorkspaceAppShell.Appearance appearance) {
        var a = appearance == null
                ? WorkspaceAppShell.Appearance.DEFAULT : appearance;
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.APPBAR_STICKY, a.appbarSticky());
        view.put(WorkspaceAppFields.ACCENT_COLOR, a.accentColor());
        view.put(WorkspaceAppFields.SIDEBAR_COLLAPSIBLE,
                a.sidebarCollapsible());
        view.put(WorkspaceAppFields.SIDEBAR_SHOW_ICONS,
                a.sidebarShowIcons());
        view.put(WorkspaceAppFields.SIDEBAR_SHOW_BADGES,
                a.sidebarShowBadges());
        view.put(WorkspaceAppFields.SIDEBAR_GROUPED, a.sidebarGrouped());
        return view;
    }

    private ObjectNode encodeNavNode(WorkspaceAppShell.NavNode nav) {
        ObjectNode entry = objectMapper.createObjectNode();
        entry.put(WorkspaceAppFields.ID, nav.id());
        entry.put(WorkspaceAppFields.TYPE, nav.type());
        putLabel(entry, nav.label());
        putNullable(entry, WorkspaceAppFields.ICON, nav.icon());
        putNullable(entry, WorkspaceAppFields.PATH, nav.path());
        putNullable(entry, WorkspaceAppFields.TARGET_KIND, nav.targetKind());
        putNullable(entry, WorkspaceAppFields.TARGET_KEY, nav.targetKey());
        putNullable(entry, WorkspaceAppFields.TARGET_ID, nav.targetId());
        if (nav.targetVersion() == null) {
            entry.putNull(WorkspaceAppFields.TARGET_VERSION);
        } else {
            entry.put(WorkspaceAppFields.TARGET_VERSION,
                    nav.targetVersion());
        }
        if (nav.binding() == null) {
            entry.putNull(WorkspaceAppFields.BINDING);
        } else {
            entry.set(WorkspaceAppFields.BINDING,
                    encodeBinding(nav.binding()));
        }
        entry.put(WorkspaceAppFields.BADGE, nav.badge());
        putStrings(entry, WorkspaceAppFields.ACCESS_GROUPS,
                nav.accessGroups());
        putStrings(entry, WorkspaceAppFields.ACCESS_PERMISSIONS,
                nav.accessPermissions());
        entry.put(WorkspaceAppFields.HIDDEN, nav.hidden());
        ArrayNode children = entry.putArray(WorkspaceAppFields.CHILDREN);
        for (WorkspaceAppShell.NavNode child : nav.children()) {
            children.add(encodeNavNode(child));
        }
        return entry;
    }

    /**
     * Shell đã lưu: kiểm bằng đúng validator đường ghi; sai contract
     * là CONFIG_CORRUPT (fail-closed), không suy thành shell rỗng mở.
     */
    public WorkspaceAppShell decodeShell(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            return WorkspaceAppValidator.parseShell(node);
        } catch (WorkspaceAppException invalid) {
            throw corrupt("layout.shell is invalid: " + invalid.getMessage());
        }
    }

    /** View shell đúng contract; {@code null} khi chưa cấu hình. */
    public Map<String, Object> shellView(WorkspaceAppShell shell) {
        if (shell == null) {
            return null;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.VERSION_FIELD, shell.version());
        view.put(WorkspaceAppFields.NAVIGATION_MODE,
                shell.navigationMode());
        view.put(WorkspaceAppFields.APPEARANCE,
                appearanceView(shell.appearance()));
        List<Map<String, Object>> header = new ArrayList<>();
        for (WorkspaceAppShell.ShellItem item : shell.header()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(WorkspaceAppFields.ID, item.id());
            entry.put(WorkspaceAppFields.TYPE, item.type());
            entry.put(WorkspaceAppFields.LABEL, labelView(item.label()));
            entry.put(WorkspaceAppFields.ICON, item.icon());
            if (item.action() == null) {
                entry.put(WorkspaceAppFields.ACTION, null);
            } else {
                Map<String, Object> action = new LinkedHashMap<>();
                action.put(WorkspaceAppFields.KIND, item.action().kind());
                action.put(WorkspaceAppFields.PATH, item.action().path());
                action.put(WorkspaceAppFields.TARGET_KEY,
                        item.action().targetKey());
                entry.put(WorkspaceAppFields.ACTION, action);
            }
            entry.put(WorkspaceAppFields.BADGE, item.badge());
            entry.put(WorkspaceAppFields.ACCESS_GROUPS, item.accessGroups());
            entry.put(WorkspaceAppFields.ACCESS_PERMISSIONS,
                    item.accessPermissions());
            entry.put(WorkspaceAppFields.VARIANT, item.variant());
            entry.put(WorkspaceAppFields.LOGO_URL, item.logoUrl());
            header.add(entry);
        }
        view.put(WorkspaceAppFields.HEADER, header);
        view.put(WorkspaceAppFields.NAVIGATION, shell.navigation().stream()
                .map(this::navNodeView).toList());
        return view;
    }

    private Map<String, Object> navNodeView(WorkspaceAppShell.NavNode nav) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put(WorkspaceAppFields.ID, nav.id());
        entry.put(WorkspaceAppFields.TYPE, nav.type());
        entry.put(WorkspaceAppFields.LABEL, labelView(nav.label()));
        entry.put(WorkspaceAppFields.ICON, nav.icon());
        entry.put(WorkspaceAppFields.PATH, nav.path());
        entry.put(WorkspaceAppFields.TARGET_KIND, nav.targetKind());
        entry.put(WorkspaceAppFields.TARGET_KEY, nav.targetKey());
        entry.put(WorkspaceAppFields.TARGET_ID, nav.targetId());
        entry.put(WorkspaceAppFields.TARGET_VERSION, nav.targetVersion());
        entry.put(WorkspaceAppFields.BINDING, bindingView(nav.binding()));
        entry.put(WorkspaceAppFields.BADGE, nav.badge());
        entry.put(WorkspaceAppFields.ACCESS_GROUPS, nav.accessGroups());
        entry.put(WorkspaceAppFields.ACCESS_PERMISSIONS,
                nav.accessPermissions());
        entry.put(WorkspaceAppFields.HIDDEN, nav.hidden());
        entry.put(WorkspaceAppFields.CHILDREN, nav.children().stream()
                .map(this::navNodeView).toList());
        return entry;
    }

    private ObjectNode encodeBinding(
            WorkspaceAppShell.PlaceholderBinding binding) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(WorkspaceAppFields.MODE, binding.mode());
        ArrayNode rules = node.putArray(WorkspaceAppFields.RULES);
        for (WorkspaceAppShell.BindingRule rule : binding.rules()) {
            ObjectNode entry = rules.addObject();
            entry.put(WorkspaceAppFields.SUBJECT_TYPE, rule.subjectType());
            entry.put(WorkspaceAppFields.SUBJECT_ID, rule.subjectId());
            putTargetRef(entry, rule.target());
        }
        if (binding.fallback() == null) {
            node.putNull(WorkspaceAppFields.FALLBACK);
        } else {
            ObjectNode fallback = node.putObject(
                    WorkspaceAppFields.FALLBACK);
            putTargetRef(fallback, binding.fallback());
        }
        return node;
    }

    private void putTargetRef(ObjectNode entry,
                              WorkspaceAppShell.TargetRef target) {
        putNullable(entry, WorkspaceAppFields.TARGET_KIND,
                target.targetKind());
        putNullable(entry, WorkspaceAppFields.TARGET_ID,
                target.targetId());
        putNullable(entry, WorkspaceAppFields.TARGET_KEY,
                target.targetKey());
        if (target.targetVersion() == null) {
            entry.putNull(WorkspaceAppFields.TARGET_VERSION);
        } else {
            entry.put(WorkspaceAppFields.TARGET_VERSION,
                    target.targetVersion());
        }
    }

    private Map<String, Object> bindingView(
            WorkspaceAppShell.PlaceholderBinding binding) {
        if (binding == null) {
            return null;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.MODE, binding.mode());
        view.put(WorkspaceAppFields.RULES, binding.rules().stream()
                .map(rule -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put(WorkspaceAppFields.SUBJECT_TYPE,
                            rule.subjectType());
                    entry.put(WorkspaceAppFields.SUBJECT_ID,
                            rule.subjectId());
                    entry.putAll(targetRefView(rule.target()));
                    return entry;
                }).toList());
        view.put(WorkspaceAppFields.FALLBACK,
                binding.fallback() == null
                        ? null : targetRefView(binding.fallback()));
        return view;
    }

    private Map<String, Object> targetRefView(
            WorkspaceAppShell.TargetRef target) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.TARGET_KIND, target.targetKind());
        view.put(WorkspaceAppFields.TARGET_ID, target.targetId());
        view.put(WorkspaceAppFields.TARGET_KEY, target.targetKey());
        view.put(WorkspaceAppFields.TARGET_VERSION,
                target.targetVersion());
        return view;
    }

    private Map<String, Object> labelView(WorkspaceAppShell.Label label) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(WorkspaceAppFields.VI, label.vi());
        view.put(WorkspaceAppFields.EN, label.en());
        return view;
    }

    private void putLabel(ObjectNode entry, WorkspaceAppShell.Label label) {
        ObjectNode node = entry.putObject(WorkspaceAppFields.LABEL);
        putNullable(node, WorkspaceAppFields.VI, label.vi());
        putNullable(node, WorkspaceAppFields.EN, label.en());
    }

    private void putNullable(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private void putStrings(ObjectNode node, String field,
                            List<String> values) {
        ArrayNode array = node.putArray(field);
        values.forEach(array::add);
    }

    public ArrayNode
            encodePlaceholders(
                    List<WorkspaceAppLayout.Placeholder> placeholders) {
        var array = objectMapper.createArrayNode();
        for (WorkspaceAppLayout.Placeholder placeholder
                : placeholders) {
            var entry = array.addObject();
            entry.put(WorkspaceAppFields.KEY, placeholder.key());
            var label = entry.putObject(WorkspaceAppFields.LABEL);
            label.put(WorkspaceAppFields.VI, placeholder.labelVi());
            label.put(WorkspaceAppFields.EN, placeholder.labelEn());
            if (placeholder.fallbackPageKey() != null) {
                entry.put(WorkspaceAppFields.FALLBACK_PAGE_KEY,
                        placeholder.fallbackPageKey());
            }
            var bindings = entry.putArray(
                    WorkspaceAppFields.BINDINGS);
            for (WorkspaceAppLayout.Placeholder.Binding binding
                    : placeholder.bindings()) {
                var item = bindings.addObject();
                var personas = item.putArray(
                        WorkspaceAppFields.PERSONAS);
                binding.personas().forEach(personas::add);
                var groups = item.putArray(WorkspaceAppFields.GROUPS);
                binding.groups().forEach(groups::add);
                item.put(WorkspaceAppFields.PAGE_KEY,
                        binding.pageKey());
            }
        }
        return array;
    }

    public List<WorkspaceAppLayout.Placeholder> decodePlaceholders(
            JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw corrupt("layout.placeholders must be an array");
        }
        List<WorkspaceAppLayout.Placeholder> out = new ArrayList<>();
        for (JsonNode entry : node) {
            List<WorkspaceAppLayout.Placeholder.Binding> bindings =
                    new ArrayList<>();
            for (JsonNode binding : entry.path(
                    WorkspaceAppFields.BINDINGS)) {
                bindings.add(new WorkspaceAppLayout.Placeholder
                        .Binding(
                                strings(binding.get(
                                        WorkspaceAppFields.PERSONAS),
                                        WorkspaceAppFields.PERSONAS),
                                strings(binding.get(
                                        WorkspaceAppFields.GROUPS),
                                        WorkspaceAppFields.GROUPS),
                                text(binding,
                                        WorkspaceAppFields.PAGE_KEY)));
            }
            JsonNode label = entry.path(WorkspaceAppFields.LABEL);
            out.add(new WorkspaceAppLayout.Placeholder(
                    text(entry, WorkspaceAppFields.KEY),
                    text(label, WorkspaceAppFields.VI),
                    text(label, WorkspaceAppFields.EN),
                    text(entry, WorkspaceAppFields.FALLBACK_PAGE_KEY),
                    bindings));
        }
        return out;
    }

    public ArrayNode
            encodePersonas(List<WorkspaceAppLayout.Persona> personas) {
        var array = objectMapper.createArrayNode();
        for (WorkspaceAppLayout.Persona persona : personas) {
            var entry = array.addObject();
            entry.put(WorkspaceAppFields.KEY, persona.key());
            var label = entry.putObject(WorkspaceAppFields.LABEL);
            label.put(WorkspaceAppFields.VI, persona.labelVi());
            label.put(WorkspaceAppFields.EN, persona.labelEn());
            var groups = entry.putArray(WorkspaceAppFields.GROUPS);
            persona.groups().forEach(groups::add);
            var roles = entry.putArray(WorkspaceAppFields.ROLES);
            persona.roles().forEach(roles::add);
        }
        return array;
    }

    public List<WorkspaceAppLayout.Persona> decodePersonas(
            JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw corrupt("layout.personas must be an array");
        }
        List<WorkspaceAppLayout.Persona> out = new ArrayList<>();
        for (JsonNode entry : node) {
            JsonNode label = entry.path(WorkspaceAppFields.LABEL);
            // personas.json của gói dùng labels, layout dùng label.
            if (label.isMissingNode()) {
                label = entry.path("labels");
            }
            out.add(new WorkspaceAppLayout.Persona(
                    text(entry, WorkspaceAppFields.KEY),
                    text(label, WorkspaceAppFields.VI),
                    text(label, WorkspaceAppFields.EN),
                    strings(entry.get(WorkspaceAppFields.GROUPS),
                            WorkspaceAppFields.GROUPS),
                    strings(entry.get(WorkspaceAppFields.ROLES),
                            WorkspaceAppFields.ROLES)));
        }
        return out;
    }

    public List<Map<String, Object>> placeholderView(
            List<WorkspaceAppLayout.Placeholder> placeholders) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (WorkspaceAppLayout.Placeholder placeholder
                : placeholders) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put(WorkspaceAppFields.KEY, placeholder.key());
            view.put(WorkspaceAppFields.LABEL, Map.of(
                    WorkspaceAppFields.VI,
                    placeholder.labelVi() == null ? placeholder.key()
                            : placeholder.labelVi(),
                    WorkspaceAppFields.EN,
                    placeholder.labelEn() == null ? placeholder.key()
                            : placeholder.labelEn()));
            view.put(WorkspaceAppFields.FALLBACK_PAGE_KEY,
                    placeholder.fallbackPageKey());
            view.put(WorkspaceAppFields.BINDINGS,
                    placeholder.bindings().stream().map(binding -> {
                        Map<String, Object> item =
                                new LinkedHashMap<>();
                        item.put(WorkspaceAppFields.PERSONAS,
                                binding.personas());
                        item.put(WorkspaceAppFields.GROUPS,
                                binding.groups());
                        item.put(WorkspaceAppFields.PAGE_KEY,
                                binding.pageKey());
                        return item;
                    }).toList());
            out.add(view);
        }
        return out;
    }

    public List<Map<String, Object>> personaView(
            List<WorkspaceAppLayout.Persona> personas) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (WorkspaceAppLayout.Persona persona : personas) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put(WorkspaceAppFields.KEY, persona.key());
            view.put(WorkspaceAppFields.LABEL, Map.of(
                    WorkspaceAppFields.VI,
                    persona.labelVi() == null ? persona.key()
                            : persona.labelVi(),
                    WorkspaceAppFields.EN,
                    persona.labelEn() == null ? persona.key()
                            : persona.labelEn()));
            view.put(WorkspaceAppFields.GROUPS, persona.groups());
            view.put(WorkspaceAppFields.ROLES, persona.roles());
            out.add(view);
        }
        return out;
    }

    /**
     * Projection dual-write: item {@code targetKind=page} theo thứ tự
     * duyệt cây thành page mount cũ (order bước 10, nhóm menu là nhãn
     * menu/submenu tổ tiên gần nhất, quyền group của node thành
     * accessPermissions cũ). Node loại khác không vào pages[].
     */
    public List<WorkspaceAppPageMount> projectPages(WorkspaceAppShell shell) {
        List<WorkspaceAppPageMount> pages = new ArrayList<>();
        if (shell != null) {
            for (WorkspaceAppShell.NavNode nav : shell.navigation()) {
                projectPages(nav, null, pages);
            }
        }
        return pages;
    }

    private void projectPages(WorkspaceAppShell.NavNode nav,
                              WorkspaceAppShell.Label group,
                              List<WorkspaceAppPageMount> pages) {
        WorkspaceAppShell.Label childGroup = nav.isGroup()
                ? nav.label() : group;
        if (nav.isItem() && "page".equals(nav.targetKind())) {
            pages.add(new WorkspaceAppPageMount(
                    nav.targetKey(), nav.path(),
                    nav.label().vi(), nav.label().en(),
                    (pages.size() + 1) * WorkspaceAppDefaults.ORDER_STEP,
                    nav.accessGroups(),
                    nav.icon() == null
                            ? WorkspaceAppPageMount.DEFAULT_ICON : nav.icon(),
                    group == null ? null : group.vi(),
                    group == null ? null : group.en(),
                    nav.hidden()));
        }
        for (WorkspaceAppShell.NavNode child : nav.children()) {
            projectPages(child, childGroup, pages);
        }
    }
}
