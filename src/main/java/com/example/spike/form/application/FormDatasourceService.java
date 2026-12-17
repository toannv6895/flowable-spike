package com.example.spike.form.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.application.DataObjectInstanceService;
import com.example.spike.dataobject.domain.DataObjectDefaults;
import com.example.spike.dataobject.domain.DataObjectException;
import com.example.spike.dataobject.domain.DataObjectInstance;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormException;
import com.example.spike.masterdata.application.MasterDataService;
import com.example.spike.masterdata.domain.MasterDataCollection;
import com.example.spike.masterdata.domain.MasterDataException;
import com.example.spike.serviceregistry.application.CurrentUserContext;
import com.example.spike.serviceregistry.application.ServiceExecutionService;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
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
public class FormDatasourceService {

    private final MasterDataService masterDataService;
    private final DataObjectInstanceService dataObjectInstanceService;
    private final ServiceExecutionService serviceExecutionService;
    private final CurrentUserContext userContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormDatasourceService(MasterDataService masterDataService,
                                 DataObjectInstanceService dataObjectInstanceService,
                                 ServiceExecutionService serviceExecutionService,
                                 CurrentUserContext userContext) {
        this.masterDataService = masterDataService;
        this.dataObjectInstanceService = dataObjectInstanceService;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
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
        if (isBlank(definitionKey)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "definitionKey is required");
        }
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            DataObjectInstance.Page page = dataObjectInstanceService.search(
                    definitionKey, null, Map.of(), 0, DataObjectDefaults.MAX_PAGE_SIZE);
            ArrayNode items = objectMapper.createArrayNode();
            for (DataObjectInstance instance : page.items()) {
                items.add(dataObjectItem(instance, labelField, valueField));
            }
            return Map.of("items", items);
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
        return itemNode(labelObject, valueObject);
    }

    public Map<String, Object> masterDataItems(String tenantId, String collectionKey,
                                               String labelField, String valueField) {
        try {
            ArrayNode items = objectMapper.createArrayNode();
            for (MasterDataCollection.Item item : masterDataService.items(tenantId, collectionKey)) {
                Object label = isBlank(labelField) ? item.label() : masterDataField(item, labelField);
                Object value = isBlank(valueField)
                        ? (item.value() != null ? item.value() : item.id())
                        : masterDataField(item, valueField);
                items.add(itemNode(label, value));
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
        JsonNode result = executeServiceRegistry(userId, tenantId, groups, serviceKey, operationKey,
                parameters);
        return Map.of("items", normalize(result, labelField, valueField));
    }

    private JsonNode executeServiceRegistry(String userId, String tenantId, Set<String> groups,
                                            String serviceKey, String operationKey, JsonNode parameters) {
        if (isBlank(serviceKey) || isBlank(operationKey)) {
            throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                    "serviceKey and operationKey are required");
        }
        Map<String, Object> inputs = new LinkedHashMap<>();
        if (parameters != null && !parameters.isNull()) {
            if (!parameters.isObject()) {
                throw new FormException(ErrorCodes.DATASOURCE_INVALID, 400,
                        "parameters must be a JSON object");
            }
            inputs = objectMapper.convertValue(parameters, new TypeReference<Map<String, Object>>() {
            });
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
    public ArrayNode serviceRegistryRows(String userId, String tenantId, java.util.Set<String> groups,
                                         String serviceKey, String operationKey, JsonNode parameters) {
        JsonNode result = executeServiceRegistry(userId, tenantId, groups, serviceKey, operationKey,
                parameters);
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
        return itemNode(ConditionEvaluator.toJava(label), ConditionEvaluator.toJava(value));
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

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
