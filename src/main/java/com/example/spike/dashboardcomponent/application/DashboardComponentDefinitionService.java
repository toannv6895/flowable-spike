package com.example.spike.dashboardcomponent.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.dashboardcomponent.domain.DashboardComponentConstants;
import com.example.spike.dashboardcomponent.domain.DashboardComponentException;
import com.example.spike.dashboardcomponent.infrastructure.persistence.DashboardComponentDefinitionEntity;
import com.example.spike.dashboardcomponent.infrastructure.persistence.DashboardComponentDefinitionRepository;
import com.example.spike.design.application.ModelContentGuard;
import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dashboard component authoring (document/template pattern): deploying
 * stores a new version with the observed content shape verbatim.
 * The demo has no server validator [observed]; local validation is
 * structural only (type/category/inputParameters/queryModel shape)
 * plus the credential guard. Delete is soft, blocked 409 while a
 * dashboard widget (or another model) references the key.
 */
@Service
public class DashboardComponentDefinitionService {

    private static final Pattern KEY_PATTERN = Pattern.compile(
            DashboardComponentConstants.MODEL_KEY_PATTERN);

    private final DashboardComponentDefinitionRepository repository;
    private final ModelReferenceScanner references;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DashboardComponentDefinitionService(
            DashboardComponentDefinitionRepository repository,
            ModelReferenceScanner references) {
        this.repository = repository;
        this.references = references;
    }

    /** One authored dashboard component (one version of a key). */
    public record ComponentModel(String id, String key, String name,
                                 int version, JsonNode content,
                                 long usageCount, Instant updatedAt) {
        public String type() {
            return text(content, "type", "value");
        }
    }

    @Transactional
    public List<ComponentModel> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, DashboardComponentDefinitionEntity> latest =
                new LinkedHashMap<>();
        for (DashboardComponentDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getComponentKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<ComponentModel> models = new ArrayList<>();
        for (DashboardComponentDefinitionEntity definition
                : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public ComponentModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /** Pinned version lookup (dashboard widget pinnedVersion). */
    @Transactional
    public ComponentModel getModel(String tenant, String key,
                                   Integer pinnedVersion) {
        if (pinnedVersion == null) {
            return getModel(tenant, key);
        }
        ensureSeed(tenant);
        for (DashboardComponentDefinitionEntity version : repository
                .findByTenantIdAndComponentKeyOrderByVersionDesc(
                        tenant, key)) {
            if (version.getVersion() == pinnedVersion) {
                if (version.isDeleted()) {
                    throw DashboardComponentException.notFound(key);
                }
                return toModel(tenant, version);
            }
        }
        throw DashboardComponentException.notFound(
                key + " v" + pinnedVersion);
    }

    public int latestVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        return (ObjectNode) getModel(tenant, key).content().deepCopy();
    }

    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    @Transactional
    public ComponentModel deployModel(String tenant, String key,
                                      JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw DashboardComponentException.invalid(
                    "Dashboard component key must match "
                            + DashboardComponentConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        if (body == null || !body.isObject()) {
            throw DashboardComponentException.invalid(
                    "Dashboard component body must be a JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        content.put("key", key);
        String name = text(content, "name", null);
        if (name == null) {
            name = key;
            content.put("name", name);
        }
        if (!content.hasNonNull("type")) {
            content.put("type", "value");
        }
        if (!content.has("category")) {
            content.putNull("category");
        }
        if (!content.hasNonNull("inputParameters")) {
            content.putArray("inputParameters");
        }
        if (!content.hasNonNull("configuration")) {
            content.putObject("configuration");
        }
        if (!content.hasNonNull("options")) {
            content.putObject("options");
        }
        validate(content);
        List<DashboardComponentDefinitionEntity> versions = repository
                .findByTenantIdAndComponentKeyOrderByVersionDesc(
                        tenant, key);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        DashboardComponentDefinitionEntity definition =
                new DashboardComponentDefinitionEntity(
                        UUID.randomUUID().toString(), tenant, key, name,
                        nextVersion, content.toString(), Instant.now());
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<DashboardComponentDefinitionEntity> versions = repository
                .findByTenantIdAndComponentKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw DashboardComponentException.notFound(key);
        }
        List<String> refs = references.references(tenant,
                ModelTypes.DASHBOARD_COMPONENT, key);
        if (!refs.isEmpty()) {
            throw DashboardComponentException.conflict(
                    "Dashboard component " + key
                            + " is referenced by " + refs);
        }
        Instant now = Instant.now();
        for (DashboardComponentDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    private void validate(ObjectNode content) {
        ModelContentGuard.rejectCredentials(content,
                DashboardComponentException::invalid);
        String type = text(content, "type", null);
        if (!DashboardComponentConstants.TYPES.contains(type)) {
            throw DashboardComponentException.invalid(
                    "Field 'type' must be one of "
                            + DashboardComponentConstants.TYPES);
        }
        JsonNode category = content.get("category");
        if (category != null && !category.isNull()
                && !(category.isString()
                && DashboardComponentConstants.CATEGORIES.contains(
                        category.asText()))) {
            throw DashboardComponentException.invalid(
                    "Field 'category' must be one of "
                            + DashboardComponentConstants.CATEGORIES
                            + " or null");
        }
        JsonNode parameters = content.get("inputParameters");
        if (parameters != null && !parameters.isNull()) {
            if (!parameters.isArray()) {
                throw DashboardComponentException.invalid(
                        "Field 'inputParameters' must be an array");
            }
            List<String> names = new ArrayList<>();
            for (JsonNode parameter : parameters) {
                String name = text(parameter, "name", null);
                if (name == null) {
                    throw DashboardComponentException.invalid(
                            "inputParameters[].name is required");
                }
                if (names.contains(name)) {
                    throw DashboardComponentException.invalid(
                            "Duplicate input parameter '" + name + "'");
                }
                names.add(name);
                String paramType = text(parameter, "type", "string");
                if (!DashboardComponentConstants.PARAMETER_TYPES
                        .contains(paramType)) {
                    throw DashboardComponentException.invalid(
                            "inputParameters '" + name
                                    + "' type must be one of "
                                    + DashboardComponentConstants
                                            .PARAMETER_TYPES);
                }
            }
        }
        JsonNode queryModel = content.get("queryModel");
        if (queryModel != null && !queryModel.isNull()) {
            if (!queryModel.isObject()
                    || text(queryModel, "key", null) == null) {
                throw DashboardComponentException.invalid(
                        "Field 'queryModel' must be {key}");
            }
        }
        for (String field : List.of("configuration", "options",
                "queryResultMapping")) {
            JsonNode node = content.get(field);
            if (node != null && !node.isNull() && !node.isObject()) {
                throw DashboardComponentException.invalid(
                        "Field '" + field + "' must be an object");
            }
        }
        JsonNode configuration = content.get("configuration");
        String source = configuration == null ? null
                : text(configuration, "source", null);
        if (source == null) {
            source = text(content, "source", null);
        }
        if (source != null
                && !DashboardComponentConstants.SOURCES.contains(source)) {
            throw DashboardComponentException.invalid(
                    "configuration.source must be one of "
                            + DashboardComponentConstants.SOURCES);
        }
        JsonNode mapping = content.get("queryResultMapping");
        JsonNode aggregations = mapping == null ? null
                : mapping.get("aggregationDefinitions");
        if (aggregations != null && !aggregations.isNull()) {
            if (!aggregations.isArray()) {
                throw DashboardComponentException.invalid(
                        "queryResultMapping.aggregationDefinitions "
                                + "must be an array");
            }
            for (JsonNode aggregation : aggregations) {
                if (text(aggregation, "name", null) == null) {
                    throw DashboardComponentException.invalid(
                            "aggregationDefinitions[].name is required");
                }
            }
        }
    }

    private DashboardComponentDefinitionEntity latestRequired(
            String tenant, String key) {
        ensureSeed(tenant);
        List<DashboardComponentDefinitionEntity> versions = repository
                .findByTenantIdAndComponentKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw DashboardComponentException.notFound(key);
        }
        return versions.get(0);
    }

    private ComponentModel toModel(String tenant,
            DashboardComponentDefinitionEntity definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(definition.getContentJson());
        } catch (RuntimeException e) {
            throw DashboardComponentException.invalid(
                    "Stored dashboard component content is unreadable");
        }
        return new ComponentModel(definition.getId(),
                definition.getComponentKey(), definition.getName(),
                definition.getVersion(), content,
                references.usageCount(tenant,
                        ModelTypes.DASHBOARD_COMPONENT,
                        definition.getComponentKey()),
                definition.getUpdatedAt());
    }

    /** Clean-room seed: bar chart of cases by status [own data]. */
    private void ensureSeed(String tenant) {
        if (repository.existsByTenantIdAndComponentKey(tenant,
                DashboardComponentConstants.SEED_KEY)) {
            return;
        }
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", DashboardComponentConstants.SEED_KEY);
        content.put("name", DashboardComponentConstants.SEED_NAME);
        content.put("description", "Cases grouped by status");
        content.put("type", "barChart");
        content.putNull("subType");
        content.put("category", "case");
        content.putArray("inputParameters");
        ObjectNode configuration = content.putObject("configuration");
        configuration.put("source", "cases");
        configuration.put("labelField", "status");
        configuration.put("aggregate", "count");
        content.putObject("options");
        ArrayNode aggregations = content.putObject("queryResultMapping")
                .putArray("aggregationDefinitions");
        aggregations.addObject().put("name", "count");
        repository.save(new DashboardComponentDefinitionEntity(
                UUID.randomUUID().toString(), tenant,
                DashboardComponentConstants.SEED_KEY,
                DashboardComponentConstants.SEED_NAME, 1,
                content.toString(), Instant.now()));
    }

    static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : fallback;
    }
}
