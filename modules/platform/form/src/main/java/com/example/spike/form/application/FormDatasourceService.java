package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceRegistry;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FilterNode;
import com.example.spike.datasource.api.FilterOp;
import com.example.spike.datasource.api.PageRequest;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.QueryResult;
import com.example.spike.form.api.DatasourceTypes;
import com.example.spike.form.api.FormFields;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.dataobject.api.DataObjectDefaults;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDatasources;
import com.example.spike.form.api.FormException;
import com.example.spike.masterdata.api.MasterDataService;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataException;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Resolves component datasources to normalized {@code {items:[{label,value}]}}
 * options: master-data collections, data object instances and Service
 * Registry operations, mapped via the datasource's
 * {@code labelField}/{@code valueField} when configured.
 */
@Service
public class FormDatasourceService implements FormDatasources {

    private final MasterDataService masterDataService;
    private final DataObjectInstanceService dataObjectInstanceService;
    private final ServiceExecutionService serviceExecutionService;
    private final CurrentUserContext userContext;
    private final FormQueryTableService queryTableService;
    private final ObjectProvider<DataDictionaryService> dictionaryService;
    private final ObjectProvider<RecordStore> recordStore;
    private final ObjectProvider<DataSourceRegistry> dataSourceRegistry;
    private final ObjectProvider<com.example.spike.dataobject.api.GridDataQuery> gridQuery;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormDatasourceService(MasterDataService masterDataService,
                                 DataObjectInstanceService dataObjectInstanceService,
                                 ServiceExecutionService serviceExecutionService,
                                 CurrentUserContext userContext,
                                 FormQueryTableService queryTableService,
                                 ObjectProvider<DataDictionaryService> dictionaryService,
                                 ObjectProvider<RecordStore> recordStore,
                                 ObjectProvider<DataSourceRegistry> dataSourceRegistry,
                                 ObjectProvider<com.example.spike.dataobject.api.GridDataQuery> gridQuery) {
        this.masterDataService = masterDataService;
        this.dataObjectInstanceService = dataObjectInstanceService;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
        this.queryTableService = queryTableService;
        this.dictionaryService = dictionaryService;
        this.recordStore = recordStore;
        this.dataSourceRegistry = dataSourceRegistry;
        this.gridQuery = gridQuery;
    }

    /**
     * Unified autocomplete (ERP catalog picker): server-side search over
     * masterData / dataObject / serviceRegistry / dictionary enum / record
     * type. Body {datasource, query?, parameters?, limit?}; parameters are
     * dependent-field equality filters already resolved by the renderer,
     * searchFields name the source fields the query matches (default
     * label/value plus code/name), limit is clamped 1..1000 (default 20).
     * Items keep raw source fields so the renderer can fill sibling
     * variables (name/unit/price/stock) from the chosen row. Tenant and
     * permission gates of each source apply unchanged; an unknown source
     * in this tenant is 404, never another tenant's rows.
     */
    public Map<String, Object> autocomplete(String userId, String tenantId,
                                            Set<String> groups, JsonNode body) {
        JsonNode ds = body == null ? null : body.get(FormFields.DATASOURCE);
        if (ds == null || !ds.isObject()) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "datasource is required");
        }
        String type = firstText(ds, FormFields.TYPE, FormFields.KIND);
        String query = body.hasNonNull(FormFields.QUERY_TEXT)
                && body.get(FormFields.QUERY_TEXT).isString()
                ? body.get(FormFields.QUERY_TEXT).asString() : "";
        int limit = body.hasNonNull(FormFields.LIMIT)
                && body.get(FormFields.LIMIT).isNumber()
                ? Math.max(1, Math.min(1000, body.get(FormFields.LIMIT).asInt()))
                : 20;
        JsonNode parameters = body.get(FormFields.PARAMETERS);
        if (parameters == null || parameters.isNull()) {
            parameters = ds.get(FormFields.PARAMETERS);
        }
        String labelField = textOf(ds, FormFields.LABEL_FIELD);
        String valueField = textOf(ds, FormFields.VALUE_FIELD);
        List<String> searchFields = searchFields(ds, labelField, valueField);
        // QA Q2 S6/S9: data-object lookup pushes down (exact total,
        // no 200-row fetch cap reported as total) and masked fields
        // are rejected/stripped on every lookup surface.
        if (DatasourceTypes.DATA_OBJECT.equals(type)) {
            Map<String, Object> pushed = dataObjectLookup(userId, tenantId,
                    groups, body, ds, parameters, query, searchFields,
                    labelField, valueField, limit);
            if (pushed != null) {
                return pushed;
            }
        }
        Map<String, Object> result = switch (type == null ? "" : type) {
            case DatasourceTypes.MASTER_DATA -> masterDataItems(tenantId,
                    textOf(ds, FormFields.COLLECTION_KEY), labelField, valueField,
                    parameters);
            case DatasourceTypes.DATA_OBJECT -> dataObjectItems(userId, tenantId,
                    groups, textOf(ds, FormFields.DEFINITION_KEY), labelField,
                    valueField, parameters);
            case DatasourceTypes.SERVICE_REGISTRY -> serviceAutocomplete(userId,
                    tenantId, groups, ds, parameters, query, labelField, valueField);
            case DatasourceTypes.DICTIONARY -> dictionaryItems(tenantId, ds);
            case DatasourceTypes.RECORD -> recordItems(userId, tenantId, groups, ds,
                    parameters, query, searchFields, labelField, valueField, limit);
            case DatasourceTypes.REGISTRY -> registryItems(userId, tenantId, groups,
                    ds, parameters, query, labelField, valueField, limit);
            default -> throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "unsupported datasource type");
        };
        // Q2 S6: columns[] echo+validate, value/label/raw split,
        // total + cursor paging. Without columns/cursor the legacy
        // shape is kept (raw added additively).
        JsonNode columnsNode = body.get("columns");
        if (columnsNode == null || columnsNode.isNull()) {
            columnsNode = ds.get("columns");
        }
        List<Map<String, Object>> columns = parseLookupColumns(columnsNode);
        String cursor = body.hasNonNull("cursor")
                && body.get("cursor").isString()
                ? body.get("cursor").asString() : null;
        int offset = decodeLookupCursor(cursor);
        ArrayNode items;
        Long total;
        if (DatasourceTypes.RECORD.equals(type)
                || DatasourceTypes.REGISTRY.equals(type)) {
            items = (ArrayNode) result.get("items");
            total = result.get("total") instanceof Number number
                    ? number.longValue() : null;
        } else {
            ArrayNode source = result.get("items") instanceof ArrayNode array
                    ? array : objectMapper.createArrayNode();
            ArrayNode filtered = filterItems(source, query,
                    searchFields, 1000);
            // Honest total: when a fetch/filter cap may have cut the
            // set, total is absent instead of the cap value.
            boolean capped = filtered.size() >= 1000
                    || DatasourceTypes.DATA_OBJECT.equals(type)
                            && source.size() >= DataObjectDefaults.MAX_PAGE_SIZE;
            total = capped ? null : (long) filtered.size();
            items = filtered;
        }
        validateLookupColumns(columns, items, type, ds, userId, tenantId,
                groups);
        validateLookupParameters(parameters, items, columns);
        int from = Math.min(offset, items.size());
        int to = Math.min(from + limit, items.size());
        ArrayNode page = objectMapper.createArrayNode();
        for (int i = from; i < to; i++) {
            page.add(lookupItem((ObjectNode) items.get(i), columns));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page);
        if (!columns.isEmpty()) {
            out.put("columns", columns);
        }
        if (total != null) {
            out.put("total", total);
        }
        if (to < items.size()) {
            out.put("nextCursor", encodeLookupCursor(to));
        }
        return out;
    }

    /**
     * Data-object lookup via GridDataQuery pushdown: exact total,
     * offset paging in the database, masked (sensitive) fields
     * rejected as label/value/search/column/parameter and stripped
     * from raw. Returns null to fall back to the legacy item path
     * (no grid bean, dotted/empty parameters whose equality
     * semantics the pushdown cannot express, or a set too broad to
     * count — then total is absent, never the fetch cap).
     */
    private Map<String, Object> dataObjectLookup(String userId,
            String tenantId, Set<String> groups, JsonNode body, JsonNode ds,
            JsonNode parameters, String query, List<String> searchFields,
            String labelField, String valueField, int limit) {
        var grid = gridQuery.getIfAvailable();
        String definitionKey = textOf(ds, FormFields.DEFINITION_KEY);
        if (grid == null || definitionKey == null) {
            return null;
        }
        Map<String, Object> paramFilters = parameterFilters(parameters);
        boolean useFallback = paramFilters.entrySet().stream().anyMatch(
                entry -> entry.getKey().contains(".")
                        || entry.getValue() == null
                        || String.valueOf(entry.getValue()).isBlank());
        JsonNode columnsNode = body.get("columns");
        if (columnsNode == null || columnsNode.isNull()) {
            columnsNode = ds.get("columns");
        }
        List<Map<String, Object>> columns = parseLookupColumns(columnsNode);
        String cursor = body.hasNonNull("cursor")
                && body.get("cursor").isString()
                ? body.get("cursor").asString() : null;
        int offset = decodeLookupCursor(cursor);
        Set<String> masked = new java.util.HashSet<>(
                queryTableService.effectiveMasked(userId, tenantId, groups,
                        body, definitionKey));
        // Schema gate: cross-tenant/nonexistent 404 and allowedGroups
        // surface synchronously, same as the item path.
        Set<String> known = new LinkedHashSet<>(Set.of("value", "label",
                "id", "externalId", "businessKey", "version"));
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        com.example.spike.dataobject.api.GridDataQuery.Result result;
        try {
            grid.schema(definitionKey).fields().forEach(f -> {
                known.add(f.field());
                if (f.masked()) {
                    masked.add(f.field());
                }
            });
            requireLookupNotMasked(labelField, masked, "labelField");
            requireLookupNotMasked(valueField, masked, "valueField");
            searchFields.forEach(f -> requireLookupNotMasked(f, masked,
                    "searchFields"));
            columns.forEach(c -> requireLookupNotMasked(
                    String.valueOf(c.get("field")), masked, "columns"));
            paramFilters.keySet().forEach(f -> requireLookupNotMasked(f,
                    masked, "parameters"));
            if (useFallback) {
                return null;
            }
            if (known.size() > 6) {
                for (Map<String, Object> column : columns) {
                    String field = String.valueOf(column.get("field"));
                    if (!known.contains(field) && !known.contains(
                            field.split("\\.")[0])) {
                        throw lookupValidation(field, "Trường " + field
                                + " không có trong nguồn dữ liệu");
                    }
                }
                for (String field : paramFilters.keySet()) {
                    if (!known.contains(field)) {
                        throw lookupValidation(field, "Trường lọc " + field
                                + " không có trong nguồn dữ liệu");
                    }
                }
            }
            List<com.example.spike.dataobject.api.GridDataQuery.Filter>
                    filters = new ArrayList<>();
            if (parameters != null && parameters.isObject()) {
                parameters.properties().forEach(entry -> filters.add(
                        new com.example.spike.dataobject.api
                                .GridDataQuery.Filter(entry.getKey(), "eq",
                                        entry.getValue())));
            }
            List<String> keywordFields = searchFields.stream()
                    .filter(f -> !"label".equals(f) && !"value".equals(f)
                            || f.equals(labelField) || f.equals(valueField))
                    .distinct().toList();
            result = grid.query(new com.example.spike.dataobject.api
                    .GridDataQuery.Request(definitionKey, filters,
                            query == null || query.isBlank() ? null : query,
                            keywordFields, List.of(), offset, limit, null,
                            List.of(), List.of()));
        } catch (DataObjectException e) {
            if ("GRID_QUERY_TOO_BROAD".equals(e.getErrorCode())) {
                return null;
            }
            throw FormQueryTableService.mapDataObjectError(e);
        } finally {
            userContext.clear();
        }
        ArrayNode page = objectMapper.createArrayNode();
        for (var row : result.rows()) {
            ObjectNode item = row.data() != null && row.data().isObject()
                    ? (ObjectNode) row.data().deepCopy()
                    : objectMapper.createObjectNode();
            masked.forEach(item::remove);
            JsonNode value = !isBlank(valueField)
                    ? path(item, valueField)
                    : firstPresent(item, "value", "id", "key");
            JsonNode label = !isBlank(labelField)
                    ? path(item, labelField)
                    : firstPresent(item, "label", "name", "title");
            Object fallback = row.externalId() != null
                    ? row.externalId() : row.id();
            Object valueObject = value != null
                    ? ConditionEvaluator.toJava(value) : fallback;
            Object labelObject = label != null
                    ? ConditionEvaluator.toJava(label) : valueObject;
            item.put("label", labelObject == null ? ""
                    : String.valueOf(labelObject));
            item.set("value", objectMapper.valueToTree(valueObject));
            page.add(lookupItem(item, columns));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page);
        if (!columns.isEmpty()) {
            out.put("columns", columns);
        }
        out.put("total", result.total());
        if (offset + page.size() < result.total()) {
            out.put("nextCursor", encodeLookupCursor(offset + page.size()));
        }
        return out;
    }

    private void requireLookupNotMasked(String field, Set<String> masked,
                                        String what) {
        if (field == null || field.isBlank()) {
            return;
        }
        String root = field.split("\\.")[0];
        if (masked.contains(field) || masked.contains(root)) {
            throw lookupValidation(field, "Trường " + field
                    + " bị che và không dùng được ở " + what);
        }
    }

    private List<Map<String, Object>> parseLookupColumns(JsonNode node) {
        List<Map<String, Object>> columns = new ArrayList<>();
        if (node == null || node.isNull()) {
            return columns;
        }
        if (!node.isArray() || node.size() > 50) {
            throw lookupValidation("columns",
                    "columns phải là mảng tối đa 50 cột");
        }
        for (JsonNode entry : node) {
            String field = entry != null && entry.isObject()
                    ? textOf(entry, "field") : null;
            if (field == null || !field.matches(
                    "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")) {
                throw lookupValidation(String.valueOf(field),
                        "Cột lookup không hợp lệ: " + field);
            }
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("field", field);
            String label = textOf(entry, "label");
            column.put("label", label == null || label.isBlank()
                    ? field : label);
            if (entry.hasNonNull("width")) {
                column.put("width", entry.get("width").asInt());
            }
            String format = textOf(entry, "format");
            if (format != null) {
                column.put("format", format);
            }
            columns.add(column);
        }
        return columns;
    }

    private void validateLookupColumns(List<Map<String, Object>> columns,
                                       ArrayNode items, String type,
                                       JsonNode ds, String userId,
                                       String tenantId, Set<String> groups) {
        if (columns.isEmpty()) {
            return;
        }
        Set<String> known = new LinkedHashSet<>(Set.of("value", "label"));
        items.forEach(item -> item.propertyNames().forEach(known::add));
        if (items.isEmpty()
                && DatasourceTypes.DATA_OBJECT.equals(type)) {
            // Empty source: validate against the definition schema.
            var grid = gridQuery.getIfAvailable();
            String definitionKey = textOf(ds, FormFields.DEFINITION_KEY);
            if (grid != null && definitionKey != null) {
                userContext.set(new CurrentUserContext.Principal(userId,
                        tenantId, groups == null ? Set.of() : groups));
                try {
                    grid.schema(definitionKey).fields()
                            .forEach(f -> known.add(f.field()));
                } catch (RuntimeException ignored) {
                    // unknown definition already 404s on the item path
                } finally {
                    userContext.clear();
                }
            }
        }
        if (known.size() <= 2) {
            return; // cannot prove fields unknown on an empty source
        }
        for (Map<String, Object> column : columns) {
            String field = String.valueOf(column.get("field"));
            if (!known.contains(field) && !known.contains(
                    field.split("\\.")[0])) {
                throw lookupValidation(field,
                        "Trường " + field + " không có trong nguồn dữ liệu");
            }
        }
    }

    private void validateLookupParameters(JsonNode parameters,
                                          ArrayNode items,
                                          List<Map<String, Object>> columns) {
        if (parameters == null || !parameters.isObject() || items.isEmpty()) {
            return;
        }
        Set<String> known = new LinkedHashSet<>(Set.of("value", "label"));
        items.forEach(item -> item.propertyNames().forEach(known::add));
        columns.forEach(c -> known.add(String.valueOf(c.get("field"))));
        parameters.propertyNames().forEach(field -> {
            if (!known.contains(field)
                    && !known.contains(field.split("\\.")[0])) {
                throw lookupValidation(field,
                        "Trường lọc " + field
                                + " không có trong nguồn dữ liệu");
            }
        });
    }

    private FormException lookupValidation(String field, String message) {
        return new FormException(
                com.example.spike.form.domain.GridTypes.VALIDATION, 400,
                com.example.spike.form.domain.ProblemIds.INVALID_QUERY,
                message,
                Map.of("errors", List.of(Map.of(
                        "rowIndex", 0, "field", field,
                        "severity", "error", "code", "unknown-field",
                        "message", message)),
                        "warnings", List.of()));
    }

    private ObjectNode lookupItem(ObjectNode item,
                                  List<Map<String, Object>> columns) {
        ObjectNode out = objectMapper.createObjectNode();
        if (item.has("value")) {
            out.set("value", item.get("value").deepCopy());
        }
        out.put("label", item.path("label").asString(""));
        ObjectNode raw = out.putObject("raw");
        if (columns.isEmpty()) {
            item.properties().forEach(entry -> {
                if (!"label".equals(entry.getKey())
                        && !"value".equals(entry.getKey())) {
                    raw.set(entry.getKey(), entry.getValue().deepCopy());
                    out.set(entry.getKey(), entry.getValue().deepCopy());
                }
            });
        } else {
            for (Map<String, Object> column : columns) {
                String field = String.valueOf(column.get("field"));
                JsonNode value = path(item, field);
                raw.set(field, value == null
                        ? objectMapper.nullNode() : value.deepCopy());
            }
        }
        return out;
    }

    private String encodeLookupCursor(int offset) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("offset:" + offset)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private int decodeLookupCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            String decoded = new String(java.util.Base64.getUrlDecoder()
                    .decode(cursor), java.nio.charset.StandardCharsets.UTF_8);
            if (!decoded.startsWith("offset:")) {
                throw new IllegalArgumentException();
            }
            return Math.max(0, Integer.parseInt(decoded.substring(7)));
        } catch (RuntimeException e) {
            throw lookupValidation("cursor", "Con trỏ phân trang không hợp lệ");
        }
    }

    /**
     * Registry source ({@code {type:"registry", sourceId, fields?}}):
     * catalog/query contract of ADR-0013, so permission and masking are
     * enforced by the registry before rows reach the picker. Dependent
     * parameters naming a declared field become equality filters; the
     * rest bind provider definition parameters (API operation inputs).
     * Items keep raw row fields for sibling fill, label/value normalised.
     */
    public Map<String, Object> registryItems(String userId, String tenantId,
            Set<String> groups, JsonNode ds, JsonNode parameters, String query,
            String labelField, String valueField, int limit) {
        String sourceId = textOf(ds, FormFields.SOURCE_ID);
        if (isBlank(sourceId)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "sourceId is required");
        }
        DataSourceRegistry registry = dataSourceRegistry.getIfAvailable();
        if (registry == null) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    "data source not found");
        }
        DataSourceActor actor = new DataSourceActor(tenantId, userId,
                groups == null ? Set.of() : groups);
        try {
            DataSourceDescriptor descriptor = registry.describe(actor, sourceId);
            Set<String> declared = new LinkedHashSet<>();
            for (FieldDescriptor field : descriptor.fields()) {
                declared.add(field.key());
            }
            String label = firstDeclared(labelField, declared,
                    "label", "name", "title", "id");
            String value = firstDeclared(valueField, declared,
                    "value", "id", "key");
            Set<String> fields = new LinkedHashSet<>();
            JsonNode declaredFields = ds.get(FormFields.FIELDS);
            if (declaredFields != null && declaredFields.isArray()) {
                declaredFields.forEach(node -> {
                    if (node.isString() && !node.asString().isBlank()) {
                        fields.add(node.asString());
                    }
                });
            }
            if (label != null) {
                fields.add(label);
            }
            if (value != null) {
                fields.add(value);
            }
            List<FilterNode> filters = new ArrayList<>();
            Map<String, Object> providerParameters = new LinkedHashMap<>();
            parameterFilters(parameters).forEach((key, bound) -> {
                if (declared.contains(key)) {
                    filters.add(new FilterNode.Comparison(key, FilterOp.EQ, bound));
                } else {
                    providerParameters.put(key, bound);
                }
            });
            FilterNode filter = filters.isEmpty() ? null
                    : filters.size() == 1 ? filters.get(0)
                    : new FilterNode.And(filters);
            QueryResult result = registry.query(actor, sourceId, new QueryRequest(
                    List.copyOf(fields), filter, List.of(),
                    PageRequest.of(0, limit),
                    query == null || query.isBlank() ? null : query,
                    providerParameters));
            ArrayNode items = objectMapper.createArrayNode();
            for (Map<String, Object> row : result.rows()) {
                ObjectNode item = objectMapper.valueToTree(row);
                Object labelValue = label == null ? null : row.get(label);
                item.put("label", labelValue == null ? ""
                        : String.valueOf(labelValue));
                item.set("value", objectMapper.valueToTree(
                        value == null ? null : row.get(value)));
                items.add(item);
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("items", items);
            view.put("total", result.total());
            return view;
        } catch (DataSourceException e) {
            throw new FormException(e.getStatus() == 404
                    ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, e.getStatus(), e.getMessage());
        }
    }

    private String firstDeclared(String configured, Set<String> declared,
                                 String... fallbacks) {
        if (configured != null) {
            return configured;
        }
        for (String fallback : fallbacks) {
            if (declared.contains(fallback)) {
                return fallback;
            }
        }
        return declared.isEmpty() ? null : declared.iterator().next();
    }

    private Map<String, Object> serviceAutocomplete(String userId, String tenantId,
            Set<String> groups, JsonNode ds, JsonNode parameters, String query,
            String labelField, String valueField) {
        // The operation receives the typed query as q/query inputs (an API
        // catalog can search server-side); returned rows are still filtered
        // here so an operation ignoring q cannot flood the picker.
        ObjectNode merged = objectMapper.createObjectNode();
        if (parameters != null && parameters.isObject()) {
            parameters.properties().forEach(e -> merged.set(e.getKey(), e.getValue()));
        }
        if (query != null && !query.isBlank()) {
            if (!merged.has("q")) {
                merged.put("q", query);
            }
            if (!merged.has("query")) {
                merged.put("query", query);
            }
        }
        return serviceRegistryItems(userId, tenantId, groups,
                textOf(ds, FormFields.SERVICE_KEY),
                textOf(ds, FormFields.OPERATION_KEY), merged, labelField, valueField);
    }

    /** Dictionary enum type values as options (labels from the type). */
    public Map<String, Object> dictionaryItems(String tenantId, JsonNode ds) {
        String dictionaryKey = textOf(ds, FormFields.DICTIONARY_KEY);
        String typeName = textOf(ds, FormFields.TYPE_NAME);
        if (isBlank(dictionaryKey) || isBlank(typeName)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "dictionaryKey and typeName are required");
        }
        DataDictionaryService service = dictionaryService.getIfAvailable();
        if (service == null) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    "dictionary not found");
        }
        try {
            var definition = service.getRequired(tenantId, dictionaryKey);
            var type = definition.type(typeName);
            if (type == null || type.enumValues() == null) {
                throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                        "dictionary type not found");
            }
            ArrayNode items = objectMapper.createArrayNode();
            for (String value : type.enumValues()) {
                String label = type.labels() == null ? value
                        : type.labels().getOrDefault(value, value);
                ObjectNode item = itemNode(label, value);
                item.put("code", value);
                item.put("name", label);
                items.add(item);
            }
            return Map.of("items", items);
        } catch (DataDictionaryException e) {
            throw new FormException(e.getStatus() == 404
                    ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, e.getStatus(), e.getMessage());
        }
    }

    /**
     * Record-type catalog (customer/product/...): query and dependent
     * parameters push into the record store, whose single gate enforces
     * tenant + type + row/field policy for this actor. Search fields are
     * intersected with the published definition so a stale config cannot
     * probe undeclared fields; sensitive fields never search or fill.
     */
    public Map<String, Object> recordItems(String userId, String tenantId,
            Set<String> groups, JsonNode ds, JsonNode parameters, String query,
            List<String> searchFields, String labelField, String valueField,
            int limit) {
        String typeKey = textOf(ds, FormFields.TYPE_KEY);
        if (isBlank(typeKey) || isBlank(userId) || isBlank(tenantId)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "typeKey and an authenticated user are required");
        }
        RecordStore store = recordStore.getIfAvailable();
        if (store == null) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    "record type not found");
        }
        ActorContext actor = new ActorContext(tenantId, userId,
                groups == null ? Set.of() : groups, ActorContext.Source.UI);
        try {
            var definition = store.definition(actor, typeKey).orElseThrow(() ->
                    new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                            "record type not found"));
            Set<String> declared = new java.util.LinkedHashSet<>();
            Set<String> sensitive = new java.util.LinkedHashSet<>();
            definition.safeFields().forEach(field -> {
                if (!field.sensitive()) {
                    declared.add(field.name());
                } else {
                    sensitive.add(field.name());
                }
            });
            requireLookupNotMasked(labelField, sensitive, "labelField");
            requireLookupNotMasked(valueField, sensitive, "valueField");
            searchFields.forEach(f -> requireLookupNotMasked(f, sensitive,
                    "searchFields"));
            List<RecordQuery.FilterNode> filters = new ArrayList<>();
            parameterFilters(parameters).forEach((field, value) -> {
                if (declared.contains(field)) {
                    filters.add(new RecordQuery.FilterNode.Comparison(field,
                            RecordQuery.FilterOp.EQ, value));
                }
            });
            if (query != null && !query.isBlank()) {
                List<RecordQuery.FilterNode> any = new ArrayList<>();
                for (String field : searchFields) {
                    if (declared.contains(field)) {
                        any.add(new RecordQuery.FilterNode.Comparison(field,
                                RecordQuery.FilterOp.CONTAINS, query.trim()));
                    }
                }
                if (!any.isEmpty()) {
                    filters.add(new RecordQuery.FilterNode.Or(any));
                }
            }
            RecordQuery.FilterNode filter = filters.isEmpty() ? null
                    : filters.size() == 1 ? filters.get(0)
                            : new RecordQuery.FilterNode.And(filters);
            var page = store.query(actor, typeKey,
                    new RecordQuery(filter, List.of(), null, limit, null));
            ArrayNode items = objectMapper.createArrayNode();
            for (RecordView record : page.items()) {
                ObjectNode item = (ObjectNode) objectMapper.valueToTree(
                        record.data() == null ? Map.of() : record.data());
                sensitive.forEach(item::remove);
                Object value = pick(record, valueField, "code", "id", "key");
                Object label = pick(record, labelField, "name", "label", "title");
                if (label == null) {
                    label = value;
                }
                item.put("label", label == null ? "" : String.valueOf(label));
                item.set("value", objectMapper.valueToTree(value));
                item.put("recordId", record.id().toString());
                items.add(item);
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("items", items);
            view.put("total", page.totalCount());
            return view;
        } catch (RecordStoreException e) {
            boolean notFound = e.errorCode() != null
                    && e.errorCode().contains("NOT_FOUND");
            throw new FormException(notFound ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, notFound ? 404 : 400,
                    e.getMessage());
        }
    }

    private Object pick(RecordView record, String field, String... fallbacks) {
        if (!isBlank(field) && record.data() != null
                && record.data().get(field) != null) {
            return record.data().get(field);
        }
        if (record.data() != null) {
            for (String fallback : fallbacks) {
                if (record.data().get(fallback) != null) {
                    return record.data().get(fallback);
                }
            }
        }
        return record.businessKey() != null ? record.businessKey()
                : record.id().toString();
    }

    private List<String> searchFields(JsonNode ds, String labelField,
                                      String valueField) {
        List<String> fields = new ArrayList<>();
        JsonNode configured = ds.get(FormFields.SEARCH_FIELDS);
        if (configured != null && configured.isArray()) {
            configured.forEach(node -> {
                if (node.isString() && !node.asString().isBlank()) {
                    fields.add(node.asString().trim());
                }
            });
        }
        if (fields.isEmpty()) {
            for (String field : new String[] {valueField, labelField,
                    "code", "name", "label", "value"}) {
                if (!isBlank(field) && !fields.contains(field)) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }

    /** Case-insensitive contains over searchFields (+label/value), capped. */
    private ArrayNode filterItems(Object items, String query,
                                  List<String> searchFields, int limit) {
        ArrayNode out = objectMapper.createArrayNode();
        if (!(items instanceof ArrayNode array)) {
            return out;
        }
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (JsonNode item : array) {
            if (out.size() >= limit) {
                break;
            }
            if (needle.isEmpty() || matchesQuery(item, needle, searchFields)) {
                out.add(item);
            }
        }
        return out;
    }

    private boolean matchesQuery(JsonNode item, String needle,
                                 List<String> searchFields) {
        List<String> fields = new ArrayList<>(searchFields);
        fields.add("label");
        fields.add("value");
        for (String field : fields) {
            JsonNode value = path(item, field);
            if (value != null && String.valueOf(ConditionEvaluator.toJava(value)).toLowerCase(Locale.ROOT)
                    .contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String textOf(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() && !value.asString().isBlank()
                ? value.asString() : null;
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = textOf(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /** Query-table rows for page datatables (step 4 contract). */
    @Override
    public Map<String, Object> queryTable(String userId, String tenantId,
                                          Set<String> groups, JsonNode body) {
        return queryTableService.query(userId, tenantId, groups, body);
    }

    /**
     * Data object datasource ({@code {type:"dataObject", definitionKey}}):
     * the tenant's instances of the definition (first page, at most
     * {@link DataObjectDefaults#MAX_PAGE_SIZE}), mapped from each instance's
     * data via labelField/valueField (dotted paths allowed); without mapping
     * label falls back to label/name/title, value to value/id/key, then to
     * the instance externalId/id. Unknown definition is 404, a definition
     * whose allowedGroups exclude the caller is 403, both as form datasource
     * errors. Service-backed definitions resolve through their search
     * operation, like the data object API itself.
     */
    public Map<String, Object> dataObjectItems(String userId, String tenantId, Set<String> groups,
                                               String definitionKey,
                                               String labelField, String valueField) {
        return dataObjectItems(userId, tenantId, groups, definitionKey,
                labelField, valueField, null);
    }

    /**
     * Runtime-9: {@code parameters} lọc nhất quán như serviceRegistry —
     * mỗi parameter là equality trên field (đường chấm được) của data
     * instance; giá trị rỗng chỉ khớp field rỗng/thiếu (cha chưa chọn
     * không trả toàn bộ). Không parameters = toàn bộ như trước.
     */
    @Override
    public Map<String, Object> dataObjectItems(String userId, String tenantId, Set<String> groups,
                                               String definitionKey,
                                               String labelField, String valueField,
                                               JsonNode parameters) {
        if (isBlank(definitionKey)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "definitionKey is required");
        }
        Map<String, Object> filters = parameterFilters(parameters);
        Set<String> masked = queryTableService.effectiveMasked(userId,
                tenantId, groups, objectMapper.createObjectNode(),
                definitionKey);
        requireLookupNotMasked(labelField, masked, "labelField");
        requireLookupNotMasked(valueField, masked, "valueField");
        filters.keySet().forEach(f -> requireLookupNotMasked(f, masked,
                "parameters"));
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            List<DataObjectInstance> instances;
            if (filters.keySet().stream().anyMatch(key -> key.contains("."))) {
                instances = dataObjectInstanceService.listAll(definitionKey);
            } else {
                Map<String, String> searchFilters = new LinkedHashMap<>();
                filters.forEach((key, value) -> searchFilters.put(key,
                        value == null ? "" : String.valueOf(value)));
                instances = dataObjectInstanceService.search(definitionKey, null,
                        searchFilters, 0, DataObjectDefaults.MAX_PAGE_SIZE).items();
            }
            ArrayNode items = objectMapper.createArrayNode();
            for (DataObjectInstance instance : instances) {
                if (items.size() >= DataObjectDefaults.MAX_PAGE_SIZE) {
                    break;
                }
                if (matchesFilters(filters,
                        key -> ConditionEvaluator.toJava(path(instance.data(), key)))) {
                    ObjectNode item = dataObjectItem(instance, labelField,
                            valueField);
                    masked.forEach(item::remove);
                    items.add(item);
                }
            }
            return Map.of("items", items);
        } catch (DataObjectException e) {
            throw new FormException(e.getStatus() == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, e.getStatus(), e.getMessage());
        } finally {
            userContext.clear();
        }
    }

    /**
     * Option values of a data-object datasource without the renderer's
     * first-page cap, for server-side existence checks on submit
     * (W2-FORMPAGE-RUNTIME1-EXIST): a record the picker offered on a later
     * page must not be rejected, and a ghost must not pass just because
     * the tenant has more than one page of records. Same tenant,
     * allowedGroups and parameter filtering as {@link #dataObjectItems}.
     */
    public List<JsonNode> dataObjectOptionValues(String userId, String tenantId,
                                                 Set<String> groups,
                                                 String definitionKey,
                                                 String labelField, String valueField,
                                                 JsonNode parameters) {
        if (isBlank(definitionKey)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "definitionKey is required");
        }
        Map<String, Object> filters = parameterFilters(parameters);
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            List<JsonNode> values = new java.util.ArrayList<>();
            for (DataObjectInstance instance
                    : dataObjectInstanceService.listAll(definitionKey)) {
                if (matchesFilters(filters,
                        key -> ConditionEvaluator.toJava(path(instance.data(), key)))) {
                    values.add(dataObjectItem(instance, labelField, valueField)
                            .get("value"));
                }
            }
            return values;
        } catch (DataObjectException e) {
            throw new FormException(e.getStatus() == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, e.getStatus(), e.getMessage());
        } finally {
            userContext.clear();
        }
    }

    private ObjectNode dataObjectItem(DataObjectInstance instance,
                                      String labelField, String valueField) {
        JsonNode data = instance.data();
        JsonNode value = !isBlank(valueField) ? path(data, valueField)
                : firstPresent(data, "value", "id", "key");
        JsonNode label = !isBlank(labelField) ? path(data, labelField)
                : firstPresent(data, "label", "name", "title");
        Object fallback = instance.externalId() != null ? instance.externalId() : instance.id();
        Object valueObject = value != null ? ConditionEvaluator.toJava(value) : fallback;
        Object labelObject = label != null ? ConditionEvaluator.toJava(label) : valueObject;
        // Raw data fields ở lại trên item (như serviceRegistry adv-8):
        // cột tuỳ biến + lọc parameters phía page resolve được.
        ObjectNode item = data != null && data.isObject()
                ? (ObjectNode) data.deepCopy() : objectMapper.createObjectNode();
        item.put("label", labelObject == null ? "" : String.valueOf(labelObject));
        item.set("value", objectMapper.valueToTree(valueObject));
        return item;
    }

    public Map<String, Object> masterDataItems(String tenantId, String collectionKey,
                                               String labelField, String valueField) {
        return masterDataItems(tenantId, collectionKey, labelField, valueField, null);
    }

    /**
     * Runtime-9: {@code parameters} lọc equality trên field/attributes
     * của item (vd province trong attributes), nhất quán dataObject/
     * serviceRegistry. Giá trị rỗng không trả toàn bộ.
     */
    @Override
    public Map<String, Object> masterDataItems(String tenantId, String collectionKey,
                                               String labelField, String valueField,
                                               JsonNode parameters) {
        Map<String, Object> filters = parameterFilters(parameters);
        try {
            ArrayNode items = objectMapper.createArrayNode();
            for (MasterDataCollection.Item item : masterDataService.items(tenantId, collectionKey)) {
                if (!matchesFilters(filters, key -> masterDataField(item, key))) {
                    continue;
                }
                Object label = isBlank(labelField) ? item.label() : masterDataField(item, labelField);
                Object value = isBlank(valueField)
                        ? (item.value() != null ? item.value() : item.id())
                        : masterDataField(item, valueField);
                ObjectNode node = itemNode(label, value);
                node.put("id", item.id());
                if (item.attributes() != null) {
                    item.attributes().forEach((key, attribute) -> {
                        if (!node.has(key)) {
                            node.set(key, objectMapper.valueToTree(attribute));
                        }
                    });
                    node.set("attributes", objectMapper.valueToTree(item.attributes()));
                }
                items.add(node);
            }
            return Map.of("items", items);
        } catch (MasterDataException e) {
            throw new FormException(e.getStatus() == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, e.getStatus(), e.getMessage());
        }
    }

    public Map<String, Object> serviceRegistryItems(String userId, String tenantId, Set<String> groups,
                                                    String serviceKey, String operationKey,
                                                    JsonNode parameters, String labelField, String valueField) {
        return serviceRegistryItems(userId, tenantId, groups, serviceKey,
                operationKey, parameters, null, labelField, valueField);
    }

    /**
     * Service operation result without losing data (adv-8): {@code items}
     * keeps the normalized label/value options but each item also carries
     * the raw row fields (custom table columns resolve), {@code rows} is
     * the raw row array, {@code data} the untouched result, and a raw
     * object result's own fields are spread at the top level so a
     * service button's responseMapping ({@code total}, {@code status}, …)
     * reads real values instead of silently mapping nothing. Form
     * {@code variables} sent by a service button become operation inputs;
     * explicit {@code parameters} win on a name clash.
     */
    public Map<String, Object> serviceRegistryItems(String userId, String tenantId, Set<String> groups,
                                                    String serviceKey, String operationKey,
                                                    JsonNode parameters, JsonNode variables,
                                                    String labelField, String valueField) {
        JsonNode result = executeServiceRegistry(userId, tenantId, groups, serviceKey, operationKey,
                parameters, variables);
        Map<String, Object> view = new LinkedHashMap<>();
        if (result != null && result.isObject()) {
            result.properties().forEach(entry -> {
                if (!"items".equals(entry.getKey())
                        && !"rows".equals(entry.getKey())
                        && !"data".equals(entry.getKey())) {
                    view.put(entry.getKey(), entry.getValue().deepCopy());
                }
            });
        }
        ArrayNode rows = rawRows(result);
        view.put("items", normalize(result, labelField, valueField));
        view.put("rows", rows);
        view.put("data", result == null ? objectMapper.nullNode()
                : result.deepCopy());
        view.putIfAbsent("total", rows.size());
        return view;
    }

    private JsonNode executeServiceRegistry(String userId, String tenantId, Set<String> groups,
                                            String serviceKey, String operationKey, JsonNode parameters) {
        return executeServiceRegistry(userId, tenantId, groups, serviceKey,
                operationKey, parameters, null);
    }

    private JsonNode executeServiceRegistry(String userId, String tenantId, Set<String> groups,
                                            String serviceKey, String operationKey,
                                            JsonNode parameters, JsonNode variables) {
        if (isBlank(serviceKey) || isBlank(operationKey)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "serviceKey and operationKey are required");
        }
        Map<String, Object> inputs = new LinkedHashMap<>();
        if (variables != null && !variables.isNull()) {
            if (!variables.isObject()) {
                throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                        "variables must be a JSON object");
            }
            inputs.putAll(objectMapper.convertValue(variables,
                    new TypeReference<Map<String, Object>>() {
                    }));
        }
        if (parameters != null && !parameters.isNull()) {
            if (!parameters.isObject()) {
                throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                        "parameters must be a JSON object");
            }
            inputs.putAll(objectMapper.convertValue(parameters, new TypeReference<Map<String, Object>>() {
            }));
        }
        // Token propagation override from datasource config:
        // parameters {_propagationMode,_audience,_scope} configure
        // OBO/token-exchange for this call and are NOT sent to the
        // service as inputs. The user token itself never leaves the
        // server (CurrentUserContext, set by security filters).
        Object mode = inputs.remove("_propagationMode");
        Object audience = inputs.remove("_audience");
        Object scope = inputs.remove("_scope");
        if (mode != null || audience != null || scope != null) {
            userContext.setPropagationOverride(
                    new CurrentUserContext.PropagationOverride(
                            mode == null ? null : String.valueOf(mode),
                            audience == null ? null : String.valueOf(audience),
                            scope == null ? null : String.valueOf(scope)));
        }
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            return serviceExecutionService.executeRaw(serviceKey, operationKey, inputs);
        } catch (ServiceRegistryException e) {
            throw new FormException(e.getStatus() == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                    : ErrorCodes.DATASOURCE_INVALID, e.getStatus(), e.getMessage());
        } finally {
            userContext.clearPropagationOverride();
            userContext.clear();
        }
    }

    /**
     * Raw rows of a Service Registry operation for page datatables: the array
     * result (or the array wrapped under items/results/data/content) as-is,
     * scalar rows wrapped as {value}. Same tenant/identity handling and error
     * mapping as {@link #serviceRegistryItems}.
     */
    @Override
    public ArrayNode serviceRegistryRows(String userId, String tenantId, java.util.Set<String> groups,
                                         String serviceKey, String operationKey, JsonNode parameters) {
        JsonNode result = executeServiceRegistry(userId, tenantId, groups, serviceKey, operationKey,
                parameters);
        return rawRows(result);
    }

    private ArrayNode rawRows(JsonNode result) {
        ArrayNode rows = objectMapper.createArrayNode();
        JsonNode raw = rowsOf(result);
        if (raw == null || raw.isNull()) {
            return rows;
        }
        if (raw.isArray()) {
            raw.forEach(row -> rows.add(row.isObject() ? row.deepCopy() : scalarRow(row)));
        } else {
            rows.add(raw.isObject() ? raw.deepCopy() : scalarRow(raw));
        }
        return rows;
    }

    private ObjectNode scalarRow(JsonNode row) {
        ObjectNode node = objectMapper.createObjectNode();
        node.set("value", row == null ? objectMapper.nullNode() : row.deepCopy());
        return node;
    }

    /** Array result, or an object wrapping one under items/results/data/content. */
    private JsonNode rowsOf(JsonNode result) {
        if (result != null && result.isObject()) {
            for (String wrapper : new String[]{"items", "results", "data", "content"}) {
                JsonNode wrapped = result.get(wrapper);
                if (wrapped != null && wrapped.isArray()) {
                    return wrapped;
                }
            }
        }
        return result;
    }

    private ArrayNode normalize(JsonNode result, String labelField, String valueField) {
        ArrayNode items = objectMapper.createArrayNode();
        JsonNode rows = rowsOf(result);
        if (rows == null || rows.isNull()) {
            return items;
        }
        if (rows.isArray()) {
            rows.forEach(row -> items.add(mapRow(row, labelField, valueField)));
        } else {
            items.add(mapRow(rows, labelField, valueField));
        }
        return items;
    }

    private ObjectNode mapRow(JsonNode row, String labelField, String valueField) {
        if (row == null || !row.isObject()) {
            Object scalar = ConditionEvaluator.toJava(row);
            return itemNode(scalar, scalar);
        }
        JsonNode value = !isBlank(valueField) ? path(row, valueField) : firstPresent(row, "value", "id", "key");
        JsonNode label = !isBlank(labelField) ? path(row, labelField) : firstPresent(row, "label", "name", "title");
        if (value == null) {
            value = label;
        }
        if (label == null) {
            label = value;
        }
        // Raw row fields stay on the item (adv-8): custom columns and
        // responseMapping paths beyond label/value must resolve.
        ObjectNode item = (ObjectNode) row.deepCopy();
        Object labelObject = ConditionEvaluator.toJava(label);
        item.put("label", labelObject == null ? "" : String.valueOf(labelObject));
        item.set("value", objectMapper.valueToTree(
                ConditionEvaluator.toJava(value)));
        return item;
    }

    private JsonNode firstPresent(JsonNode row, String... fields) {
        for (String field : fields) {
            JsonNode value = row.get(field);
            if (value != null && !value.isNull()) {
                return value;
            }
        }
        return null;
    }

    /** Dotted-path lookup, e.g. labelField "customer.name". */
    private JsonNode path(JsonNode row, String fieldPath) {
        JsonNode current = row;
        for (String segment : fieldPath.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        return current == null || current.isNull() ? null : current;
    }

    private Object masterDataField(MasterDataCollection.Item item, String field) {
        return switch (field) {
            case "id" -> item.id();
            case "label" -> item.label();
            case "value" -> item.value() != null ? item.value() : item.id();
            case "sortOrder" -> item.sortOrder();
            case "favorite" -> item.favorite();
            default -> {
                String attribute = field.startsWith("attributes.")
                        ? field.substring("attributes.".length()) : field;
                yield item.attributes() == null ? null : item.attributes().get(attribute);
            }
        };
    }

    private ObjectNode itemNode(Object label, Object value) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("label", label == null ? "" : String.valueOf(label));
        node.set("value", objectMapper.valueToTree(value));
        return node;
    }

    /** Parameters phải là object; scalar giữ nguyên kiểu để so sánh. */
    private Map<String, Object> parameterFilters(JsonNode parameters) {
        if (parameters == null || parameters.isNull()) {
            return Map.of();
        }
        if (!parameters.isObject()) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "parameters must be a JSON object");
        }
        Map<String, Object> filters = new LinkedHashMap<>();
        parameters.properties().forEach(entry -> {
            if (!entry.getKey().matches("[A-Za-z_][A-Za-z0-9_.]*")) {
                throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                        "invalid parameter name");
            }
            filters.put(entry.getKey(), ConditionEvaluator.toJava(entry.getValue()));
        });
        return filters;
    }

    private boolean matchesFilters(Map<String, Object> filters,
                                   java.util.function.Function<String, Object> field) {
        for (Map.Entry<String, Object> filter : filters.entrySet()) {
            if (!scalarEquals(field.apply(filter.getKey()), filter.getValue())) {
                return false;
            }
        }
        return true;
    }

    /** Equality scalar: số so theo giá trị, còn lại theo chuỗi; rỗng khớp thiếu/rỗng. */
    private boolean scalarEquals(Object actual, Object expected) {
        String actualText = actual == null ? "" : String.valueOf(actual).trim();
        String expectedText = expected == null ? "" : String.valueOf(expected).trim();
        if (actualText.isEmpty() || expectedText.isEmpty()) {
            return actualText.isEmpty() && expectedText.isEmpty();
        }
        try {
            return new BigDecimal(actualText).compareTo(new BigDecimal(expectedText)) == 0;
        } catch (NumberFormatException e) {
            return actualText.equals(expectedText);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
