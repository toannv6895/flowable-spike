package com.example.spike.dashboardcomponent.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dashboardcomponent.application.DashboardComponentDefinitionService.ComponentModel;
import com.example.spike.dashboardcomponent.domain.DashboardComponentException;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.domain.PageDataQuery;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Runtime data for a dashboard component instance: resolves the
 * definition (latest, or the widget's pinnedVersion), merges the
 * instance configuration over the definition configuration, validates
 * required inputParameters, then reads rows through PageDataService —
 * either the queryModel datasource (QueryExecutionService) or a local
 * source (cases/processes/tasks/slaDefinitions) [own extension].
 * No queryModel and no source -> 404, mirroring the observed demo.
 * Response keeps the widget shape ({value,points,total} for
 * value/charts, {items,total} for table) plus component metadata and
 * updateAvailable when a pinned version is behind latest.
 */
@Service
public class DashboardComponentDataService {

    private final DashboardComponentDefinitionService definitions;
    private final PageDataService pageData;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DashboardComponentDataService(
            DashboardComponentDefinitionService definitions,
            PageDataService pageData) {
        this.definitions = definitions;
        this.pageData = pageData;
    }

    public Map<String, Object> query(String tenant, String userId,
                                     Set<String> groups, String key,
                                     Integer pinnedVersion,
                                     JsonNode body) {
        ComponentModel model = definitions.getModel(tenant, key,
                pinnedVersion);
        JsonNode content = model.content();
        ObjectNode configuration = objectMapper.createObjectNode();
        merge(configuration, content.get("configuration"));
        if (body != null) {
            merge(configuration, body.get("configuration"));
            JsonNode properties = body.get("properties");
            if (properties != null) {
                merge(configuration, properties.get("configuration"));
            }
        }
        JsonNode parameters = body == null ? null
                : body.get("parameters");
        if (parameters == null && body != null) {
            parameters = body.get("inputParameters");
        }
        validateParameters(content, parameters);

        String queryKey = null;
        JsonNode queryModel = content.get("queryModel");
        if (queryModel != null && queryModel.isObject()) {
            queryKey = DashboardComponentDefinitionService.text(
                    queryModel, "key", null);
        }
        if (queryKey == null) {
            queryKey = DashboardComponentDefinitionService.text(
                    configuration, "queryKey", null);
        }
        String source = DashboardComponentDefinitionService.text(
                configuration, "source",
                DashboardComponentDefinitionService.text(content,
                        "source", null));
        if (queryKey == null && source == null) {
            source = switch (String.valueOf(
                    DashboardComponentDefinitionService.text(content,
                            "category", ""))) {
                case "case" -> "cases";
                case "process" -> "processes";
                case "task" -> "tasks";
                default -> null;
            };
        }
        if (queryKey == null && source == null) {
            throw DashboardComponentException.noQuery(key);
        }

        ObjectNode component = objectMapper.createObjectNode();
        ObjectNode datasource = component.putObject("datasource");
        if (queryKey != null) {
            datasource.put("type", "queryModel");
            datasource.put("queryKey", queryKey);
            datasource.set("parameters",
                    parameters != null && parameters.isObject()
                            ? parameters.deepCopy()
                            : objectMapper.createObjectNode());
        } else {
            datasource.put("type", source);
        }
        for (String field : List.of("labelField", "valueField",
                "aggregate", "groupBy", "filterField", "columns")) {
            JsonNode value = configuration.get(field);
            if (value == null || value.isNull()) {
                value = content.get(field);
            }
            if (value != null && !value.isNull()) {
                component.set(field, value.deepCopy());
            }
        }
        if (!component.hasNonNull("aggregate")) {
            String aggregation = firstAggregation(content);
            if (aggregation != null) {
                component.put("aggregate", aggregation);
            }
        }

        String type = model.type();
        boolean aggregate = !"table".equals(type);
        Map<String, String> params = new LinkedHashMap<>();
        if (aggregate) {
            params.put("aggregate", "true");
        }
        String filterField = DashboardComponentDefinitionService.text(
                configuration, "filterField", null);
        String filterValue = DashboardComponentDefinitionService.text(
                configuration, "filterValue", null);
        if (filterField != null && filterValue != null) {
            params.put("p_" + filterField, filterValue);
        }
        int perPage = body != null && body.has("perPage")
                ? body.get("perPage").asInt(50) : 50;
        PageDataQuery query = new PageDataQuery(1, perPage, null, null,
                null, params);
        Map<String, Object> data = pageData.widgetData(userId, tenant,
                groups, component, query);

        Map<String, Object> view = new LinkedHashMap<>(data);
        view.put("componentKey", key);
        view.put("componentDefinitionKey", key);
        view.put("type", type);
        view.put("version", model.version());
        int latest = definitions.latestVersion(tenant, key);
        view.put("latestVersion", latest);
        view.put("updateAvailable",
                pinnedVersion != null && pinnedVersion < latest);
        String title = body == null ? null
                : DashboardComponentDefinitionService.text(body, "title",
                        null);
        if (title == null && body != null
                && body.get("properties") != null) {
            title = DashboardComponentDefinitionService.text(
                    body.get("properties"), "title", null);
        }
        view.put("title", title == null ? model.name() : title);
        JsonNode mapping = content.get("queryResultMapping");
        if (mapping != null && !mapping.isNull()) {
            view.put("queryResultMapping", mapping);
        }
        return view;
    }

    private void validateParameters(JsonNode content,
                                    JsonNode parameters) {
        JsonNode declared = content.get("inputParameters");
        if (declared == null || !declared.isArray()) {
            return;
        }
        for (JsonNode parameter : declared) {
            if (!parameter.path("required").asBoolean(false)) {
                continue;
            }
            String name = DashboardComponentDefinitionService.text(
                    parameter, "name", null);
            JsonNode value = parameters == null || name == null ? null
                    : parameters.get(name);
            if (value == null || value.isNull()
                    || (value.isString() && value.asText().isBlank())) {
                throw DashboardComponentException.parameter(
                        "Input parameter '" + name + "' is required");
            }
        }
    }

    private String firstAggregation(JsonNode content) {
        JsonNode mapping = content.get("queryResultMapping");
        JsonNode aggregations = mapping == null ? null
                : mapping.get("aggregationDefinitions");
        if (aggregations != null && aggregations.isArray()
                && !aggregations.isEmpty()) {
            String name = DashboardComponentDefinitionService.text(
                    aggregations.get(0), "name", null);
            if (name != null && List.of("count", "sum", "avg")
                    .contains(name)) {
                return name;
            }
        }
        return null;
    }

    private void merge(ObjectNode target, JsonNode source) {
        if (source != null && source.isObject()) {
            source.properties().forEach(entry -> target.set(
                    entry.getKey(), entry.getValue().deepCopy()));
        }
    }
}
