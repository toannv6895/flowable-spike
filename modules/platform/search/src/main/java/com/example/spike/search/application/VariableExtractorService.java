package com.example.spike.search.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.spike.search.domain.SearchIndexItem;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorEntity;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Variable extractor: which instance variables enter the index.
 * Configured per (tenant, item type, definition key) as an opt-in
 * allowlist [docs]: without a configuration NO variable is extracted
 * (default deny), so unconfigured definitions never leak variable
 * values into the index, search text or list views. Non-scalar
 * values (maps, lists, binary) are never extracted — the observed
 * nested-variable query subset only addresses scalar typed values.
 *
 * <p>Narrowing or deleting an extractor scrubs the removed
 * variables from the serving index in the same transaction
 * (variables_json, variable table, search_text, including tasks
 * inheriting the parent extractor), so a revoked variable is not
 * findable after the response — revocation must not wait for a
 * rebuild. Widening is applied by the scoped reindex the caller
 * runs next ({@code SearchIndexingService.reindexExtractorScope}).
 */
@Service
public class VariableExtractorService {

    /** Secret-looking names are never extracted into the index. */
    private static final java.util.regex.Pattern SENSITIVE_VARIABLE =
            java.util.regex.Pattern.compile("(?i).*(password|passwd"
                    + "|pwd|secret|token|api[-_]?key|private[-_]?key"
                    + "|access[-_]?key|authorization|credential"
                    + "|session|cookie|bearer|jwt).*");

    private final SearchVariableExtractorRepository repository;
    private final SearchIndexPort index;
    private final ObjectMapper mapper = new ObjectMapper();

    public VariableExtractorService(
            SearchVariableExtractorRepository repository,
            SearchIndexPort index) {
        this.repository = repository;
        this.index = index;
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
        if (configured.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : configured.get()) {
            // Even an explicitly configured extractor never indexes
            // a password/secret value (runtime-11): the index and
            // search text are read surfaces.
            if (SENSITIVE_VARIABLE.matcher(name).matches()) {
                continue;
            }
            if (result.size()
                    >= SearchConstants.MAX_EXTRACTED_VARIABLES) {
                break;
            }
            Object value = variables.get(name);
            if (isScalar(value)) {
                result.put(name, value);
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
        Optional<SearchVariableExtractorEntity> existing = repository
                .findByTenantIdAndItemTypeAndDefinitionKey(tenantId, type,
                        definitionKey);
        List<String> oldNames = existing
                .map(e -> names(e.getVariableNamesJson()))
                .orElse(List.of());
        SearchVariableExtractorEntity entity = existing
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
        Map<String, Object> view = view(repository.save(entity));
        Set<String> removed = new LinkedHashSet<>(oldNames);
        removed.removeAll(names);
        SearchIndexPort.ScrubResult scrub = scrub(tenantId, type,
                definitionKey, removed);
        view.put("removedVariables", new ArrayList<>(removed));
        view.put("scrubbedItems", scrub.itemsChanged());
        view.put("scrubbedVariables", scrub.variablesRemoved());
        return view;
    }

    @Transactional
    public Map<String, Object> delete(String tenantId, String type,
                                      String definitionKey) {
        validateType(type);
        SearchVariableExtractorEntity entity = repository
                .findByTenantIdAndItemTypeAndDefinitionKey(tenantId, type,
                        definitionKey)
                .orElseThrow(() -> SearchException.notFound(
                        "Variable extractor " + type + "/"
                                + definitionKey + " not found"));
        Set<String> removed = new LinkedHashSet<>(
                names(entity.getVariableNamesJson()));
        repository.delete(entity);
        SearchIndexPort.ScrubResult scrub = scrub(tenantId, type,
                definitionKey, removed);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("type", type);
        view.put("definitionKey", definitionKey);
        view.put("removedVariables", new ArrayList<>(removed));
        view.put("scrubbedItems", scrub.itemsChanged());
        view.put("scrubbedVariables", scrub.variablesRemoved());
        return view;
    }

    /**
     * Rows an extractor change touches (own items + inheriting
     * tasks), for scrub and for the scoped reindex that follows.
     * Deleted rows are included: their variables_json/search_text
     * must not keep a revoked variable either.
     */
    @Transactional(readOnly = true)
    public List<SearchIndexItem> scopeCandidates(String tenantId,
                                                 String type,
                                                 String definitionKey) {
        List<SearchIndexItem> tenantItems = index.query(
                new SearchIndexPort.Criteria(tenantId, null, null, null,
                        null, null, null, null, null, true));
        Map<String, Boolean> taskExtractorCache = new HashMap<>();
        return ExtractorScope.candidates(tenantItems, type,
                definitionKey, taskKey -> taskExtractorCache
                        .computeIfAbsent(taskKey, key -> repository
                                .findByTenantIdAndItemTypeAndDefinitionKey(
                                        tenantId,
                                        SearchConstants.TYPE_TASK, key)
                                .isPresent()));
    }

    private SearchIndexPort.ScrubResult scrub(String tenantId,
                                              String type,
                                              String definitionKey,
                                              Set<String> removed) {
        if (removed.isEmpty()) {
            return new SearchIndexPort.ScrubResult(0, 0);
        }
        List<SearchIndexPort.ItemRef> refs = scopeCandidates(tenantId,
                type, definitionKey).stream()
                .map(item -> new SearchIndexPort.ItemRef(item.type(),
                        item.id()))
                .toList();
        return index.scrubVariables(tenantId, refs, removed,
                SearchText::of);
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
