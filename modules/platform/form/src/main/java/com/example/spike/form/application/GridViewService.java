package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.domain.GridTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Read-side grid verbs beyond the paged query: Excel header-filter
 * values, pivot aggregate and lazy tree-grid children. Every verb
 * reads through {@link FormQueryTableService#filteredView} so
 * tenant, allowedGroups, component permission (controller) and
 * filter semantics are identical to the grid the user sees.
 * Masked fields come from the server-side effectiveMasked set
 * (dictionary sensitive, S9) merged with client maskedFields —
 * never from the client list alone (QA Q2 mask bypass).
 */
@Service
public class GridViewService {

    private final FormQueryTableService queryTableService;

    public GridViewService(FormQueryTableService queryTableService) {
        this.queryTableService = queryTableService;
    }

    /** Cross-tenant/nonexistent definition is 404 before field checks. */
    private void requireDefinition(String userId, String tenantId,
                                   Set<String> groups, JsonNode body) {
        String source = GridRowValues.text(body, "source");
        String definitionKey = GridRowValues.text(body, "definitionKey");
        if (definitionKey != null && (source == null
                || "dataObject".equals(source))) {
            queryTableService.requireGridDefinition(userId, tenantId,
                    groups, definitionKey);
        }
    }

    /**
     * Distinct values + counts for one column header checklist.
     * Excel semantics: the field's own flat filter is excluded so
     * the checklist shows what else could be picked; other filters,
     * filterTree and keyword still apply.
     */
    public Map<String, Object> headerValues(String userId, String tenantId,
                                            Set<String> groups, JsonNode body) {
        requireDefinition(userId, tenantId, groups, body);
        String field = GridRowValues.requireField(
                GridRowValues.text(body, GridTypes.FIELD), "field");
        Set<String> masked = queryTableService.effectiveMasked(userId,
                tenantId, groups, body,
                GridRowValues.text(body, "definitionKey"));
        GridRowValues.requireNotMasked(field, masked, "header-values");
        ObjectNode viewBody = (ObjectNode) body.deepCopy();
        JsonNode filters = viewBody.get("filters");
        if (filters != null && filters.isArray()) {
            ArrayNode kept = GridRowValues.MAPPER.createArrayNode();
            for (JsonNode filter : filters) {
                if (!field.equals(GridRowValues.text(filter, "field"))) {
                    kept.add(filter);
                }
            }
            viewBody.set("filters", kept);
        }
        var view = queryTableService.filteredView(userId, tenantId, groups, viewBody);
        int limit = GridTypes.DEFAULT_HEADER_VALUES;
        JsonNode limitNode = body.get("limit");
        if (limitNode != null && !limitNode.isNull()) {
            if (!limitNode.isIntegralNumber()) {
                throw GridRowValues.invalid("limit must be an integer");
            }
            limit = (int) Math.max(1, Math.min(GridTypes.MAX_HEADER_VALUES,
                    limitNode.asLong()));
        }
        ObjectNode result = GridAggregates.headerValues(view.rows(), field,
                GridRowValues.text(body, "search"), limit);
        Map<String, Object> out = new LinkedHashMap<>();
        result.properties().forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    /** Pivot: rowFields x colField, one measure, totals, bucket caps. */
    public Map<String, Object> pivot(String userId, String tenantId,
                                     Set<String> groups, JsonNode body) {
        requireDefinition(userId, tenantId, groups, body);
        Set<String> masked = queryTableService.effectiveMasked(userId,
                tenantId, groups, body,
                GridRowValues.text(body, "definitionKey"));
        List<String> rowFields = GridRowValues.parseFieldList(
                body.get("rowFields"), "rowFields", GridTypes.MAX_PIVOT_ROW_FIELDS);
        if (rowFields.isEmpty()) {
            throw GridRowValues.invalid("pivot requires at least one rowField");
        }
        String colField = GridRowValues.requireField(
                GridRowValues.text(body, "colField"), "colField");
        rowFields.forEach(f -> GridRowValues.requireNotMasked(f, masked, "pivot"));
        GridRowValues.requireNotMasked(colField, masked, "pivot");
        JsonNode measureNode = body.get("measure");
        if (measureNode == null || !measureNode.isObject()) {
            throw GridRowValues.invalid("pivot requires measure {function, field?}");
        }
        ArrayNode measuresNode = GridRowValues.MAPPER.createArrayNode();
        measuresNode.add(measureNode);
        GridAggregates.Measure measure =
                GridAggregates.parseMeasures(measuresNode, masked).get(0);
        var view = queryTableService.filteredView(userId, tenantId, groups, body);
        ObjectNode result = GridAggregates.pivot(view.rows(), rowFields, colField,
                measure, FormQueryTableService.parseMinCellSize(body));
        Map<String, Object> out = new LinkedHashMap<>();
        result.properties().forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    /**
     * Lazy tree-grid children: rows whose {@code parentField} equals
     * {@code parentId} (null/absent = roots), each annotated with
     * {@code hasChildren} and {@code childCount} computed over the
     * same filtered set. Cycles cannot loop the client: a row is
     * never its own ancestor in the returned page because children
     * are fetched one level at a time and self-parent rows are
     * excluded from roots and from their own children.
     */
    public Map<String, Object> treeChildren(String userId, String tenantId,
                                            Set<String> groups, JsonNode body) {
        requireDefinition(userId, tenantId, groups, body);
        String parentField = GridRowValues.requireField(
                GridRowValues.text(body, "parentField"), "parentField");
        String idField = GridRowValues.text(body, "idField");
        if (idField == null || idField.isBlank()) {
            idField = "id";
        }
        GridRowValues.requireField(idField, "idField");
        Set<String> masked = queryTableService.effectiveMasked(userId,
                tenantId, groups, body,
                GridRowValues.text(body, "definitionKey"));
        GridRowValues.requireNotMasked(parentField, masked, "tree");
        GridRowValues.requireNotMasked(idField, masked, "tree");
        JsonNode parentIdNode = body.get("parentId");
        String parentId = parentIdNode == null || parentIdNode.isNull()
                ? null : parentIdNode.asString();
        var view = queryTableService.filteredView(userId, tenantId, groups, body);

        Map<String, Long> childCounts = new LinkedHashMap<>();
        for (ObjectNode row : view.rows()) {
            String parent = GridRowValues.bucketText(
                    GridRowValues.path(row, parentField));
            String ownId = GridRowValues.bucketText(
                    GridRowValues.path(row, idField));
            if (parent != null && !parent.equals(ownId)) {
                childCounts.merge(parent, 1L, Long::sum);
            }
        }
        List<ObjectNode> children = new ArrayList<>();
        for (ObjectNode row : view.rows()) {
            String parent = GridRowValues.bucketText(
                    GridRowValues.path(row, parentField));
            String ownId = GridRowValues.bucketText(
                    GridRowValues.path(row, idField));
            boolean isChild = parentId == null
                    ? parent == null || parent.equals(ownId)
                    : parentId.equals(parent) && !parentId.equals(ownId);
            if (isChild) {
                ObjectNode annotated = GridRowValues.maskRow(row, masked);
                long count = ownId == null ? 0
                        : childCounts.getOrDefault(ownId, 0L);
                annotated.put("hasChildren", count > 0);
                annotated.put("childCount", count);
                children.add(annotated);
            }
        }
        int total = children.size();
        List<ObjectNode> page = children.subList(0,
                Math.min(GridTypes.MAX_TREE_CHILDREN, total));
        Map<String, Object> out = new LinkedHashMap<>();
        ArrayNode items = GridRowValues.MAPPER.createArrayNode();
        page.forEach(items::add);
        out.put("items", items);
        out.put("total", total);
        out.put("truncated", total > page.size());
        return out;
    }
}
