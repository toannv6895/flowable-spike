package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashSet;

import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.expression.api.GridColumnDef;
import com.example.spike.expression.api.GridFormulaEngine;
import com.example.spike.expression.api.GridValue;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.GridFormulaJson;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.GridTypes;
import com.example.spike.form.domain.QueryTypes;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Safe query-table backend for the {@code queryTable} component:
 * {@code POST /api/forms/query-table} with
 * {@code {source, definitionKey?, filters:[{field, operator, value}],
 * page, perPage, sorts?}} returns {@code {items:[rows], total}}.
 *
 * <p>Safety contract: the source and every operator come from whitelists
 * ({@link QueryTypes}), field/sort names must match
 * {@link QueryTypes#FIELD_NAME_REGEX}, filter values must be scalars, and
 * filtering/sorting runs in memory over rows the caller may already see -
 * no free-form SQL, JPQL or expression is ever built from the request.
 * {@code perPage} is clamped to {@value #MAX_PER_PAGE}, {@code page} is
 * 1-based (amis convention, like the page data endpoint), filters are
 * capped at {@value #MAX_FILTERS} and sorts at {@value #MAX_SORTS}.
 * {@code sorts} accepts {@code ["field:asc", "field2:desc"]},
 * {@code [{field, direction|dir}]} or one {@code "field:asc,field2:desc"}
 * string; earlier entries win, missing values sort last in both directions.
 *
 * <p>Sources:
 * <ul>
 *   <li>{@code dataObject}: instances of {@code definitionKey} in the
 *       caller's tenant via {@link DataObjectInstanceService#listAll}
 *       (definition existence, allowedGroups and service-backed delegation
 *       included). A row is the instance {@code data} object; {@code id},
 *       {@code externalId}, {@code businessKey} and {@code definitionKey}
 *       are filled in when the data does not already carry them. Filters
 *       run on those fields.</li>
 *   <li>{@code processVariables}: running process instances, optionally
 *       narrowed by {@code definitionKey} (process definition key). Tenant
 *       isolation follows the Work module: the engine instance tenantId
 *       (blank reads as the default tenant) must equal the caller's tenant,
 *       and when the variables carry a non-blank string {@code tenantId}
 *       that differs from the caller's tenant the instance is excluded too
 *       (defence for instances started without an engine tenant). A row is
 *       the instance variables (JSON-safe) plus {@code id},
 *       {@code processDefinitionKey}, {@code businessKey}, {@code name} and
 *       {@code startTime} when not already present as variables. Filters
 *       run on the variables.</li>
 * </ul>
 *
 * <p>Comparison semantics: {@code eq}/{@code ne} compare numbers
 * numerically (numeric strings included), booleans by value, strings
 * exactly; a missing field is {@code ne} any non-null value and {@code eq}
 * only a null value. {@code gt/gte/lt/lte} compare numerically when both
 * sides are numeric, else as strings (ISO dates order correctly).
 * {@code contains} is a case-insensitive substring test on strings, or
 * element equality when the field is an array. {@code empty} matches
 * missing/null/blank-string/empty-array/empty-object; {@code notEmpty} is
 * its inverse. {@code total} counts rows after filtering, before paging.
 */
@Service
public class FormQueryTableService {

    public static final int MAX_PER_PAGE = 200;
    public static final int DEFAULT_PER_PAGE = 20;
    public static final int MAX_FILTERS = 20;
    public static final int MAX_SORTS = 5;

    private static final Pattern FIELD_NAME = Pattern.compile(QueryTypes.FIELD_NAME_REGEX);

    private record Filter(String field, String operator, JsonNode value) {
    }

    private record Sort(String field, boolean descending) {
    }

    private record Query(String source, String definitionKey, List<Filter> filters,
                         int page, int perPage, List<Sort> sorts,
                         String keyword, List<String> searchFields,
                         JsonNode filterTree) {
    }

    /** Filtered + sorted rows plus the parsed view, for grid services. */
    record FilteredView(Query query, List<ObjectNode> rows,
                        Map<String, GridValue> summary) {
        String definitionKey() { return query.definitionKey(); }
    }

    private final DataObjectInstanceService dataObjectInstanceService;
    private final RuntimeService runtimeService;
    private final CurrentUserContext userContext;
    private final ObjectProvider<RecordStore> recordStore;
    private final GridFormulaEngine gridFormula =
            GridFormulaEngine.create();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormQueryTableService(DataObjectInstanceService dataObjectInstanceService,
                                 RuntimeService runtimeService,
                                 CurrentUserContext userContext,
                                 ObjectProvider<RecordStore> recordStore) {
        this.dataObjectInstanceService = dataObjectInstanceService;
        this.runtimeService = runtimeService;
        this.userContext = userContext;
        this.recordStore = recordStore;
    }

    public Map<String, Object> query(String userId, String tenantId, Set<String> groups,
                                     JsonNode body) {
        FilteredView view = filteredView(userId, tenantId, groups, body);
        Query query = view.query();
        List<ObjectNode> filtered = view.rows();
        int total = filtered.size();
        Set<String> masked = GridRowValues.parseMaskedFields(body);
        Map<String, Object> result = new LinkedHashMap<>();

        String cursor = text(body, GridTypes.CURSOR);
        boolean cursorMode = cursor != null
                || "cursor".equals(text(body, "pagingMode"));
        List<ObjectNode> pageRows;
        if (cursorMode) {
            if (query.sorts().isEmpty()) {
                filtered = new ArrayList<>(filtered);
                filtered.sort((a, b) -> compareToCursor(a, query,
                        objectMapper.createArrayNode(), path(b, "id")));
            }
            // Keyset (seek) paging: anchor on the last row's sort
            // tuple + id tiebreaker, stable when rows are inserted
            // before the cursor. Semantics are keyset; the scan is
            // still listAll in memory (documented partial, no DB
            // pushdown on the legacy data-object store).
            List<ObjectNode> after = cursor == null ? filtered
                    : afterCursor(filtered, query, cursor);
            pageRows = after.subList(0, Math.min(query.perPage(), after.size()));
            result.put(GridTypes.HAS_MORE, after.size() > query.perPage());
            result.put(GridTypes.NEXT_CURSOR,
                    after.size() > query.perPage() && !pageRows.isEmpty()
                            ? encodeCursor(query, pageRows.get(pageRows.size() - 1))
                            : null);
        } else {
            long from = (long) (query.page() - 1) * query.perPage();
            pageRows = from < total
                    ? filtered.subList((int) from,
                            (int) Math.min(from + query.perPage(), total))
                    : List.of();
        }
        result.put(FormFields.ITEMS, GridRowValues.toArray(pageRows, masked));
        result.put(FormFields.TOTAL, total);

        List<String> groupBy = GridRowValues.parseFieldList(
                body.get(GridTypes.GROUP_BY), "groupBy", GridTypes.MAX_GROUP_FIELDS);
        List<GridAggregates.Measure> measures = GridAggregates.parseMeasures(
                body.get(GridTypes.AGGREGATES), masked);
        int minCellSize = parseMinCellSize(body);
        if (!groupBy.isEmpty()) {
            groupBy.forEach(f -> GridRowValues.requireNotMasked(f, masked, "groupBy"));
            result.put(GridTypes.GROUPS,
                    GridAggregates.groups(filtered, groupBy, measures, minCellSize));
        }
        if (!measures.isEmpty()) {
            result.put(GridTypes.SUMMARY,
                    GridAggregates.measureValues(filtered, measures, minCellSize));
        }
        if (!view.summary().isEmpty()) {
            result.put("summary", GridFormulaJson.summaryNode(
                    view.summary(), objectMapper));
        }
        ObjectNode selection = selection(body, filtered);
        if (selection != null) {
            result.put(GridTypes.SELECTION, selection);
        }
        return result;
    }

    /**
     * Rows after filters/filterTree/keyword, sorted, unpaged. The
     * single funnel every grid verb (group, header values, pivot,
     * tree, export) reads through, so tenant/allowedGroups and
     * filter semantics cannot diverge between verbs.
     */
    FilteredView filteredView(String userId, String tenantId, Set<String> groups,
                              JsonNode body) {
        Query query = parse(body);
        List<GridColumnDef> computedColumns = computedColumns(body);
        List<ObjectNode> rows = switch (query.source()) {
            case QueryTypes.SOURCE_DATA_OBJECT ->
                    dataObjectRows(userId, tenantId, groups, query.definitionKey());
            case QueryTypes.SOURCE_PROCESS_VARIABLES ->
                    processVariableRows(tenantId, query.definitionKey());
            case QueryTypes.SOURCE_RECORD ->
                    recordRows(userId, tenantId, groups, query.definitionKey());
            default -> throw invalid("Query source must be one of dataObject, processVariables, record");
        };
        // Computed row columns before filters/sort/paginate. The
        // definition travels with the component (published shape);
        // the server re-validates DAG/banned functions and only ever
        // computes over rows the caller may already see.
        if (!computedColumns.isEmpty()) {
            List<JsonNode> asJson = new ArrayList<>(rows);
            rows = new ArrayList<>(GridFormulaJson.toRows(
                    gridFormula.applyRowComputed(
                            GridFormulaJson.toMaps(asJson),
                            computedColumns, gridParams(body)),
                    objectMapper).stream()
                    .map(node -> (ObjectNode) node).toList());
        }
        List<ObjectNode> filtered = new ArrayList<>();
        for (ObjectNode row : rows) {
            if (matchesAll(row, query.filters())
                    && matchesTree(row, query.filterTree())
                    && matchesKeyword(row, query)) {
                filtered.add(row);
            }
        }
        sort(filtered, query.sorts());
        Map<String, GridValue> summary = Map.of();
        if (!computedColumns.isEmpty()) {
            // Aggregate scope = filtered + permission set; window
            // follows the sorted order. Both before pagination, so
            // every grid verb (export/pivot/group) sees the same rows.
            GridFormulaEngine.ComputedResult outcome =
                    gridFormula.applyAggregateAndWindow(
                            GridFormulaJson.toMaps(
                                    new ArrayList<>(filtered)),
                            computedColumns, gridParams(body));
            filtered = new ArrayList<>(GridFormulaJson.toRows(
                    outcome.rows(), objectMapper).stream()
                    .map(node -> (ObjectNode) node).toList());
            summary = outcome.summary();
        }
        return new FilteredView(query, filtered, summary);
    }

    static int parseMinCellSize(JsonNode body) {
        JsonNode node = body == null ? null : body.get("minCellSize");
        if (node == null || node.isNull()) {
            return 0;
        }
        if (!node.isIntegralNumber() || node.asLong() < 0 || node.asLong() > 1000) {
            throw GridRowValues.invalid("minCellSize must be an integer 0..1000");
        }
        return node.asInt();
    }

    /**
     * Selection across pages: either an explicit key set kept by the
     * client while paging, or select-all-filtered minus exclusions.
     * The server resolves it against the current filtered set, so
     * stale keys (deleted / no longer matching) drop out and the
     * count is exact. Keys are capped; truncation is reported.
     */
    private ObjectNode selection(JsonNode body, List<ObjectNode> filtered) {
        boolean allFiltered = body.has(GridTypes.SELECT_ALL_FILTERED)
                && body.get(GridTypes.SELECT_ALL_FILTERED).asBoolean(false);
        if (!allFiltered && !body.has(GridTypes.SELECTED_KEYS)) {
            return null;
        }
        String keyField = text(body, GridTypes.ROW_KEY_FIELD);
        if (keyField == null || keyField.isBlank()) {
            keyField = "id";
        }
        GridRowValues.requireField(keyField, "rowKeyField");
        Set<String> wanted = parseKeySet(body.get(
                allFiltered ? GridTypes.EXCLUDED_KEYS : GridTypes.SELECTED_KEYS));
        ArrayNode keys = objectMapper.createArrayNode();
        long count = 0;
        for (ObjectNode row : filtered) {
            String key = GridRowValues.bucketText(path(row, keyField));
            if (key == null) {
                continue;
            }
            boolean selected = allFiltered != wanted.contains(key);
            if (selected) {
                count++;
                if (keys.size() < GridTypes.MAX_SELECTION_KEYS) {
                    keys.add(key);
                }
            }
        }
        ObjectNode out = objectMapper.createObjectNode();
        out.put("mode", allFiltered ? "allFiltered" : "explicit");
        out.put("count", count);
        out.set("keys", keys);
        out.put("keysTruncated", count > keys.size());
        return out;
    }

    private Set<String> parseKeySet(JsonNode node) {
        Set<String> keys = new HashSet<>();
        if (node == null || node.isNull()) {
            return keys;
        }
        if (!node.isArray() || node.size() > GridTypes.MAX_SELECTION_KEYS) {
            throw invalid("selection keys must be an array of at most "
                    + GridTypes.MAX_SELECTION_KEYS);
        }
        for (JsonNode entry : node) {
            if (entry != null && (entry.isString() || entry.isNumber())) {
                keys.add(entry.asString());
            } else {
                throw invalid("selection keys must be strings or numbers");
            }
        }
        return keys;
    }

    // ---------- keyset cursor ----------

    private String cursorFingerprint(Query query) {
        String material = query.source() + "|" + query.definitionKey() + "|"
                + query.filters() + "|" + query.sorts() + "|" + query.keyword()
                + "|" + (query.filterTree() == null ? "" : query.filterTree().toString());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(java.util.Arrays.copyOf(hash, 12));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String encodeCursor(Query query, ObjectNode lastRow) {
        ObjectNode cursor = objectMapper.createObjectNode();
        cursor.put("v", 1);
        cursor.put("fp", cursorFingerprint(query));
        ArrayNode tuple = cursor.putArray("tuple");
        for (Sort sort : query.sorts()) {
            JsonNode value = path(lastRow, sort.field());
            tuple.add(value == null ? objectMapper.nullNode() : value.deepCopy());
        }
        JsonNode id = path(lastRow, "id");
        cursor.set("id", id == null ? objectMapper.nullNode() : id.deepCopy());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                cursor.toString().getBytes(StandardCharsets.UTF_8));
    }

    private List<ObjectNode> afterCursor(List<ObjectNode> rows, Query query,
                                         String cursorText) {
        JsonNode cursor;
        try {
            cursor = objectMapper.readTree(Base64.getUrlDecoder().decode(cursorText));
        } catch (Exception e) {
            throw invalid("cursor is malformed");
        }
        if (!cursor.isObject() || cursor.path("v").asInt(0) != 1
                || !cursorFingerprint(query).equals(text(cursor, "fp"))) {
            throw invalid("cursor does not belong to this query view");
        }
        JsonNode tuple = cursor.get("tuple");
        if (tuple == null || !tuple.isArray() || tuple.size() != query.sorts().size()) {
            throw invalid("cursor is malformed");
        }
        List<ObjectNode> after = new ArrayList<>();
        for (ObjectNode row : rows) {
            if (compareToCursor(row, query, tuple, cursor.get("id")) > 0) {
                after.add(row);
            }
        }
        return after;
    }

    /** Same ordering as sort(): missing last both directions, id tiebreak. */
    private int compareToCursor(ObjectNode row, Query query, JsonNode tuple,
                                JsonNode cursorId) {
        for (int i = 0; i < query.sorts().size(); i++) {
            Sort sort = query.sorts().get(i);
            JsonNode value = path(row, sort.field());
            JsonNode cursorValue = tuple.get(i);
            boolean missing = value == null || value.isNull();
            boolean cursorMissing = cursorValue == null || cursorValue.isNull();
            if (missing || cursorMissing) {
                if (missing != cursorMissing) {
                    return missing ? 1 : -1;
                }
                continue;
            }
            int comparison = compareForSort(value, cursorValue);
            if (comparison != 0) {
                return sort.descending() ? -comparison : comparison;
            }
        }
        JsonNode id = path(row, "id");
        if (id == null || id.isNull() || cursorId == null || cursorId.isNull()) {
            return 0;
        }
        return compareForSort(id, cursorId);
    }

    // ---------- sources ----------

    private List<ObjectNode> dataObjectRows(String userId, String tenantId, Set<String> groups,
                                            String definitionKey) {
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            List<ObjectNode> rows = new ArrayList<>();
            for (DataObjectInstance instance : dataObjectInstanceService.listAll(definitionKey)) {
                ObjectNode row = instance.data() != null && instance.data().isObject()
                        ? (ObjectNode) instance.data().deepCopy()
                        : objectMapper.createObjectNode();
                putIfAbsent(row, "id", instance.id());
                putIfAbsent(row, "externalId", instance.externalId());
                putIfAbsent(row, "businessKey", instance.businessKey());
                putIfAbsent(row, FormFields.DEFINITION_KEY, instance.definitionKey());
                putIfAbsent(row, "version", instance.version());
                rows.add(row);
            }
            return rows;
        } catch (DataObjectException e) {
            // Page cũ khai dataObject nhưng key thực chất là Record type
            // (Hồ sơ vay): nối Page-Record thay vì 404, vẫn qua cổng
            // phân quyền RecordStore theo actor/tenant.
            if (e.getStatus() == 404) {
                try {
                    return recordRows(userId, tenantId, groups, definitionKey);
                } catch (FormException recordMissing) {
                    // fall through to original datasource error
                }
            }
            throw new FormException(e.getStatus() == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.QUERY_INVALID, e.getStatus(),
                    ProblemIds.INVALID_QUERY,
                    e.getMessage());
        } finally {
            userContext.clear();
        }
    }

    private List<ObjectNode> recordRows(String userId, String tenantId,
                                        Set<String> groups, String typeKey) {
        RecordStore store = recordStore == null ? null : recordStore.getIfAvailable();
        if (store == null || userId == null || userId.isBlank()) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    ProblemIds.INVALID_QUERY, "record type not found");
        }
        ActorContext actor = new ActorContext(effectiveTenant(tenantId), userId,
                groups == null ? Set.of() : groups, ActorContext.Source.UI);
        try {
            if (store.definition(actor, typeKey).isEmpty()) {
                throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                        ProblemIds.INVALID_QUERY, "record type not found");
            }
            var page = store.query(actor, typeKey,
                    new RecordQuery(null, List.of(), null, 1000, null));
            List<ObjectNode> rows = new ArrayList<>();
            for (var record : page.items()) {
                ObjectNode row = record.data() == null
                        ? objectMapper.createObjectNode()
                        : (ObjectNode) objectMapper.valueToTree(record.data());
                putIfAbsent(row, "id", record.id().toString());
                putIfAbsent(row, "externalId", record.externalId());
                putIfAbsent(row, "businessKey", record.businessKey());
                putIfAbsent(row, FormFields.DEFINITION_KEY, record.typeKey());
                putIfAbsent(row, "status", record.status());
                rows.add(row);
            }
            return rows;
        } catch (RecordStoreException e) {
            boolean notFound = e.errorCode() != null && e.errorCode().contains("NOT_FOUND");
            throw new FormException(notFound ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.QUERY_INVALID, notFound ? 404 : 400,
                    ProblemIds.INVALID_QUERY, e.getMessage());
        }
    }

    private List<ObjectNode> processVariableRows(String tenantId, String definitionKey) {
        String tenant = effectiveTenant(tenantId);
        var processQuery = runtimeService.createProcessInstanceQuery();
        if (definitionKey != null) {
            processQuery.processDefinitionKey(definitionKey);
        }
        List<ProcessInstance> instances = processQuery.list().stream()
                .filter(i -> tenant.equals(effectiveTenant(i.getTenantId())))
                .sorted(Comparator.comparing(ProcessInstance::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        List<ObjectNode> rows = new ArrayList<>();
        for (ProcessInstance instance : instances) {
            Map<String, Object> variables = VariableViews.jsonSafeMap(
                    runtimeService.getVariables(instance.getId()));
            Object variableTenant = variables.get(FormFields.TENANT_ID);
            if (variableTenant instanceof String tenantValue && !tenantValue.isBlank()
                    && !tenant.equals(tenantValue)) {
                continue;
            }
            ObjectNode row = objectMapper.valueToTree(variables);
            putIfAbsent(row, "id", instance.getId());
            putIfAbsent(row, "processDefinitionKey", instance.getProcessDefinitionKey());
            putIfAbsent(row, "businessKey", instance.getBusinessKey());
            putIfAbsent(row, "name", instance.getName());
            putIfAbsent(row, "startTime", instance.getStartTime() == null
                    ? null : instance.getStartTime().toInstant().toString());
            rows.add(row);
        }
        return rows;
    }

    private void putIfAbsent(ObjectNode row, String field, Object value) {
        if (value != null && !row.has(field)) {
            row.set(field, objectMapper.valueToTree(value));
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    // ---------- request parsing ----------

    private Query parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("Query table request body must be a JSON object "
                    + "{source, definitionKey?, filters, page, perPage, sorts?}");
        }
        String source = text(body, FormFields.SOURCE);
        if (source == null || !QueryTypes.SOURCES.contains(source)) {
            throw invalid("Query source must be one of dataObject, processVariables, record");
        }
        String definitionKey = text(body, FormFields.DEFINITION_KEY);
        JsonNode definitionKeyNode = body.get(FormFields.DEFINITION_KEY);
        if (definitionKeyNode != null && !definitionKeyNode.isNull()
                && (definitionKey == null || definitionKey.isBlank())) {
            throw invalid("Query definitionKey must be a non-blank string");
        }
        if ((QueryTypes.SOURCE_DATA_OBJECT.equals(source)
                || QueryTypes.SOURCE_RECORD.equals(source))
                && (definitionKey == null || definitionKey.isBlank())) {
            throw invalid("dataObject/record query requires a definitionKey");
        }
        String keyword = text(body, "keyword");
        if (keyword != null && keyword.length() > 200) {
            throw invalid("Query keyword is limited to 200 characters");
        }
        return new Query(source,
                definitionKey == null || definitionKey.isBlank() ? null : definitionKey.trim(),
                parseFilters(body.get(FormFields.FILTERS)),
                Math.max(1, parseInt(body.get(FormFields.PAGE), 1, FormFields.PAGE)),
                Math.min(MAX_PER_PAGE,
                        Math.max(1, parseInt(body.get(FormFields.PER_PAGE),
                                DEFAULT_PER_PAGE, FormFields.PER_PAGE))),
                parseSorts(body.get(FormFields.SORTS)),
                keyword == null || keyword.isBlank() ? null : keyword.trim(),
                parseSearchFields(body.get(FormFields.SEARCH_FIELDS)),
                parseFilterTree(body.get(GridTypes.FILTER_TREE)));
    }

    private List<String> parseSearchFields(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > 20) {
            throw invalid("Query searchFields must be an array of "
                    + "at most 20 field names");
        }
        List<String> fields = new ArrayList<>();
        for (JsonNode entry : node) {
            if (!entry.isString()
                    || !FIELD_NAME.matcher(entry.asString()).matches()) {
                throw invalid("Query searchFields entries must be "
                        + "identifiers or dotted paths");
            }
            fields.add(entry.asString());
        }
        return fields;
    }

    /** Keyword search over searchFields (all scalar fields when empty). */
    private boolean matchesKeyword(ObjectNode row, Query query) {
        if (query.keyword() == null) {
            return true;
        }
        String needle = query.keyword().toLowerCase(Locale.ROOT);
        if (!query.searchFields().isEmpty()) {
            for (String field : query.searchFields()) {
                JsonNode value = path(row, field);
                if (value != null && !value.isNull()
                        && !value.isObject() && !value.isArray()
                        && value.asString().toLowerCase(Locale.ROOT)
                                .contains(needle)) {
                    return true;
                }
            }
            return false;
        }
        for (JsonNode value : row.values()) {
            if (value != null && !value.isNull() && !value.isObject()
                    && !value.isArray()
                    && value.asString().toLowerCase(Locale.ROOT)
                            .contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private List<Filter> parseFilters(JsonNode filtersNode) {
        if (filtersNode == null || filtersNode.isNull()) {
            return List.of();
        }
        if (!filtersNode.isArray()) {
            throw invalid("Query filters must be an array of {field, operator, value}");
        }
        if (filtersNode.size() > MAX_FILTERS) {
            throw invalid("Query filters are limited to " + MAX_FILTERS);
        }
        List<Filter> filters = new ArrayList<>();
        for (int i = 0; i < filtersNode.size(); i++) {
            JsonNode filter = filtersNode.get(i);
            if (filter == null || !filter.isObject()) {
                throw invalid("filters[" + i + "] must be an object {field, operator, value}");
            }
            String field = text(filter, FormFields.FIELD);
            if (field == null || !FIELD_NAME.matcher(field).matches()) {
                throw invalid("filters[" + i + "] field must be an identifier or dotted path");
            }
            String operator = text(filter, FormFields.OPERATOR);
            if (operator == null || !QueryTypes.OPERATORS.contains(operator)) {
                throw invalid("filters[" + i + "] operator must be one of "
                        + "eq, ne, gt, gte, lt, lte, contains, notContains, "
                    + "startsWith, endsWith, in, notIn, between, empty, notEmpty");
            }
            JsonNode value = filter.get(FormFields.VALUE);
            validateFilterValue(i, operator, value);
            filters.add(new Filter(field, operator, value));
        }
        return filters;
    }

    private List<Sort> parseSorts(JsonNode sortsNode) {
        if (sortsNode == null || sortsNode.isNull()) {
            return List.of();
        }
        List<Sort> sorts = new ArrayList<>();
        if (sortsNode.isString()) {
            for (String entry : sortsNode.asString().split(",")) {
                if (!entry.isBlank()) {
                    sorts.add(parseSortEntry(entry.trim()));
                }
            }
        } else if (sortsNode.isArray()) {
            for (JsonNode entry : sortsNode) {
                if (entry != null && entry.isString()) {
                    sorts.add(parseSortEntry(entry.asString().trim()));
                } else if (entry != null && entry.isObject()) {
                    String field = text(entry, FormFields.FIELD);
                    String direction = text(entry, FormFields.DIRECTION);
                    if (direction == null) {
                        direction = text(entry, FormFields.DIR);
                    }
                    sorts.add(sortOf(field, direction));
                } else {
                    throw invalid("Sorts entries must be \"field:asc|desc\" strings "
                            + "or {field, direction} objects");
                }
            }
        } else {
            throw invalid("Sorts must be an array or a \"field:asc,field2:desc\" string");
        }
        if (sorts.size() > MAX_SORTS) {
            throw invalid("Sorts are limited to " + MAX_SORTS);
        }
        return sorts;
    }

    private Sort parseSortEntry(String entry) {
        int colon = entry.lastIndexOf(':');
        if (colon < 0) {
            return sortOf(entry, QueryTypes.DIR_ASC);
        }
        return sortOf(entry.substring(0, colon).trim(), entry.substring(colon + 1).trim());
    }

    private Sort sortOf(String field, String direction) {
        if (field == null || !FIELD_NAME.matcher(field).matches()) {
            throw invalid("Sort field must be an identifier or dotted path");
        }
        if (direction == null || direction.isBlank()
                || QueryTypes.DIR_ASC.equalsIgnoreCase(direction)) {
            return new Sort(field, false);
        }
        if (QueryTypes.DIR_DESC.equalsIgnoreCase(direction)) {
            return new Sort(field, true);
        }
        throw invalid("Sort direction must be asc or desc");
    }

    private int parseInt(JsonNode value, int fallback, String field) {
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isIntegralNumber()) {
            throw invalid("Query " + field + " must be an integer");
        }
        long parsed = value.asLong();
        return parsed > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) parsed;
    }

    // ---------- filtering / sorting ----------

    private void validateFilterValue(int index, String operator, JsonNode value) {
        if (QueryTypes.VALUELESS_OPERATORS.contains(operator)) {
            return;
        }
        if (QueryTypes.ARRAY_VALUE_OPERATORS.contains(operator)) {
            int expectedSize = QueryTypes.OP_BETWEEN.equals(operator) ? 2 : -1;
            if (value == null || !value.isArray() || value.isEmpty()
                    || value.size() > 200
                    || (expectedSize > 0 && value.size() != expectedSize)) {
                throw invalid("filters[" + index + "] operator " + operator
                        + " requires an array value"
                        + (expectedSize > 0 ? " of exactly 2 scalars" : ""));
            }
            for (JsonNode entry : value) {
                if (entry == null || entry.isObject() || entry.isArray()) {
                    throw invalid("filters[" + index + "] values must be scalars");
                }
            }
            return;
        }
        if (value == null || value.isObject() || value.isArray()) {
            throw invalid("filters[" + index + "] requires a scalar value");
        }
    }

    /** Filter-builder tree validation: and/or/not over leaf filters. */
    private JsonNode parseFilterTree(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        int[] budget = {GridTypes.MAX_FILTER_TREE_NODES};
        validateTreeNode(node, 0, budget);
        return node;
    }

    private void validateTreeNode(JsonNode node, int depth, int[] budget) {
        if (node == null || !node.isObject() || depth > GridTypes.MAX_FILTER_TREE_DEPTH
                || --budget[0] < 0) {
            throw invalid("filterTree exceeds depth/node limits or is malformed");
        }
        String op = text(node, "op");
        if (QueryTypes.TREE_AND.equals(op) || QueryTypes.TREE_OR.equals(op)) {
            JsonNode children = node.get("children");
            if (children == null || !children.isArray() || children.isEmpty()
                    || children.size() > 50) {
                throw invalid("filterTree " + op + " requires 1..50 children");
            }
            children.forEach(child -> validateTreeNode(child, depth + 1, budget));
            return;
        }
        if (QueryTypes.TREE_NOT.equals(op)) {
            validateTreeNode(node.get("child"), depth + 1, budget);
            return;
        }
        if (op != null) {
            throw invalid("filterTree op must be and, or or not");
        }
        // Leaf: same whitelist as flat filters.
        String field = text(node, FormFields.FIELD);
        if (field == null || !FIELD_NAME.matcher(field).matches()) {
            throw invalid("filterTree leaf field must be an identifier or dotted path");
        }
        String operator = text(node, FormFields.OPERATOR);
        if (operator == null || !QueryTypes.OPERATORS.contains(operator)) {
            throw invalid("filterTree leaf operator is not whitelisted");
        }
        validateFilterValue(0, operator, node.get(FormFields.VALUE));
    }

    private boolean matchesTree(ObjectNode row, JsonNode node) {
        if (node == null) {
            return true;
        }
        String op = text(node, "op");
        if (QueryTypes.TREE_AND.equals(op)) {
            for (JsonNode child : node.get("children")) {
                if (!matchesTree(row, child)) {
                    return false;
                }
            }
            return true;
        }
        if (QueryTypes.TREE_OR.equals(op)) {
            for (JsonNode child : node.get("children")) {
                if (matchesTree(row, child)) {
                    return true;
                }
            }
            return false;
        }
        if (QueryTypes.TREE_NOT.equals(op)) {
            return !matchesTree(row, node.get("child"));
        }
        Filter leaf = new Filter(text(node, FormFields.FIELD),
                text(node, FormFields.OPERATOR), node.get(FormFields.VALUE));
        return matches(path(row, leaf.field()), leaf);
    }

    private boolean textMatch(JsonNode actual, JsonNode expected, boolean prefix) {
        if (actual == null || !actual.isString() || expected == null
                || !expected.isString()) {
            return false;
        }
        String value = actual.asString().toLowerCase(Locale.ROOT);
        String needle = expected.asString().toLowerCase(Locale.ROOT);
        return prefix ? value.startsWith(needle) : value.endsWith(needle);
    }

    private boolean inValue(JsonNode actual, JsonNode expectedArray) {
        if (expectedArray == null || !expectedArray.isArray()) {
            return false;
        }
        for (JsonNode entry : expectedArray) {
            if (equalsValue(actual, entry)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAll(ObjectNode row, List<Filter> filters) {
        for (Filter filter : filters) {
            if (!matches(path(row, filter.field()), filter)) {
                return false;
            }
        }
        return true;
    }

    private boolean matches(JsonNode actual, Filter filter) {
        JsonNode expected = filter.value();
        return switch (filter.operator()) {
            case QueryTypes.OP_EMPTY -> isEmpty(actual);
            case QueryTypes.OP_NOT_EMPTY -> !isEmpty(actual);
            case QueryTypes.OP_EQ -> equalsValue(actual, expected);
            case QueryTypes.OP_NE -> !equalsValue(actual, expected);
            case QueryTypes.OP_CONTAINS -> containsValue(actual, expected);
            case QueryTypes.OP_NOT_CONTAINS -> !isEmpty(actual)
                    && !containsValue(actual, expected);
            case QueryTypes.OP_STARTS_WITH -> textMatch(actual, expected, true);
            case QueryTypes.OP_ENDS_WITH -> textMatch(actual, expected, false);
            case QueryTypes.OP_IN -> inValue(actual, expected);
            case QueryTypes.OP_NOT_IN -> !isEmpty(actual)
                    && !inValue(actual, expected);
            case QueryTypes.OP_BETWEEN -> ordered(actual, expected.get(0), c -> c >= 0)
                    && ordered(actual, expected.get(1), c -> c <= 0);
            case QueryTypes.OP_GT -> ordered(actual, expected, c -> c > 0);
            case QueryTypes.OP_GTE -> ordered(actual, expected, c -> c >= 0);
            case QueryTypes.OP_LT -> ordered(actual, expected, c -> c < 0);
            case QueryTypes.OP_LTE -> ordered(actual, expected, c -> c <= 0);
            default -> false;
        };
    }

    private boolean isEmpty(JsonNode value) {
        return value == null || value.isNull()
                || (value.isString() && value.asString().isBlank())
                || ((value.isArray() || value.isObject()) && value.isEmpty());
    }

    private boolean equalsValue(JsonNode actual, JsonNode expected) {
        boolean actualMissing = actual == null || actual.isNull();
        boolean expectedNull = expected == null || expected.isNull();
        if (actualMissing || expectedNull) {
            return actualMissing && expectedNull;
        }
        BigDecimal actualNumber = asNumber(actual);
        BigDecimal expectedNumber = asNumber(expected);
        if (actualNumber != null && expectedNumber != null) {
            return actualNumber.compareTo(expectedNumber) == 0;
        }
        if (actual.isBoolean() || expected.isBoolean()) {
            return actual.isBoolean() && expected.isBoolean()
                    && actual.asBoolean() == expected.asBoolean();
        }
        return actual.isString() && expected.isString()
                && actual.asString().equals(expected.asString());
    }

    private boolean containsValue(JsonNode actual, JsonNode expected) {
        if (actual == null || expected == null || expected.isNull()) {
            return false;
        }
        if (actual.isString() && expected.isString()) {
            return actual.asString().toLowerCase(Locale.ROOT)
                    .contains(expected.asString().toLowerCase(Locale.ROOT));
        }
        if (actual.isArray()) {
            for (JsonNode element : actual) {
                if (equalsValue(element, expected)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Ordered comparison; missing/incomparable values never match. */
    private boolean ordered(JsonNode actual, JsonNode expected,
                            java.util.function.IntPredicate test) {
        Integer comparison = compareOrdered(actual, expected);
        return comparison != null && test.test(comparison);
    }

    private Integer compareOrdered(JsonNode actual, JsonNode expected) {
        if (actual == null || actual.isNull() || expected == null || expected.isNull()
                || actual.isObject() || actual.isArray()
                || actual.isBoolean() || expected.isBoolean()) {
            return null;
        }
        BigDecimal actualNumber = asNumber(actual);
        BigDecimal expectedNumber = asNumber(expected);
        if (actualNumber != null && expectedNumber != null) {
            return actualNumber.compareTo(expectedNumber);
        }
        String actualText = actual.isString() ? actual.asString() : actual.toString();
        String expectedText = expected.isString() ? expected.asString() : expected.toString();
        return actualText.compareTo(expectedText);
    }

    private void sort(List<ObjectNode> rows, List<Sort> sorts) {
        if (sorts.isEmpty()) {
            return;
        }
        rows.sort((left, right) -> {
            for (Sort sort : sorts) {
                JsonNode leftValue = path(left, sort.field());
                JsonNode rightValue = path(right, sort.field());
                boolean leftMissing = leftValue == null || leftValue.isNull();
                boolean rightMissing = rightValue == null || rightValue.isNull();
                if (leftMissing || rightMissing) {
                    if (leftMissing != rightMissing) {
                        return leftMissing ? 1 : -1;
                    }
                    continue;
                }
                int comparison = compareForSort(leftValue, rightValue);
                if (comparison != 0) {
                    return sort.descending() ? -comparison : comparison;
                }
            }
            // Deterministic total order: id tiebreaker (keyset cursor
            // and stable paging both need it). Rows without id keep
            // their relative order (stable sort).
            JsonNode leftId = path(left, "id");
            JsonNode rightId = path(right, "id");
            if (leftId == null || leftId.isNull()
                    || rightId == null || rightId.isNull()) {
                return 0;
            }
            return compareForSort(leftId, rightId);
        });
    }

    private int compareForSort(JsonNode left, JsonNode right) {
        BigDecimal leftNumber = asNumber(left);
        BigDecimal rightNumber = asNumber(right);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.compareTo(rightNumber);
        }
        if (left.isBoolean() && right.isBoolean()) {
            return Boolean.compare(left.asBoolean(), right.asBoolean());
        }
        String leftText = left.isString() ? left.asString() : left.toString();
        String rightText = right.isString() ? right.asString() : right.toString();
        int comparison = String.CASE_INSENSITIVE_ORDER.compare(leftText, rightText);
        return comparison != 0 ? comparison : leftText.compareTo(rightText);
    }

    private BigDecimal asNumber(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isString()) {
            try {
                return new BigDecimal(node.asString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** Dotted-path lookup, e.g. filter/sort field "customer.name". */
    private JsonNode path(JsonNode row, String fieldPath) {
        JsonNode current = row;
        for (String segment : fieldPath.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private FormException invalid(String message) {
        return new FormException(ErrorCodes.QUERY_INVALID, 400, ProblemIds.INVALID_QUERY, message);
    }

    /** Computed columns from body.computedColumns or body.columns. */
    private List<GridColumnDef> computedColumns(JsonNode body) {
        JsonNode node = body.get("computedColumns");
        List<GridColumnDef> columns = node != null && node.isArray()
                ? GridFormulaJson.columns(node)
                : GridFormulaJson.columns(body);
        List<GridColumnDef> computed = columns.stream()
                .filter(GridColumnDef::isComputed).toList();
        if (!computed.isEmpty()) {
            List<String> problems =
                    gridFormula.validateComputedColumns(columns);
            if (!problems.isEmpty()) {
                throw invalid("Computed column definition invalid: "
                        + String.join("; ", problems));
            }
        }
        return computed;
    }

    private Map<String, GridValue> gridParams(JsonNode body) {
        Map<String, String> request = new LinkedHashMap<>();
        for (String key : List.of("periodStart", "periodEnd",
                "businessDate", "openingBalance")) {
            String value = text(body, key);
            if (value != null) {
                request.put(key, value);
            }
        }
        return GridFormulaJson.params(body, request);
    }
}
