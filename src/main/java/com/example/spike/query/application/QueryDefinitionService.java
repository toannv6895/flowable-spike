package com.example.spike.query.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.query.domain.QueryConstants;
import com.example.spike.query.domain.QueryException;
import com.example.spike.query.infrastructure.persistence.QueryDefinitionEntity;
import com.example.spike.query.infrastructure.persistence.QueryDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Query model authoring, following the document/template pattern:
 * deploying stores a new {@code query_definition} version with the
 * observed Enterprise content shape kept verbatim (templateFilter
 * included, unknown fields round-trip). Deploy validates the
 * parameter declarations and that the template stays inside the
 * whitelist subset and renders a supported bool query — a template
 * outside the subset is rejected 422 at deploy, not at runtime.
 * Delete is soft and blocked (409) while a page/form/design model
 * references the key.
 */
@Service
public class QueryDefinitionService {

    private static final Pattern KEY_PATTERN =
            Pattern.compile(QueryConstants.MODEL_KEY_PATTERN);

    private final QueryDefinitionRepository repository;
    private final ModelReferenceScanner references;
    private final QueryTemplateRenderer renderer;
    private final BoolQueryEvaluator evaluator;
    private final QueryAggregationService aggregations;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public QueryDefinitionService(QueryDefinitionRepository repository,
                                  ModelReferenceScanner references,
                                  QueryTemplateRenderer renderer,
                                  BoolQueryEvaluator evaluator,
                                 QueryAggregationService aggregations) {
        this.repository = repository;
        this.references = references;
        this.renderer = renderer;
        this.evaluator = evaluator;
        this.aggregations = aggregations;
    }

    /** One declared query parameter [observed shape]. */
    public record Parameter(String name, String type, Integer index,
                            boolean mandatory) {
    }

    /** One authored query model (latest version of a key). */
    public record QueryModel(String id, String key, String name,
                             int version, JsonNode content,
                             long usageCount, Instant updatedAt) {
        public String sourceIndex() {
            JsonNode node = content == null ? null
                    : content.get("sourceIndex");
            return node != null && node.isString()
                    ? node.asText()
                    : QueryConstants.SOURCE_CASE_INSTANCES;
        }

        public String templateFilter() {
            JsonNode node = content == null ? null
                    : content.get("templateFilter");
            return node != null && node.isString() ? node.asText() : null;
        }

        public Map<String, Parameter> parameters() {
            Map<String, Parameter> parameters = new LinkedHashMap<>();
            JsonNode node = content == null ? null
                    : content.get("parameters");
            if (node != null && node.isObject()) {
                node.properties().forEach(entry -> {
                    JsonNode spec = entry.getValue();
                    parameters.put(entry.getKey(), new Parameter(
                            entry.getKey(),
                            spec.path("type").asText("string"),
                            spec.hasNonNull("index")
                                    ? spec.get("index").asInt() : null,
                            spec.path("mandatory").asBoolean(false)));
                });
            }
            return parameters;
        }
    }

    @Transactional
    public List<QueryModel> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, QueryDefinitionEntity> latest = new LinkedHashMap<>();
        for (QueryDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getQueryKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<QueryModel> models = new ArrayList<>();
        for (QueryDefinitionEntity definition : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public QueryModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /** Model JSON snapshot for app-package deploy (observed shape). */
    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        return (ObjectNode) getModel(tenant, key).content().deepCopy();
    }

    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    @Transactional
    public QueryModel deployModel(String tenant, String key,
                                  JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw QueryException.invalid("Query key must match "
                    + QueryConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        if (body == null || !body.isObject()) {
            throw QueryException.invalid(
                    "Query model body must be a JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        content.put("key", key);
        String name = text(content, "name");
        if (name == null) {
            name = key;
            content.put("name", name);
        }
        if (!content.hasNonNull("type")) {
            content.put("type", QueryConstants.TYPE_TEMPLATE_QUERY);
        }
        if (!content.hasNonNull("subType")) {
            content.put("subType", QueryConstants.SUBTYPE_SAFE_QUERY);
        }
        if (!content.hasNonNull("sourceIndex")) {
            content.put("sourceIndex",
                    QueryConstants.SOURCE_CASE_INSTANCES);
        }
        validate(content);
        List<QueryDefinitionEntity> versions = repository
                .findByTenantIdAndQueryKeyOrderByVersionDesc(tenant, key);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        QueryDefinitionEntity definition = new QueryDefinitionEntity(
                UUID.randomUUID().toString(), tenant, key, name,
                nextVersion, content.toString(), Instant.now());
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<QueryDefinitionEntity> versions = repository
                .findByTenantIdAndQueryKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw QueryException.notFound(key);
        }
        List<String> refs = references.references(tenant,
                ModelTypes.QUERY, key);
        if (!refs.isEmpty()) {
            throw QueryException.conflict("Query " + key
                    + " is referenced by " + refs);
        }
        Instant now = Instant.now();
        for (QueryDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    private void validate(ObjectNode content) {
        if (!QueryConstants.TYPE_TEMPLATE_QUERY.equals(
                text(content, "type"))) {
            throw QueryException.invalid(
                    "Field 'type' must be template-query");
        }
        if (!QueryConstants.SUBTYPE_SAFE_QUERY.equals(
                text(content, "subType"))) {
            throw QueryException.invalid(
                    "Field 'subType' must be safe-query");
        }
        if (!QueryConstants.SOURCE_INDEXES.contains(
                text(content, "sourceIndex"))) {
            throw QueryException.invalid("Field 'sourceIndex' must be "
                    + "one of " + QueryConstants.SOURCE_INDEXES);
        }
        JsonNode parameters = content.get("parameters");
        Map<String, Object> dummy = new LinkedHashMap<>();
        if (parameters != null && !parameters.isNull()) {
            if (!parameters.isObject()) {
                throw QueryException.invalid(
                        "Field 'parameters' must be an object");
            }
            List<Integer> indexes = new ArrayList<>();
            parameters.properties().forEach(entry -> {
                JsonNode spec = entry.getValue();
                if (!spec.isObject()) {
                    throw QueryException.invalid("Parameter '"
                            + entry.getKey() + "' must be an object");
                }
                String type = spec.path("type").asText("string");
                if (!QueryConstants.PARAMETER_TYPES.contains(type)) {
                    throw QueryException.invalid("Parameter '"
                            + entry.getKey() + "' type must be one of "
                            + QueryConstants.PARAMETER_TYPES);
                }
                if (spec.hasNonNull("index")) {
                    if (!spec.get("index").isIntegralNumber()) {
                        throw QueryException.invalid("Parameter '"
                                + entry.getKey()
                                + "' index must be an integer");
                    }
                    int index = spec.get("index").asInt();
                    if (indexes.contains(index)) {
                        throw QueryException.invalid(
                                "Duplicate parameter index " + index);
                    }
                    indexes.add(index);
                }
                dummy.put(entry.getKey(), dummyValue(type));
            });
        }
        JsonNode sortParameters = content.get("sortParameters");
        if (sortParameters != null && !sortParameters.isNull()
                && !sortParameters.isObject()) {
            throw QueryException.invalid(
                    "Field 'sortParameters' must be an object");
        }
        String templateFilter = text(content, "templateFilter");
        if (templateFilter == null) {
            throw QueryException.invalid(
                    "Field 'templateFilter' is required");
        }
        // Whitelist parse + rendered-shape check with dummy values, so
        // unsupported templates/clauses fail at deploy with 422.
        QueryTemplateRenderer.Template template =
                renderer.parse(templateFilter);
        template.usedParameters().forEach(
                name -> dummy.putIfAbsent(name, "x"));
        String rendered = template.render(dummy);
        JsonNode query;
        try {
            query = objectMapper.readTree(rendered);
        } catch (RuntimeException e) {
            throw QueryException.templateUnsupported(
                    "templateFilter does not render valid JSON: "
                            + e.getMessage());
        }
        evaluator.validate(query);
        aggregations.validate(content);
    }

    private Object dummyValue(String type) {
        return switch (type) {
            case "boolean" -> true;
            case "long", "integer" -> 1L;
            case "double" -> 1.0d;
            case "date" -> "2026-01-01";
            default -> "x";
        };
    }

    private QueryDefinitionEntity latestRequired(String tenant,
                                                 String key) {
        ensureSeed(tenant);
        List<QueryDefinitionEntity> versions = repository
                .findByTenantIdAndQueryKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw QueryException.notFound(key);
        }
        return versions.get(0);
    }

    private QueryModel toModel(String tenant,
                               QueryDefinitionEntity definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(definition.getContentJson());
        } catch (RuntimeException e) {
            throw QueryException.invalid(
                    "Stored query content is unreadable");
        }
        return new QueryModel(definition.getId(),
                definition.getQueryKey(), definition.getName(),
                definition.getVersion(), content,
                references.usageCount(tenant, ModelTypes.QUERY,
                        definition.getQueryKey()),
                definition.getUpdatedAt());
    }

    /**
     * Clean-room seed: loan-case query with an own-written template
     * in the observed shape (state/businessStatus/customerName/
     * urgencyFlag). Seeded once per tenant; deleting it sticks.
     */
    private void ensureSeed(String tenant) {
        if (repository.existsByTenantIdAndQueryKey(tenant,
                QueryConstants.SEED_KEY)) {
            return;
        }
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", QueryConstants.SEED_KEY);
        content.put("name", QueryConstants.SEED_NAME);
        content.put("type", QueryConstants.TYPE_TEMPLATE_QUERY);
        content.put("subType", QueryConstants.SUBTYPE_SAFE_QUERY);
        content.put("sourceIndex",
                QueryConstants.SOURCE_CASE_INSTANCES);
        ObjectNode parameters = content.putObject("parameters");
        parameter(parameters, "state", "string", 0, false);
        parameter(parameters, "businessStatus", "string", 1, false);
        parameter(parameters, "customerName", "string", 2, false);
        parameter(parameters, "urgencyFlag", "boolean", 3, false);
        content.putObject("sortParameters");
        content.put("templateFilter", SEED_TEMPLATE);
        var seedAggregations = content.putArray("aggregations");
        var byStatus = seedAggregations.addObject();
        byStatus.put("name", "byBusinessStatus");
        byStatus.put("type", "terms");
        byStatus.put("field", "businessStatus");
        byStatus.put("size", 10);
        var total = seedAggregations.addObject();
        total.put("name", "total");
        total.put("type", "count");
        repository.save(new QueryDefinitionEntity(
                UUID.randomUUID().toString(), tenant,
                QueryConstants.SEED_KEY, QueryConstants.SEED_NAME, 1,
                content.toString(), Instant.now()));
    }

    private void parameter(ObjectNode parameters, String name,
                           String type, int index, boolean mandatory) {
        ObjectNode spec = parameters.putObject(name);
        spec.put("type", type);
        spec.put("index", index);
        if (mandatory) {
            spec.put("mandatory", true);
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }

    private static final String SEED_TEMPLATE = """
            <#ftl output_format="JSON">
            {"bool":{"must":[{"term":{"caseDefinitionKey":"loanCase"}}
            <#if businessStatus?has_content>,{"term":{"businessStatus":"${businessStatus?json_string}"}}</#if>
            <#if customerName?has_content>,{"nested":{"path":"variables","query":{"bool":{"must":[{"term":{"variables.name":"customerName"}},{"wildcard":{"variables.textValue":"*${customerName?json_string}*"}}]}}}}</#if>
            <#if urgencyFlag == "true">,{"nested":{"path":"variables","query":{"bool":{"must":[{"term":{"variables.name":"urgencyFlag"}},{"match":{"variables.booleanValue":true}}]}}}}</#if>
            <#if state == "completed">,{"exists":{"field":"endTime"}}</#if>
            ]<#if state == "active">,"must_not":[{"exists":{"field":"endTime"}}]</#if>}}
            """;
}
