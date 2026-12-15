package com.example.spike.page.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.application.FormDatasourceService;
import com.example.spike.form.domain.DatasourceTypes;
import com.example.spike.form.domain.FormException;
import com.example.spike.masterdata.application.MasterDataService;
import com.example.spike.masterdata.domain.MasterDataCollection;
import com.example.spike.masterdata.domain.MasterDataException;
import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageComponentTypes;
import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.page.domain.PageException;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ProblemIds;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.domain.SlaDefinition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Resolves a page datatable datasource to rows: {@code {items:[rows],
 * total}}. The component is chosen by {@code componentId} when given, else
 * the first datatable component with a datasource. Supported datasources:
 * masterData (collection items), serviceRegistry (raw operation rows),
 * slaDefinitions (tenant SLA definitions) and static options. A missing
 * datasource target is a 404 with problemId {@code datasourceNotFound}.
 *
 * <p>Whichever datasource produced the rows, the amis CRUD query
 * ({@code page/perPage/orderBy/orderDir/keyword}) is applied to them by
 * {@link PageRowQuery}: keyword filter (on the definition's filterField when
 * it names a row field, else every string value), sort, then pagination,
 * with {@code total} counted after filtering and before pagination.
 */
@Service
public class PageDataService {

    private final PageDefinitionService definitionService;
    private final MasterDataService masterDataService;
    private final SlaDefinitionService slaDefinitionService;
    private final FormDatasourceService formDatasourceService;
    private final PageRowQuery rowQuery;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PageDataService(PageDefinitionService definitionService,
                           MasterDataService masterDataService,
                           SlaDefinitionService slaDefinitionService,
                           FormDatasourceService formDatasourceService,
                           PageRowQuery rowQuery) {
        this.definitionService = definitionService;
        this.masterDataService = masterDataService;
        this.slaDefinitionService = slaDefinitionService;
        this.formDatasourceService = formDatasourceService;
        this.rowQuery = rowQuery;
    }

    public Map<String, Object> data(String userId, String tenantId, Set<String> groups,
                                    String pageKey, String componentId, PageDataQuery query) {
        JsonNode definition = definitionService.getRequired(tenantId, pageKey, null);
        JsonNode component = resolveComponent(definition, pageKey, componentId);
        JsonNode datasource = component.get(PageFields.DATASOURCE);
        ArrayNode rows = resolveRows(userId, tenantId, groups, datasource);
        List<JsonNode> rowList = new ArrayList<>();
        rows.forEach(rowList::add);
        PageRowQuery.Result result = rowQuery.apply(rowList,
                filterField(definition, component), query);
        ArrayNode items = objectMapper.createArrayNode();
        result.items().forEach(items::add);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put(PageFields.ITEMS, items);
        view.put(PageFields.TOTAL, result.total());
        return view;
    }

    /**
     * The keyword filter field declared on the datatable component, else on
     * the page definition (the frontend builder writes it in both places);
     * legacy {@code searchField} and {@code filter:{field}} shapes are read
     * too, mirroring the frontend normalize step.
     */
    private String filterField(JsonNode definition, JsonNode component) {
        String fromComponent = filterFieldOf(component);
        return fromComponent != null ? fromComponent : filterFieldOf(definition);
    }

    private String filterFieldOf(JsonNode node) {
        String filterField = text(node, PageFields.FILTER_FIELD);
        if (filterField == null) {
            filterField = text(node, PageFields.SEARCH_FIELD);
        }
        if (filterField == null && node != null) {
            filterField = text(node.get(PageFields.FILTER), PageFields.FIELD);
        }
        return filterField;
    }

    private JsonNode resolveComponent(JsonNode definition, String pageKey, String componentId) {
        JsonNode components = definition.get(PageFields.COMPONENTS);
        if (componentId != null && !componentId.isBlank()) {
            if (components != null && components.isArray()) {
                for (JsonNode component : components) {
                    if (componentId.equals(text(component, PageFields.ID))) {
                        if (!hasDatasource(component)) {
                            throw noDatasource(pageKey);
                        }
                        return component;
                    }
                }
            }
            throw new PageException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                    ProblemIds.COMPONENT_NOT_FOUND,
                    "Component " + componentId + " not found on page " + pageKey);
        }
        if (components != null && components.isArray()) {
            for (JsonNode component : components) {
                if (PageComponentTypes.DATATABLE.equals(text(component, PageFields.TYPE))
                        && hasDatasource(component)) {
                    return component;
                }
            }
            for (JsonNode component : components) {
                if (hasDatasource(component)) {
                    return component;
                }
            }
        }
        throw noDatasource(pageKey);
    }

    private PageException noDatasource(String pageKey) {
        return new PageException(ErrorCodes.DATASOURCE_INVALID, 404,
                ProblemIds.PAGE_HAS_NO_DATASOURCE,
                "Page " + pageKey + " has no datatable datasource to resolve");
    }

    private boolean hasDatasource(JsonNode component) {
        JsonNode datasource = component == null ? null : component.get(PageFields.DATASOURCE);
        return datasource != null && datasource.isObject();
    }

    private ArrayNode resolveRows(String userId, String tenantId, Set<String> groups,
                                  JsonNode datasource) {
        String type = text(datasource, PageFields.TYPE);
        if (type == null || type.isBlank()) {
            type = text(datasource, PageFields.KIND);
        }
        if (type == null) {
            type = "";
        }
        return switch (type) {
            case DatasourceTypes.SLA_DEFINITIONS -> slaDefinitionRows(tenantId);
            case DatasourceTypes.MASTER_DATA -> masterDataRows(tenantId,
                    text(datasource, PageFields.COLLECTION_KEY));
            case DatasourceTypes.SERVICE_REGISTRY -> serviceRegistryRows(userId, tenantId, groups,
                    datasource);
            case DatasourceTypes.STATIC -> staticRows(datasource.get(PageFields.OPTIONS));
            default -> throw new PageException(ErrorCodes.DATASOURCE_INVALID, 400,
                    ProblemIds.INVALID_DATASOURCE, "Unsupported datasource type " + type);
        };
    }

    private ArrayNode slaDefinitionRows(String tenantId) {
        ArrayNode rows = objectMapper.createArrayNode();
        for (SlaDefinition definition : slaDefinitionService.list(tenantId)) {
            ObjectNode row = objectMapper.createObjectNode();
            row.put("key", definition.key());
            row.put("name", definition.name());
            row.put("description", definition.description());
            row.put("tenantId", definition.effectiveTenant());
            row.put("version", definition.version());
            row.put("slaType", definition.effectiveSlaType());
            row.put("businessCalendarType", definition.effectiveCalendarType());
            row.put("businessCalendarValue", definition.businessCalendarValue());
            row.put("timezone", definition.timezone());
            row.put("completionDueDateValue", definition.completionDueDateValue());
            row.put("completionDueDateTimeUnit", definition.completionDueDateTimeUnit());
            row.put("inProgressStartDueDateValue", definition.inProgressStartDueDateValue());
            row.put("inProgressStartDueDateTimeUnit", definition.inProgressStartDueDateTimeUnit());
            rows.add(row);
        }
        return rows;
    }

    private ArrayNode masterDataRows(String tenantId, String collectionKey) {
        ArrayNode rows = objectMapper.createArrayNode();
        try {
            for (MasterDataCollection.Item item : masterDataService.items(tenantId, collectionKey)) {
                ObjectNode row = objectMapper.createObjectNode();
                row.put("id", item.id());
                row.put("label", item.label());
                row.put("value", item.value() != null ? item.value() : item.id());
                row.put("sortOrder", item.sortOrder());
                row.put("favorite", item.favorite());
                row.set("attributes", objectMapper.valueToTree(
                        item.attributes() == null ? Map.of() : item.attributes()));
                rows.add(row);
            }
        } catch (MasterDataException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
        return rows;
    }

    private ArrayNode serviceRegistryRows(String userId, String tenantId, Set<String> groups,
                                          JsonNode datasource) {
        try {
            return formDatasourceService.serviceRegistryRows(userId, tenantId, groups,
                    text(datasource, PageFields.SERVICE_KEY),
                    text(datasource, PageFields.OPERATION_KEY),
                    datasource.get(PageFields.PARAMETERS));
        } catch (FormException e) {
            throw datasourceError(e.getStatus(), e.getMessage());
        }
    }

    private ArrayNode staticRows(JsonNode options) {
        ArrayNode rows = objectMapper.createArrayNode();
        if (options != null && options.isArray()) {
            options.forEach(option -> rows.add(option.isObject()
                    ? option.deepCopy()
                    : objectMapper.createObjectNode().set("value", option.deepCopy())));
        }
        return rows;
    }

    private PageException datasourceError(int status, String message) {
        return new PageException(status == 404 ? ErrorCodes.DATASOURCE_NOT_FOUND
                : ErrorCodes.DATASOURCE_INVALID, status,
                status == 404 ? ProblemIds.DATASOURCE_NOT_FOUND : ProblemIds.INVALID_DATASOURCE,
                message);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
