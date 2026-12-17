package com.example.spike.workspaceapp.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * JSON encoding for the Workspace App config blobs (access lists, mounted
 * pages) and the page-mount view shape shared by config and runtime.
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
                result.add(new WorkspaceAppPageMount(
                        text(node, WorkspaceAppFields.PAGE_KEY),
                        text(node, WorkspaceAppFields.URL_SEGMENT),
                        text(node.path(WorkspaceAppFields.LABEL), WorkspaceAppFields.VI),
                        text(node.path(WorkspaceAppFields.LABEL), WorkspaceAppFields.EN),
                        node.path(WorkspaceAppFields.ORDER).asInt(0),
                        strings(node.get(WorkspaceAppFields.ACCESS_PERMISSIONS))));
            }
            return sorted(result);
        } catch (Exception e) {
            return List.of();
        }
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
