package com.example.spike.query.application;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.query.application.QueryDefinitionService.Parameter;
import com.example.spike.query.application.QueryDefinitionService.QueryModel;
import com.example.spike.query.domain.QueryConstants;
import com.example.spike.query.domain.QueryException;
import com.example.spike.search.application.SearchIndexPort;
import com.example.spike.search.application.SearchIndexingService;
import com.example.spike.search.application.SearchVisibilityService;
import com.example.spike.search.domain.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * Query runtime: renders the model's templateFilter through the
 * whitelist renderer and evaluates the bool query over the search
 * index (DB read-model behind SearchIndexPort; no external engine
 * yet). The old in-memory engine scan and its
 * {@link QueryConstants#MAX_SCAN_ROWS} cap are gone; the bool subset
 * still evaluates in-app over the tenant's indexed case/process rows
 * (partial until an external engine evaluates it). Rows whose
 * security policy denies the fine view permission are filtered out
 * before matching/counting/paging.
 */
@Service
public class QueryExecutionService {

    private final QueryDefinitionService definitions;
    private final QueryTemplateRenderer renderer;
    private final BoolQueryEvaluator evaluator;
    private final SearchIndexPort index;
    private final SearchIndexingService indexing;
    private final SearchVisibilityService visibility;
    private final QueryAggregationService aggregations;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public QueryExecutionService(QueryDefinitionService definitions,
                                 QueryTemplateRenderer renderer,
                                 BoolQueryEvaluator evaluator,
                                 SearchIndexPort index,
                                 SearchIndexingService indexing,
                                 SearchVisibilityService visibility,
                                 QueryAggregationService aggregations) {
        this.aggregations = aggregations;
        this.definitions = definitions;
        this.renderer = renderer;
        this.evaluator = evaluator;
        this.index = index;
        this.indexing = indexing;
        this.visibility = visibility;
    }

    /**
     * Executes a query model. {@code workInstances} selects the
     * endpoint row set: case instances only, or case + process
     * (the observed page calls the work endpoint for a case query,
     * so the endpoint, not sourceIndex, decides).
     * Body: {@code {parameters:{...}, page?, perPage?,
     * sorts?:[{field, order}]}}; flat parameters are also accepted.
     * Response {@code {data, total, page, perPage, warnings}} —
     * {@code data} is the datatable path the observed page uses.
     */
    public Map<String, Object> execute(String tenant, String userId,
                                       Set<String> groups, String key,
                                       boolean workInstances,
                                       JsonNode body) {
        QueryModel model = definitions.getModel(tenant, key);
        List<String> warnings = new ArrayList<>();
        Map<String, Object> parameters = parameters(model, body, warnings);
        QueryTemplateRenderer.Template template =
                renderer.parse(model.templateFilter());
        for (String used : template.usedParameters()) {
            if (!model.parameters().containsKey(used)
                    && !parameters.containsKey(used)) {
                warnings.add("Template parameter '" + used
                        + "' is not declared; treated as empty");
            }
        }
        String rendered = template.render(parameters);
        JsonNode query;
        try {
            query = objectMapper.readTree(rendered);
        } catch (RuntimeException e) {
            throw QueryException.templateUnsupported(
                    "templateFilter does not render valid JSON: "
                            + e.getMessage());
        }
        evaluator.validate(query);
        indexing.ensureIndexed(tenant);
        Set<String> types = workInstances
                ? Set.of(SearchConstants.TYPE_CASE,
                        SearchConstants.TYPE_PROCESS)
                : Set.of(SearchConstants.TYPE_CASE);
        List<SearchIndexItem> candidates = index.query(
                SearchIndexPort.Criteria.tenant(tenant)
                        .withTypes(types));
        List<SearchIndexItem> visible =
                visibility.visible(tenant, userId, groups, candidates);
        List<Map<String, Object>> matched = new ArrayList<>();
        for (SearchIndexItem item : visible) {
            Map<String, Object> row = row(item);
            if (evaluator.matches(query, row)) {
                matched.add(row);
            }
        }
        sort(matched, body);
        int page = intField(body, "page", 0);
        int perPage = intField(body, "perPage",
                QueryConstants.DEFAULT_PAGE_SIZE);
        if (page < 0) {
            throw QueryException.parameter("page must be >= 0");
        }
        perPage = Math.max(1, Math.min(QueryConstants.MAX_PAGE_SIZE,
                perPage));
        int from = Math.min(matched.size(), page * perPage);
        int to = Math.min(matched.size(), from + perPage);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("data", matched.subList(from, to));
        result.put("total", matched.size());
        result.put("page", page);
        result.put("perPage", perPage);
        result.put("warnings", warnings);
        result.put("aggregations",
                aggregations.compute(model.content(), matched));
        return result;
    }

    // --- parameters ---

    private Map<String, Object> parameters(QueryModel model, JsonNode body,
                                           List<String> warnings) {
        JsonNode node = body == null ? null : body.get("parameters");
        Map<String, JsonNode> supplied = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            node.properties().forEach(
                    entry -> supplied.put(entry.getKey(),
                            entry.getValue()));
        } else if (body != null && body.isObject()) {
            // Flat form: everything except paging/sort is a parameter.
            body.properties().forEach(entry -> {
                if (!Set.of("page", "perPage", "sorts", "sort", "aggregations")
                        .contains(entry.getKey())) {
                    supplied.put(entry.getKey(), entry.getValue());
                }
            });
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (Parameter parameter : model.parameters().values()) {
            JsonNode value = supplied.remove(parameter.name());
            boolean missing = value == null || value.isNull()
                    || value.isString() && value.asText().isBlank();
            if (missing) {
                if (parameter.mandatory()) {
                    throw QueryException.parameter(
                            "Parameter '" + parameter.name()
                                    + "' is mandatory");
                }
                continue;
            }
            parameters.put(parameter.name(),
                    coerce(parameter, value));
        }
        // Undeclared supplied values still reach the template (the
        // observed template uses one), with a warning.
        supplied.forEach((name, value) -> {
            if (value != null && !value.isNull()) {
                parameters.put(name, jsonValue(value));
                warnings.add("Parameter '" + name
                        + "' is not declared in the query model");
            }
        });
        return parameters;
    }

    private Object coerce(Parameter parameter, JsonNode value) {
        try {
            return switch (parameter.type()) {
                case "boolean" -> value.isBoolean()
                        ? value.asBoolean()
                        : parseBoolean(parameter, value.asText());
                case "long", "integer" -> value.isNumber()
                        ? value.asLong()
                        : Long.parseLong(value.asText().trim());
                case "double" -> value.isNumber()
                        ? value.asDouble()
                        : Double.parseDouble(value.asText().trim());
                case "date" -> parseDate(parameter, value.asText());
                default -> value.isString() ? value.asText()
                        : String.valueOf(jsonValue(value));
            };
        } catch (NumberFormatException e) {
            throw QueryException.parameter("Parameter '"
                    + parameter.name() + "' must be of type "
                    + parameter.type());
        }
    }

    private Boolean parseBoolean(Parameter parameter, String text) {
        if ("true".equalsIgnoreCase(text.trim())) {
            return true;
        }
        if ("false".equalsIgnoreCase(text.trim())) {
            return false;
        }
        throw QueryException.parameter("Parameter '" + parameter.name()
                + "' must be of type boolean");
    }

    private String parseDate(Parameter parameter, String text) {
        String value = text.trim();
        try {
            LocalDate.parse(value);
            return value;
        } catch (RuntimeException ignored) {
            // try datetime below
        }
        try {
            OffsetDateTime.parse(value);
            return value;
        } catch (RuntimeException e) {
            throw QueryException.parameter("Parameter '"
                    + parameter.name() + "' must be an ISO date");
        }
    }

    private Object jsonValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isNumber()) {
            return node.asDouble();
        }
        return node.toString();
    }

    // --- rows ---

    private Map<String, Object> row(SearchIndexItem item) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", item.id());
        row.put("type", item.type());
        row.put("scopeType", item.scopeType());
        row.put("definitionKey", item.definitionKey());
        row.put("caseDefinitionKey",
                SearchConstants.TYPE_CASE.equals(item.type())
                        ? item.definitionKey() : null);
        row.put("processDefinitionKey",
                SearchConstants.TYPE_PROCESS.equals(item.type())
                        ? item.definitionKey() : null);
        row.put("name", item.name());
        row.put("businessKey", item.businessKey());
        row.put("businessStatus", item.businessStatus());
        row.put("state", item.state());
        row.put("status", item.status());
        row.put("assignee", item.assignee());
        row.put("owner", item.owner());
        row.put("startUserId", item.startedBy());
        row.put("startedBy", item.startedBy());
        row.put("startTime", item.startTime() == null ? null
                : item.startTime().toString());
        row.put("endTime", item.endTime() == null ? null
                : item.endTime().toString());
        row.put("tenantId", item.tenantId());
        row.put("variables", new LinkedHashMap<>(item.variables()));
        return row;
    }

    // --- sort / misc ---

    private void sort(List<Map<String, Object>> rows, JsonNode body) {
        List<Map.Entry<String, Boolean>> sorts = new ArrayList<>();
        JsonNode node = body == null ? null : body.get("sorts");
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String field = item.path("field").asText(null);
                if (field == null) {
                    field = item.path("name").asText(null);
                }
                if (field != null) {
                    String order = item.path("order")
                            .asText(item.path("direction").asText("asc"));
                    sorts.add(Map.entry(field,
                            !"desc".equalsIgnoreCase(order)));
                }
            }
        }
        if (sorts.isEmpty()) {
            sorts.add(Map.entry("startTime", false));
        }
        Comparator<Map<String, Object>> comparator = null;
        for (Map.Entry<String, Boolean> sort : sorts) {
            Comparator<Map<String, Object>> next = Comparator.comparing(
                    row -> comparable(BoolQueryEvaluator.fieldValue(row,
                            sort.getKey())),
                    Comparator.nullsLast(Comparator.naturalOrder()));
            if (!sort.getValue()) {
                next = next.reversed();
            }
            comparator = comparator == null ? next
                    : comparator.thenComparing(next);
        }
        rows.sort(comparator);
    }

    private String comparable(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private int intField(JsonNode body, String field, int fallback) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isNumber() ? node.asInt() : fallback;
    }

}
