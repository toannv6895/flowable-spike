package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectInstanceService;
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
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormDatasourceService(MasterDataService masterDataService,
                                 DataObjectInstanceService dataObjectInstanceService,
                                 ServiceExecutionService serviceExecutionService,
                                 CurrentUserContext userContext,
                                 FormQueryTableService queryTableService) {
        this.masterDataService = masterDataService;
        this.dataObjectInstanceService = dataObjectInstanceService;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
        this.queryTableService = queryTableService;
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
                    items.add(dataObjectItem(instance, labelField, valueField));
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
