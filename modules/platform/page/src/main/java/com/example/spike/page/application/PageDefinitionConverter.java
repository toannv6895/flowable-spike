package com.example.spike.page.application;

import java.util.Set;

import com.example.spike.page.domain.PageFields;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Converts a legacy block page (8 block types in {@code components[]}, or a
 * flat single-datatable shape) to the unified Page/Form schema:
 * {@code modelType:"page", schemaVersion:2}, same component tree as Form,
 * {@code outcomes:[]}. Already-unified definitions pass through with the
 * metadata filled in. Stored legacy versions are converted on read; new
 * deploys are stored unified.
 */
@Component
public class PageDefinitionConverter {

    private static final Set<String> LEGACY_BLOCK_TYPES = Set.of(
            "datatable", "chart", "kpi", "list", "detail", "filterBar",
            "heading", "text");

    private final ObjectMapper objectMapper = new ObjectMapper();

    public boolean isUnified(JsonNode content) {
        if (content == null || !content.isObject()) {
            return false;
        }
        JsonNode modelType = content.get(PageFields.MODEL_TYPE);
        if (modelType != null && "page".equals(modelType.asString())) {
            return true;
        }
        JsonNode components = content.get(PageFields.COMPONENTS);
        if (components != null && components.isArray()) {
            for (JsonNode component : components) {
                String type = text(component, PageFields.TYPE);
                if (type != null && !LEGACY_BLOCK_TYPES.contains(type)) {
                    return true;
                }
            }
        }
        return false;
    }

    public JsonNode toUnified(JsonNode content) {
        if (content == null || !content.isObject()) {
            return content;
        }
        ObjectNode out = ((ObjectNode) content).deepCopy();
        out.put(PageFields.MODEL_TYPE, "page");
        out.put(PageFields.SCHEMA_VERSION, 2);
        if (!out.has(PageFields.OUTCOMES)) {
            out.set(PageFields.OUTCOMES, objectMapper.createArrayNode());
        }
        JsonNode components = out.get(PageFields.COMPONENTS);
        if (components == null || !components.isArray() || components.isEmpty()) {
            // Flat legacy shape: one datatable from top-level fields.
            ArrayNode converted = objectMapper.createArrayNode();
            ObjectNode table = objectMapper.createObjectNode();
            table.put(PageFields.ID, "table");
            table.put(PageFields.TYPE, "datatable");
            // Legacy rows may lack a name; converting them (seed sync and
            // read-back both do) must not crash startup/requests.
            copyIfPresent(out, table, PageFields.NAME);
            if (table.has(PageFields.NAME)) {
                table.set(PageFields.LABEL, table.remove(PageFields.NAME));
            }
            copyIfPresent(out, table, PageFields.DATASOURCE);
            copyIfPresent(out, table, PageFields.COLUMNS);
            copyIfPresent(out, table, PageFields.FILTER_FIELD);
            copyIfPresent(out, table, PageFields.EXPORT_CSV);
            copyIfPresent(out, table, PageFields.SORTS);
            copyIfPresent(out, table, PageFields.POLLING_SECONDS);
            normalizeComponent(table);
            converted.add(table);
            out.set(PageFields.COMPONENTS, converted);
            return out;
        }
        boolean unified = isUnified(content);
        ArrayNode converted = objectMapper.createArrayNode();
        for (JsonNode component : components) {
            converted.add(unified
                    ? normalizeUnifiedComponent(component)
                    : convertComponent(component));
        }
        out.set(PageFields.COMPONENTS, converted);
        return out;
    }

    /** Unified tree: only datasource/column normalization, no type remap
     *  (a unified text input must stay an input, not become a label). */
    private JsonNode normalizeUnifiedComponent(JsonNode raw) {
        if (raw == null || !raw.isObject()) {
            return raw;
        }
        ObjectNode component = ((ObjectNode) raw).deepCopy();
        normalizeComponent(component);
        for (String childField : new String[] {
                PageFields.COMPONENTS, "detailComponents"}) {
            JsonNode children = component.get(childField);
            if (children != null && children.isArray()) {
                ArrayNode converted = objectMapper.createArrayNode();
                for (JsonNode child : children) {
                    converted.add(normalizeUnifiedComponent(child));
                }
                component.set(childField, converted);
            }
        }
        for (String sectionField : new String[] {"tabs", "steps", "sections"}) {
            JsonNode sections = component.get(sectionField);
            if (sections != null && sections.isArray()) {
                for (JsonNode section : sections) {
                    if (section instanceof ObjectNode sectionObject) {
                        JsonNode children = sectionObject.get(PageFields.COMPONENTS);
                        if (children != null && children.isArray()) {
                            ArrayNode converted = objectMapper.createArrayNode();
                            for (JsonNode child : children) {
                                converted.add(normalizeUnifiedComponent(child));
                            }
                            sectionObject.set(PageFields.COMPONENTS, converted);
                        }
                    }
                }
            }
        }
        return component;
    }

    private JsonNode convertComponent(JsonNode raw) {
        if (raw == null || !raw.isObject()) {
            return raw;
        }
        ObjectNode component = ((ObjectNode) raw).deepCopy();
        String type = text(component, PageFields.TYPE);
        if (type != null) {
            switch (type) {
                case "filterBar" -> {
                    component.put(PageFields.TYPE, "text");
                    if (!component.has(PageFields.VARIABLE)) {
                        component.put(PageFields.VARIABLE, "keyword");
                    }
                    if (!component.has("placeholder")
                            && component.has(PageFields.LABEL)) {
                        component.set("placeholder",
                                component.get(PageFields.LABEL).deepCopy());
                    }
                }
                case "detail" -> component.put(PageFields.TYPE, "scopeDetail");
                case "text" -> {
                    component.put(PageFields.TYPE, "label");
                    if (!component.has(PageFields.TEXT)
                            && component.has(PageFields.LABEL)) {
                        component.set(PageFields.TEXT,
                                component.get(PageFields.LABEL).deepCopy());
                    }
                }
                default -> {
                    // datatable/kpi/chart/list/heading keep their type.
                }
            }
        }
        normalizeComponent(component);
        // Recurse into containers.
        for (String childField : new String[] {
                PageFields.COMPONENTS, "detailComponents"}) {
            JsonNode children = component.get(childField);
            if (children != null && children.isArray()) {
                ArrayNode converted = objectMapper.createArrayNode();
                for (JsonNode child : children) {
                    converted.add(convertComponent(child));
                }
                component.set(childField, converted);
            }
        }
        for (String sectionField : new String[] {"tabs", "steps", "sections"}) {
            JsonNode sections = component.get(sectionField);
            if (sections != null && sections.isArray()) {
                for (JsonNode section : sections) {
                    if (section instanceof ObjectNode sectionObject) {
                        JsonNode children = sectionObject.get(PageFields.COMPONENTS);
                        if (children != null && children.isArray()) {
                            ArrayNode converted = objectMapper.createArrayNode();
                            for (JsonNode child : children) {
                                converted.add(convertComponent(child));
                            }
                            sectionObject.set(PageFields.COMPONENTS, converted);
                        }
                    }
                }
            }
        }
        return component;
    }

    /** datasource -> pageDatasource for data components; column field -> name. */
    private void normalizeComponent(ObjectNode component) {
        String type = text(component, PageFields.TYPE);
        if (type != null && Set.of("datatable", "kpi", "chart", "list")
                .contains(type)
                && component.has(PageFields.DATASOURCE)
                && !component.has(PageFields.PAGE_DATASOURCE)) {
            component.set(PageFields.PAGE_DATASOURCE,
                    component.get(PageFields.DATASOURCE).deepCopy());
            component.remove(PageFields.DATASOURCE);
        }
        JsonNode columns = component.get(PageFields.COLUMNS);
        if (columns != null && columns.isArray()) {
            for (JsonNode column : columns) {
                if (column instanceof ObjectNode columnObject
                        && !columnObject.has(PageFields.NAME)
                        && columnObject.has(PageFields.FIELD)) {
                    columnObject.set(PageFields.NAME,
                            columnObject.get(PageFields.FIELD).deepCopy());
                }
            }
        }
    }

    private void copyIfPresent(ObjectNode from, ObjectNode to, String field) {
        if (from.has(field)) {
            to.set(field, from.get(field).deepCopy());
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
