package com.example.spike.search.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.search.api.SearchException;
import com.example.spike.search.api.VariableExtractorDefinitions;
import com.example.spike.search.application.SearchIndexingService
        .ExtractorReindexScope;
import com.example.spike.search.infrastructure.persistence.VariableExtractorDefinitionEntity;
import com.example.spike.search.infrastructure.persistence.VariableExtractorDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Variable-extractor model authoring (B2), following the action
 * pattern: deploying stores a new {@code variable_extractor_definition}
 * version with the documented content shape verbatim; runtime reads
 * the latest non-deleted version per key. Another tenant's key is
 * indistinguishable from missing (404). Delete is soft.
 *
 * <p>Deploy/delete index lifecycle (B7, D8): removed targets are
 * scrubbed synchronously inside the deploy/delete transaction
 * (atomic with the definition change, gone before the response;
 * a rollback restores both), then a scoped reindex is scheduled
 * after commit via {@link SearchIndexingService} (queued +
 * extractorStale under a held rebuild claim). No dependency cycle:
 * indexing reads definitions through the repository, never through
 * this service, so direct injection is safe.
 */
@Service
public class VariableExtractorDefinitionService {

    private static final Logger log = LoggerFactory.getLogger(
            VariableExtractorDefinitionService.class);

    private final VariableExtractorDefinitionRepository repository;
    private final SearchIndexingService indexing;
    private final ExtractorTransform transform;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Reindex scopes of package deploys on this thread, waiting for
     * {@link #flushPendingReindex} (B9 suppress + batch). Keyed by
     * tenant + extractor key so deploy + compensation of the same
     * extractor merge into one scope.
     */
    private final ThreadLocal<Map<String, ExtractorReindexScope>>
            pendingReindex = ThreadLocal.withInitial(LinkedHashMap::new);

    public VariableExtractorDefinitionService(
            VariableExtractorDefinitionRepository repository,
            SearchIndexingService indexing,
            ExtractorTransform transform) {
        this.repository = repository;
        this.indexing = indexing;
        this.transform = transform;
    }

    /** One authored extractor model (latest version of a key). */
    public record ExtractorModel(String id, String key, String name,
                                 int version, JsonNode content,
                                 Instant updatedAt) {
    }

    @Transactional(readOnly = true)
    public List<ExtractorModel> listModels(String tenant) {
        Map<String, VariableExtractorDefinitionEntity> latest =
                new LinkedHashMap<>();
        for (VariableExtractorDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getExtractorKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<ExtractorModel> models = new ArrayList<>();
        for (VariableExtractorDefinitionEntity definition
                : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(definition));
            }
        }
        return models;
    }

    @Transactional(readOnly = true)
    public ExtractorModel getModel(String tenant, String key) {
        return toModel(latestRequired(tenant, key));
    }

    /** Latest parsed definition, for indexing/query consumers. */
    @Transactional(readOnly = true)
    public ExtractorDefinition definition(String tenant, String key) {
        return ExtractorDefinitionParser.parse(
                getModel(tenant, key).content(), key);
    }

    /**
     * Deploy as a new version: B0 validation plus B4 transform
     * compilation, so a bad expression fails here, never at index
     * time. The stored content carries the deployed version.
     */
    @Transactional
    public ExtractorModel deployModel(String tenant, String key,
                                      JsonNode body) {
        return deploy(tenant, key, body, false);
    }

    /**
     * Package deploy (B9): same deploy + synchronous scrub, but the
     * scoped reindex is accumulated for one batched flush after the
     * package finishes (see {@link VariableExtractorDefinitions}).
     */
    @Transactional
    public ExtractorModel deployModelSuppressed(String tenant,
                                                String key,
                                                JsonNode body) {
        return deploy(tenant, key, body, true);
    }

    private ExtractorModel deploy(String tenant, String key,
                                  JsonNode body,
                                  boolean suppressReindex) {
        ExtractorDefinition definition =
                ExtractorDefinitionParser.parse(body, key);
        validateTransforms(definition);
        List<VariableExtractorDefinitionEntity> versions = repository
                .findByTenantIdAndExtractorKeyOrderByVersionDesc(
                        tenant, definition.key());
        Previous previous = previousDefinition(versions);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        ObjectNode content = definition.content();
        content.put("version", nextVersion);
        VariableExtractorDefinitionEntity entity =
                new VariableExtractorDefinitionEntity(
                        UUID.randomUUID().toString(), tenant,
                        definition.key(), definition.name(),
                        nextVersion, content.toString(), Instant.now());
        repository.save(entity);
        applyLifecycle(tenant, previous, definition, suppressReindex);
        return toModel(entity);
    }

    /**
     * Schedule the batched reindex accumulated by suppressed
     * package deploys on this thread. Called by the package service
     * after deploy/rollback/compensation, before its response.
     * A scheduling failure is logged, never thrown into a finished
     * package deploy; the scrub already ran synchronously per model.
     */
    public void flushPendingReindex(String tenant) {
        Map<String, ExtractorReindexScope> pending =
                pendingReindex.get();
        if (pending.isEmpty()) {
            pendingReindex.remove();
            return;
        }
        List<ExtractorReindexScope> scopes = new ArrayList<>();
        pending.entrySet().removeIf(entry -> {
            if (entry.getKey().startsWith(tenant + "/")) {
                scopes.add(entry.getValue());
                return true;
            }
            return false;
        });
        if (pending.isEmpty()) {
            pendingReindex.remove();
        }
        for (ExtractorReindexScope scope : scopes) {
            try {
                indexing.scheduleExtractorReindex(tenant, scope);
            } catch (RuntimeException e) {
                log.error("Extractor reindex scheduling failed for "
                        + "tenant {} {}: {}", tenant,
                        scope.extractorKey(), e.getMessage(), e);
            }
        }
    }

    /** Verbatim content of the latest version (package snapshot). */
    @Transactional(readOnly = true)
    public ObjectNode modelSnapshot(String tenant, String key) {
        return (ObjectNode) getModel(tenant, key).content()
                .deepCopy();
    }

    @Transactional(readOnly = true)
    public int modelVersion(String tenant, String key) {
        return getModel(tenant, key).version();
    }

    /** Latest non-deleted definitions, for where-used scans (B10). */
    @Transactional(readOnly = true)
    public List<VariableExtractorDefinitions.DefinitionRow> rows(
            String tenant) {
        Map<String, VariableExtractorDefinitionEntity> latest =
                new LinkedHashMap<>();
        for (VariableExtractorDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getExtractorKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<VariableExtractorDefinitions.DefinitionRow> rows =
                new ArrayList<>();
        for (VariableExtractorDefinitionEntity definition
                : latest.values()) {
            if (!definition.isDeleted()) {
                rows.add(new VariableExtractorDefinitions
                        .DefinitionRow(definition.getExtractorKey(),
                                definition.getContentJson()));
            }
        }
        return rows;
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        List<VariableExtractorDefinitionEntity> versions = repository
                .findByTenantIdAndExtractorKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw notFound(key);
        }
        Previous previous = previousDefinition(versions);
        Instant now = Instant.now();
        for (VariableExtractorDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
        applyLifecycle(tenant, previous, null, false);
    }

    /**
     * B7 lifecycle for one deploy/delete: diff previous vs next
     * definition into reindex scopes, scrub removed targets
     * synchronously in this transaction, then schedule the scoped
     * reindex after commit (or accumulate it when suppressed).
     * An {@code extends} change produces two scopes: the old type
     * loses every old target, the new type gains the new ones.
     */
    private void applyLifecycle(String tenant, Previous previous,
                                ExtractorDefinition next,
                                boolean suppressReindex) {
        if (previous.unreadable()) {
            // Diff impossible: scrub nothing by name, reindex the
            // whole extended type so candidate rows rewrite from
            // the new definition (delete: nothing to schedule, the
            // rows age out on the next rebuild).
            if (next != null) {
                ExtractorReindexScope full = new ExtractorReindexScope(
                        next.extendsType(), next.key(), Set.of(),
                        Set.of(), Set.of());
                if (suppressReindex) {
                    pendingReindex.get().put(
                            tenant + "/" + next.key() + "/"
                                    + next.extendsType(), full);
                } else {
                    indexing.scheduleExtractorReindex(tenant, full);
                }
            }
            return;
        }
        for (ExtractorReindexScope scope
                : lifecycleScopes(previous.definition(), next)) {
            indexing.scrubExtractorTargets(tenant, scope);
            if (suppressReindex) {
                pendingReindex.get().merge(
                        tenant + "/" + scope.extractorKey() + "/"
                                + scope.extendsType(),
                        scope, VariableExtractorDefinitionService
                                ::mergeScopes);
            } else {
                indexing.scheduleExtractorReindex(tenant, scope);
            }
        }
    }

    private static ExtractorReindexScope mergeScopes(
            ExtractorReindexScope a, ExtractorReindexScope b) {
        // Deploy + compensation of one extractor: union the scope
        // keys (empty = unscoped wins) and removed targets. The
        // scrub already ran per deploy; the batched reindex only
        // needs the widest candidate set.
        Set<String> scopeKeys = a.scopeDefinitionKeys().isEmpty()
                || b.scopeDefinitionKeys().isEmpty()
                ? Set.of()
                : union(a.scopeDefinitionKeys(),
                        b.scopeDefinitionKeys());
        return new ExtractorReindexScope(a.extendsType(),
                a.extractorKey(), scopeKeys,
                union(a.removedVariableTargets(),
                        b.removedVariableTargets()),
                union(a.removedCustomTargets(),
                        b.removedCustomTargets()));
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> result = new LinkedHashSet<>(a);
        result.addAll(b);
        return result;
    }

    static List<ExtractorReindexScope> lifecycleScopes(
            ExtractorDefinition previous, ExtractorDefinition next) {
        if (previous == null && next == null) {
            return List.of();
        }
        if (previous != null && next != null
                && !previous.extendsType().equals(next.extendsType())) {
            return List.of(
                    scope(previous, null),
                    scope(null, next));
        }
        return List.of(scope(previous, next));
    }

    private static ExtractorReindexScope scope(
            ExtractorDefinition previous, ExtractorDefinition next) {
        ExtractorDefinition basis = next != null ? next : previous;
        // QA D2 rule-fingerprint diff: a target is scrubbed
        // synchronously when its rule was removed OR changed
        // (filter/path/transform/type/analyzer/scope/mode), so a
        // narrowed/changed rule never leaves the old value
        // serving while the reindex is queued. Unchanged rules
        // keep their values; the scoped reindex rewrites changed
        // targets from the new definition.
        Map<String, String> previousVirtual =
                ruleFingerprints(previous, false);
        Map<String, String> nextVirtual =
                ruleFingerprints(next, false);
        Set<String> removedVariables = new LinkedHashSet<>();
        previousVirtual.forEach((target, fingerprint) -> {
            if (!fingerprint.equals(nextVirtual.get(target))) {
                removedVariables.add(target);
            }
        });
        Map<String, String> previousCustom =
                ruleFingerprints(previous, true);
        Map<String, String> nextCustom =
                ruleFingerprints(next, true);
        Set<String> removedCustom = new LinkedHashSet<>();
        previousCustom.forEach((target, fingerprint) -> {
            if (!fingerprint.equals(nextCustom.get(target))) {
                removedCustom.add(target);
            }
        });
        return new ExtractorReindexScope(basis.extendsType(),
                basis.key(), scopeKeys(previous, next),
                removedVariables, removedCustom);
    }

    /**
     * Target → fingerprint of the rule producing it, per mode.
     * Custom targets also fold in the declared property
     * (type/analyzer); a declared property without an extractor
     * still fingerprints so dropping/changing it scrubs stamped
     * rows. Mode is part of the fingerprint via the per-mode map:
     * switching virtual↔custom scrubs the old mode's target.
     */
    private static Map<String, String> ruleFingerprints(
            ExtractorDefinition definition, boolean customMode) {
        Map<String, String> fingerprints = new LinkedHashMap<>();
        if (definition == null) {
            return fingerprints;
        }
        Map<String, ExtractorDefinition.VariableProperty> declared =
                new LinkedHashMap<>();
        for (ExtractorDefinition.VariableProperty property
                : definition.variableProperties()) {
            declared.put(property.name(), property);
        }
        for (ExtractorDefinition.Extractor extractor
                : definition.variableExtractors()) {
            if (extractor.customFieldMode() != customMode) {
                continue;
            }
            StringBuilder fingerprint = new StringBuilder()
                    .append(extractor.filterName()).append('\n')
                    .append(extractor.scopeDefinitionKey())
                    .append('\n')
                    .append(extractor.path()).append('\n')
                    .append(extractor.type()).append('\n')
                    .append(extractor.transform()).append('\n')
                    .append(extractor.transformExpression());
            if (customMode) {
                ExtractorDefinition.VariableProperty property =
                        declared.get(extractor.to());
                fingerprint.append('\n')
                        .append(property == null ? null
                                : property.type())
                        .append('\n')
                        .append(property == null ? null
                                : property.analyzer());
            }
            fingerprints.put(extractor.to(), fingerprint.toString());
        }
        if (customMode) {
            for (ExtractorDefinition.VariableProperty property
                    : definition.variableProperties()) {
                fingerprints.putIfAbsent(property.name(),
                        "declared\n" + property.type() + "\n"
                                + property.analyzer());
            }
        }
        return fingerprints;
    }

    /**
     * Filter scope keys of old+new; empty set means unscoped (every
     * item of the extended type) and wins whenever either side has
     * an unscoped extractor, so narrowing/widening never misses
     * rows the other side touched.
     */
    private static Set<String> scopeKeys(
            ExtractorDefinition previous, ExtractorDefinition next) {
        Set<String> keys = new LinkedHashSet<>();
        for (ExtractorDefinition definition
                : new ExtractorDefinition[] {previous, next}) {
            if (definition == null) {
                continue;
            }
            for (ExtractorDefinition.Extractor extractor
                    : definition.variableExtractors()) {
                if (extractor.scopeDefinitionKey() == null) {
                    return Set.of();
                }
                keys.add(extractor.scopeDefinitionKey());
            }
        }
        return keys;
    }

    /**
     * Parsed latest non-deleted definition before a deploy/delete,
     * or null when none. Unreadable stored content (validated at
     * its own deploy, so only corruption) logs and yields null:
     * the new deploy still proceeds and its full-scope reindex
     * rewrites candidate rows from scratch.
     */
    private record Previous(ExtractorDefinition definition,
                            boolean unreadable) {
    }

    private Previous previousDefinition(
            List<VariableExtractorDefinitionEntity> versions) {
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            return new Previous(null, false);
        }
        VariableExtractorDefinitionEntity latest = versions.get(0);
        try {
            return new Previous(ExtractorDefinitionParser.parse(
                    objectMapper.readTree(latest.getContentJson()),
                    latest.getExtractorKey()), false);
        } catch (RuntimeException e) {
            log.error("Stored variable extractor {} v{} unreadable, "
                    + "lifecycle diff skipped: {}",
                    latest.getExtractorKey(), latest.getVersion(),
                    e.getMessage());
            return new Previous(null, true);
        }
    }

    /**
     * Preview against sample variables through the pure
     * ExtractorEngine (B3): draft definition when supplied, else
     * the stored model. No index write. Body:
     * {@code {definition?, variables?, itemType?, definitionKey?,
     * parentDefinitionKey?, parentType?}}; itemType defaults from
     * the definition's {@code extends} so a bare draft previews.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(String tenant, String key,
                                       JsonNode body) {
        JsonNode draft = body == null ? null : body.get("definition");
        ExtractorDefinition definition;
        int version;
        if (draft != null && draft.isObject()) {
            definition = ExtractorDefinitionParser.parse(draft, key);
            validateTransforms(definition);
            version = 0;
        } else {
            ExtractorModel model = getModel(tenant, key);
            definition = ExtractorDefinitionParser.parse(
                    model.content(), key);
            version = model.version();
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        JsonNode variablesNode = body == null ? null
                : body.get("variables");
        if (variablesNode != null && variablesNode.isObject()) {
            variables.putAll(objectMapper.convertValue(variablesNode,
                    new tools.jackson.core.type.TypeReference<
                            Map<String, Object>>() {
                    }));
        }
        String itemType = text(body, "itemType");
        if (itemType == null) {
            itemType = switch (definition.extendsType()) {
                case ExtractorDefinition.EXTENDS_TASKS -> "task";
                case ExtractorDefinition.EXTENDS_PROCESS_INSTANCES ->
                        "process";
                default -> "case";
            };
        }
        ExtractorEngine.Result result = ExtractorEngine.extract(
                List.of(new ExtractorEngine.Applicable(definition,
                        version)),
                itemType, text(body, "definitionKey"),
                text(body, "parentDefinitionKey"),
                text(body, "parentType"), variables, transform);
        Map<String, Object> customFields = new LinkedHashMap<>();
        result.customFields().forEach((field, value) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("value", jsonScalar(value.value()));
            entry.put("analyzer", value.analyzer());
            customFields.put(field, entry);
        });
        Map<String, Object> view = new LinkedHashMap<>();
        Map<String, Object> virtual = new LinkedHashMap<>();
        result.variables().forEach((name, value) ->
                virtual.put(name, jsonScalar(value)));
        view.put("variables", virtual);
        view.put("customFields", customFields);
        view.put("warnings", result.warnings());
        return view;
    }

    private Object jsonScalar(Object value) {
        return value instanceof java.time.temporal.TemporalAccessor
                ? value.toString() : value;
    }

    private String text(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isString()
                && !node.asText().isBlank()
                ? node.asText().trim() : null;
    }

    private void validateTransforms(ExtractorDefinition definition) {
        for (ExtractorDefinition.Extractor extractor
                : definition.variableExtractors()) {
            if (extractor.transform()) {
                transform.validate(extractor.transformExpression());
            }
        }
    }

    private VariableExtractorDefinitionEntity latestRequired(
            String tenant, String key) {
        List<VariableExtractorDefinitionEntity> versions = repository
                .findByTenantIdAndExtractorKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw notFound(key);
        }
        return versions.get(0);
    }

    private ExtractorModel toModel(
            VariableExtractorDefinitionEntity definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(
                    definition.getContentJson());
        } catch (RuntimeException e) {
            throw SearchException.invalid(
                    "Stored variable extractor content is unreadable");
        }
        return new ExtractorModel(definition.getId(),
                definition.getExtractorKey(), definition.getName(),
                definition.getVersion(), content,
                definition.getUpdatedAt());
    }

    private SearchException notFound(String key) {
        return SearchException.notFound(
                "Variable extractor model " + key + " not found");
    }
}
