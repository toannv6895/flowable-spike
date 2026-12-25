package com.example.spike.workspaceapp.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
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

    public List<String> decodeStrings(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> result = new ArrayList<>();
            for (JsonNode node : objectMapper.readTree(json)) {
                if (node.isString() && !node.asString().isBlank()) {
                    result.add(node.asString());
                }
            }
            return result;
        } catch (Exception e) {
            return List.of();
        }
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
        }
        return array.toString();
    }

    public List<WorkspaceAppPageMount> decodePages(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<WorkspaceAppPageMount> result = new ArrayList<>();
            for (JsonNode node : objectMapper.readTree(json)) {
                String icon = text(node, WorkspaceAppFields.ICON);
                if (icon == null
                        || !WorkspaceAppDefaults.ICONS.contains(icon)) {
                    icon = WorkspaceAppPageMount.DEFAULT_ICON;
                }
                JsonNode group = node.path(WorkspaceAppFields.MENU_GROUP);
                result.add(new WorkspaceAppPageMount(
                        text(node, WorkspaceAppFields.PAGE_KEY),
                        text(node, WorkspaceAppFields.URL_SEGMENT),
                        text(node.path(WorkspaceAppFields.LABEL), WorkspaceAppFields.VI),
                        text(node.path(WorkspaceAppFields.LABEL), WorkspaceAppFields.EN),
                        node.path(WorkspaceAppFields.ORDER).asInt(0),
                        strings(node.get(WorkspaceAppFields.ACCESS_PERMISSIONS)),
                        icon,
                        group.isObject()
                                ? text(group, WorkspaceAppFields.VI) : null,
                        group.isObject()
                                ? text(group, WorkspaceAppFields.EN) : null,
                        node.path(WorkspaceAppFields.HIDDEN).asBoolean(false)));
            }
            return sorted(result);
        } catch (Exception e) {
            return List.of();
        }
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
        return node.toString();
    }

    /** Dữ liệu cũ/hỏng đọc về mặc định; ghi mới được validator kiểm chặt. */
    public WorkspaceAppLayout decodeLayout(String json) {
        if (json == null || json.isBlank()) {
            return WorkspaceAppLayout.DEFAULT;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isObject()) {
                return WorkspaceAppLayout.DEFAULT;
            }
            String preset = text(node, WorkspaceAppFields.PRESET);
            int width = node.path(WorkspaceAppFields.SIDEBAR_WIDTH)
                    .asInt(WorkspaceAppLayout.DEFAULT.sidebarWidth());
            if (!WorkspaceAppLayout.PRESETS.contains(preset)
                    || width < WorkspaceAppLayout.MIN_SIDEBAR_WIDTH
                    || width > WorkspaceAppLayout.MAX_SIDEBAR_WIDTH) {
                return WorkspaceAppLayout.DEFAULT;
            }
            boolean showTitle = node.path(WorkspaceAppFields.SHOW_TITLE)
                    .asBoolean(true);
            JsonNode header = node.path(WorkspaceAppFields.HEADER);
            JsonNode navigation = node.path(WorkspaceAppFields.NAVIGATION);
            return new WorkspaceAppLayout(preset, width,
                    node.path(WorkspaceAppFields.DEFAULT_COLLAPSED)
                            .asBoolean(false),
                    showTitle,
                    node.path(WorkspaceAppFields.SHOW_SEARCH)
                            .asBoolean(false),
                    text(node, WorkspaceAppFields.APP_KIND),
                    new WorkspaceAppLayout.Header(
                            header.path(WorkspaceAppFields.HEADER_ENABLED)
                                    .asBoolean(true),
                            header.path(WorkspaceAppFields.SHOW_APP_NAME)
                                    .asBoolean(showTitle),
                            header.path(WorkspaceAppFields.SHOW_PAGE_TITLE)
                                    .asBoolean(true),
                            header.path(WorkspaceAppFields.SHOW_USER)
                                    .asBoolean(true)),
                    new WorkspaceAppLayout.Navigation(
                            navigation.path(WorkspaceAppFields.SHOW_INBOX)
                                    .asBoolean(true),
                            navigation.path(WorkspaceAppFields.SHOW_FAVORITES)
                                    .asBoolean(true)),
                    text(node, WorkspaceAppFields.LANDING_PAGE_URL));
        } catch (Exception e) {
            return WorkspaceAppLayout.DEFAULT;
        }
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
        return view;
    }

    /** Reads a string list from an array node or a comma-separated string. */
    public List<String> strings(JsonNode node) {
        List<String> result = new ArrayList<>();
        if (node == null || node.isNull()) {
            return result;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isString() && !item.asString().isBlank()
                        && !result.contains(item.asString().trim())) {
                    result.add(item.asString().trim());
                }
            }
        } else if (node.isString()) {
            for (String part : node.asString().split(",")) {
                String value = part.trim();
                if (!value.isEmpty() && !result.contains(value)) {
                    result.add(value);
                }
            }
        }
        return result;
    }

    public String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() || !value.isString()
                || value.asString().isBlank() ? null : value.asString().trim();
    }
}
