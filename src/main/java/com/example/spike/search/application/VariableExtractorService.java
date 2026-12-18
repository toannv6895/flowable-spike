package com.example.spike.search.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.example.spike.search.domain.SearchConstants;
import com.example.spike.search.domain.SearchException;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorEntity;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Variable extractor: which instance variables enter the index.
 * Configured per (tenant, item type, definition key); without a
 * configuration every scalar variable is extracted (capped), so query
 * models work out of the box. Non-scalar values (maps, lists, binary)
 * are never extracted — the observed nested-variable query subset
 * only addresses scalar typed values.
 */
@Service
public class VariableExtractorService {

    private final SearchVariableExtractorRepository repository;
    private final ObjectMapper mapper = new ObjectMapper();

    public VariableExtractorService(
            SearchVariableExtractorRepository repository) {
        this.repository = repository;
    }

    /** Extracted scalar variables for one item being indexed. */
    @Transactional(readOnly = true)
    public Map<String, Object> extract(String tenantId, String type,
                                       String definitionKey,
                                       Map<String, Object> variables) {
        if (variables == null || variables.isEmpty()) {
            return Map.of();
        }
        Optional<List<String>> configured = definitionKey == null
                ? Optional.empty()
                : repository.findByTenantIdAndItemTypeAndDefinitionKey(
                                tenantId, type, definitionKey)
                        .map(e -> names(e.getVariableNamesJson()));
        Map<String, Object> result = new LinkedHashMap<>();
        if (configured.isPresent()) {
            for (String name : configured.get()) {
                Object value = variables.get(name);
                if (isScalar(value)) {
                    result.put(name, value);
                }
            }
            return result;
        }
        for (Map.Entry<String, Object> entry : variables.entrySet()) {
            if (result.size() >= SearchConstants.MAX_EXTRACTED_VARIABLES) {
                break;
            }
            if (isScalar(entry.getValue())) {
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    /**
     * Task extraction: a task-definition extractor wins; otherwise
     * the parent case/process definition extractor applies, so a
     * variable excluded on the case does not leak through its tasks.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> extractForTask(
            String tenantId, String taskDefinitionKey,
            String parentType, String parentDefinitionKey,
            Map<String, Object> variables) {
        if (taskDefinitionKey != null && repository
                .findByTenantIdAndItemTypeAndDefinitionKey(tenantId,
                        SearchConstants.TYPE_TASK, taskDefinitionKey)
                .isPresent()) {
            return extract(tenantId, SearchConstants.TYPE_TASK,
                    taskDefinitionKey, variables);
        }
        if (parentType != null && parentDefinitionKey != null) {
            return extract(tenantId, parentType, parentDefinitionKey,
                    variables);
        }
        return extract(tenantId, SearchConstants.TYPE_TASK,
                taskDefinitionKey, variables);
    }

    static boolean isScalar(Object value) {
        return value instanceof String || value instanceof Number
                || value instanceof Boolean;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String tenantId) {
        return repository
                .findByTenantIdOrderByItemTypeAscDefinitionKeyAsc(tenantId)
                .stream().map(this::view).toList();
    }

    @Transactional
    public Map<String, Object> upsert(String tenantId, String type,
                                      String definitionKey,
                                      JsonNode body) {
        validateType(type);
        if (definitionKey == null || definitionKey.isBlank()) {
            throw SearchException.invalid("definitionKey is required");
        }
        List<String> names = parseNames(body);
        SearchVariableExtractorEntity entity = repository
                .findByTenantIdAndItemTypeAndDefinitionKey(tenantId, type,
                        definitionKey)
                .orElseGet(() -> {
                    SearchVariableExtractorEntity created =
                            new SearchVariableExtractorEntity();
                    created.setId(UUID.randomUUID().toString());
                    created.setTenantId(tenantId);
                    created.setItemType(type);
                    created.setDefinitionKey(definitionKey);
                    created.setCreatedAt(Instant.now());
                    return created;
                });
        try {
            entity.setVariableNamesJson(mapper.writeValueAsString(names));
        } catch (RuntimeException e) {
            throw SearchException.invalid(
                    "variables must be a list of names");
        }
        entity.setUpdatedAt(Instant.now());
        return view(repository.save(entity));
    }

    @Transactional
    public void delete(String tenantId, String type,
                       String definitionKey) {
        validateType(type);
        SearchVariableExtractorEntity entity = repository
                .findByTenantIdAndItemTypeAndDefinitionKey(tenantId, type,
                        definitionKey)
                .orElseThrow(() -> SearchException.notFound(
                        "Variable extractor " + type + "/"
                                + definitionKey + " not found"));
        repository.delete(entity);
    }

    private void validateType(String type) {
        if (!SearchConstants.ITEM_TYPES.contains(type)) {
            throw SearchException.invalid(
                    "type must be one of case/process/task");
        }
    }

    private List<String> parseNames(JsonNode body) {
        JsonNode node = body == null ? null
                : body.has("variables") ? body.get("variables")
                : body.has("variableNames") ? body.get("variableNames")
                : body.isArray() ? body : null;
        if (node == null || !node.isArray()) {
            throw SearchException.invalid(
                    "variables must be an array of variable names");
        }
        List<String> names = new ArrayList<>();
        for (JsonNode item : node) {
            String name = item.isString() ? item.asText()
                    : item.path("name").asText(null);
            if (name == null || name.isBlank()) {
                throw SearchException.invalid(
                        "variable names must be non-blank strings");
            }
            if (!names.contains(name.trim())) {
                names.add(name.trim());
            }
        }
        return names;
    }

    private List<String> names(String json) {
        List<String> result = new ArrayList<>();
        try {
            for (JsonNode node : mapper.readTree(json)) {
                result.add(node.asText());
            }
        } catch (RuntimeException ignored) {
            // Corrupt config extracts nothing until re-saved.
        }
        return result;
    }

    private Map<String, Object> view(
            SearchVariableExtractorEntity entity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("type", entity.getItemType());
        view.put("definitionKey", entity.getDefinitionKey());
        view.put("variables", names(entity.getVariableNamesJson()));
        view.put("updatedAt", String.valueOf(entity.getUpdatedAt()));
        return view;
    }
}
