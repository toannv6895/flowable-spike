package com.example.spike.content.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionEntity;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionRepository;
import com.example.spike.content.infrastructure.persistence.AtomicSeedInserter;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Document/content definitions (content types) and the DOC-04 document
 * model authoring behind them.
 *
 * <p>Observed Enterprise model JSON is only
 * {@code {name,key,forms:{create|edit:{key}}}} and the metadata form is a
 * plain form definition. Deploying a model stores a new
 * {@code content_definition} version; Work reads the latest non-deleted
 * version per key through document-definitions. The three observed
 * defaults (contract/general/policy) are seeded per tenant on first use.
 * Delete is soft and blocked while any content item references any
 * version of the key [own-decision; the demo editor was not observed].
 */
@Service
public class ContentDefinitionService {

    private static final Pattern KEY_PATTERN =
            Pattern.compile(ContentConstants.MODEL_KEY_PATTERN);

    private final ContentDefinitionRepository repository;
    private final ContentItemRepository items;
    private final FormDefinitionRepository forms;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicSeedInserter seedInserter;

    public ContentDefinitionService(ContentDefinitionRepository repository,
                                    ContentItemRepository items,
                                    FormDefinitionRepository forms,
                                    AtomicSeedInserter seedInserter) {
        this.repository = repository;
        this.items = items;
        this.forms = forms;
        this.seedInserter = seedInserter;
    }

    /** One authored document model (latest version of a key). */
    public record DocumentModel(String id, String key, String name, int version,
                                String createFormKey, String editFormKey,
                                long usageCount, Instant updatedAt) {
    }

    @Transactional
    public List<ContentDefinitionEntity> list(String tenant) {
        ensureDefaults(tenant);
        return repository.findByTenantIdOrderByNameAsc(tenant);
    }

    /** Latest non-deleted definition per key, for Work content types. */
    @Transactional
    public Map<String, Object> listView(String tenant) {
        List<Map<String, Object>> view = new ArrayList<>();
        for (ContentDefinitionEntity definition : latestPerKey(tenant).values()) {
            if (!definition.isDeleted()) {
                view.add(definitionView(definition));
            }
        }
        return Map.of("items", view);
    }

    /** Validate a definitionId for attach; deleted definitions reject. */
    @Transactional
    public ContentDefinitionEntity required(String tenant, String definitionId) {
        ensureDefaults(tenant);
        ContentDefinitionEntity definition = repository
                .findByIdAndTenantId(definitionId, tenant)
                .orElseThrow(() -> ContentException.invalid(
                        ContentConstants.PROBLEM_DEFINITION_NOT_FOUND,
                        "Document definition " + definitionId + " not found"));
        if (definition.isDeleted()) {
            throw ContentException.invalid(
                    ContentConstants.PROBLEM_DEFINITION_NOT_FOUND,
                    "Document definition " + definitionId + " is deleted");
        }
        return definition;
    }

    /**
     * Latest non-deleted definition for a key (DOC-06 upload/gallery
     * resolve content models by key). Unknown/deleted key rejects with
     * {@code definitionNotFound}, like {@link #required}.
     */
    @Transactional
    public ContentDefinitionEntity requiredByKey(String tenant, String key) {
        ensureDefaults(tenant);
        List<ContentDefinitionEntity> versions = repository
                .findByTenantIdAndDefinitionKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw ContentException.invalid(
                    ContentConstants.PROBLEM_DEFINITION_NOT_FOUND,
                    "Document definition " + key + " not found");
        }
        return versions.get(0);
    }

    /** All definition ids (every version) for the given keys. */
    @Transactional
    public List<String> idsForKeys(String tenant, List<String> keys) {
        ensureDefaults(tenant);
        List<String> ids = new ArrayList<>();
        for (String key : keys) {
            repository.findByTenantIdAndDefinitionKeyOrderByVersionDesc(
                    tenant, key).forEach(definition -> ids.add(definition.getId()));
        }
        return ids;
    }

    /** id -> name for view mapping; unknown ids resolve to null. */
    @Transactional
    public Map<String, String> namesById(String tenant) {
        Map<String, String> names = new HashMap<>();
        for (ContentDefinitionEntity definition : list(tenant)) {
            names.put(definition.getId(), definition.getName());
        }
        return names;
    }

    /** id -> definition key for view mapping (DOC-06 attachment refs). */
    @Transactional
    public Map<String, String> keysById(String tenant) {
        Map<String, String> keys = new HashMap<>();
        for (ContentDefinitionEntity definition : list(tenant)) {
            keys.put(definition.getId(), definition.getDefinitionKey());
        }
        return keys;
    }

    // --- DOC-04 document model authoring ----------------------------------

    /** All authored models (latest version per key, deleted excluded). */
    @Transactional
    public List<DocumentModel> listModels(String tenant) {
        List<DocumentModel> models = new ArrayList<>();
        for (ContentDefinitionEntity definition : latestPerKey(tenant).values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    /** One model by key; other tenants and deleted keys see 404. */
    @Transactional
    public DocumentModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /** Model JSON snapshot for app-package deploy ({name,key,forms}). */
    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        ContentDefinitionEntity definition = latestRequired(tenant, key);
        ObjectNode snapshot = objectMapper.createObjectNode();
        snapshot.put("key", definition.getDefinitionKey());
        snapshot.put("name", definition.getName());
        ObjectNode formsNode = snapshot.putObject("forms");
        if (definition.getCreateFormKey() != null) {
            formsNode.putObject("create").put("key", definition.getCreateFormKey());
        }
        if (definition.getEditFormKey() != null) {
            formsNode.putObject("edit").put("key", definition.getEditFormKey());
        }
        return snapshot;
    }

    @Transactional
    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    /**
     * Deploy a document model as a new definition version. Body accepts
     * the observed {@code {name, forms:{create:{key}, edit:{key}}}} shape
     * and the flat {@code {name, createFormKey, editFormKey}} editor
     * shape. Metadata form keys must exist as form definitions in the
     * tenant. Re-deploying a deleted key revives it at the next version.
     */
    @Transactional
    public DocumentModel deployModel(String tenant, String key, JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "Document model key must match "
                            + ContentConstants.MODEL_KEY_PATTERN);
        }
        ensureDefaults(tenant);
        String name = text(body, "name");
        if (name == null || name.isBlank()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "Document model name is required");
        }
        String createFormKey = formKey(body, "create", "createFormKey");
        String editFormKey = formKey(body, "edit", "editFormKey");
        requireForm(tenant, createFormKey);
        requireForm(tenant, editFormKey);
        List<ContentDefinitionEntity> versions = repository
                .findByTenantIdAndDefinitionKeyOrderByVersionDesc(tenant, key);
        int nextVersion = versions.isEmpty() ? 1 : versions.get(0).getVersion() + 1;
        Instant now = Instant.now();
        ContentDefinitionEntity definition = new ContentDefinitionEntity(
                UUID.randomUUID().toString(), tenant, key, name.trim(),
                nextVersion, now);
        definition.setCreateFormKey(createFormKey);
        definition.setEditFormKey(editFormKey);
        definition.setMetadataFormKey(editFormKey != null ? editFormKey : createFormKey);
        repository.save(definition);
        return toModel(tenant, definition);
    }

    /**
     * Soft-delete every version of a model. Blocked (409) while content
     * items still reference any version, so Work never loses the type of
     * an existing document [own-decision].
     */
    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureDefaults(tenant);
        List<ContentDefinitionEntity> versions = repository
                .findByTenantIdAndDefinitionKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw ContentException.notFound("Document model " + key + " not found");
        }
        long usage = usageCount(tenant, versions);
        if (usage > 0) {
            throw ContentException.conflict(
                    ContentConstants.PROBLEM_DEFINITION_IN_USE,
                    "Document model " + key + " is used by " + usage
                            + " content item(s)");
        }
        Instant now = Instant.now();
        for (ContentDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    // --- internals ---------------------------------------------------------

    private Map<String, ContentDefinitionEntity> latestPerKey(String tenant) {
        Map<String, ContentDefinitionEntity> latestByKey = new LinkedHashMap<>();
        for (ContentDefinitionEntity definition : list(tenant)) {
            latestByKey.merge(definition.getDefinitionKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        return latestByKey;
    }

    private ContentDefinitionEntity latestRequired(String tenant, String key) {
        ensureDefaults(tenant);
        List<ContentDefinitionEntity> versions = repository
                .findByTenantIdAndDefinitionKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw ContentException.notFound("Document model " + key + " not found");
        }
        return versions.get(0);
    }

    private DocumentModel toModel(String tenant, ContentDefinitionEntity definition) {
        List<ContentDefinitionEntity> versions = repository
                .findByTenantIdAndDefinitionKeyOrderByVersionDesc(
                        tenant, definition.getDefinitionKey());
        return new DocumentModel(definition.getId(), definition.getDefinitionKey(),
                definition.getName(), definition.getVersion(),
                definition.getCreateFormKey(), definition.getEditFormKey(),
                usageCount(tenant, versions), definition.getUpdatedAt());
    }

    private long usageCount(String tenant, List<ContentDefinitionEntity> versions) {
        if (versions.isEmpty()) {
            return 0;
        }
        return items.countByTenantIdAndDefinitionIdIn(tenant,
                versions.stream().map(ContentDefinitionEntity::getId).toList());
    }

    private Map<String, Object> definitionView(ContentDefinitionEntity definition) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", definition.getId());
        item.put("key", definition.getDefinitionKey());
        item.put("name", definition.getName());
        item.put("version", definition.getVersion());
        Map<String, Object> formsView = new LinkedHashMap<>();
        if (definition.getCreateFormKey() != null) {
            formsView.put("create", Map.of("key", definition.getCreateFormKey()));
        }
        if (definition.getEditFormKey() != null) {
            formsView.put("edit", Map.of("key", definition.getEditFormKey()));
        }
        item.put("forms", formsView);
        return item;
    }

    private void requireForm(String tenant, String formKey) {
        if (formKey == null) {
            return;
        }
        boolean exists = !forms
                .findByTenantIdAndFormKeyOrderByVersionDesc(tenant, formKey)
                .isEmpty();
        if (!exists) {
            throw ContentException.invalid(
                    ContentConstants.PROBLEM_FORM_NOT_FOUND,
                    "Metadata form " + formKey + " not found");
        }
    }

    private String formKey(JsonNode body, String slot, String flatField) {
        String flat = text(body, flatField);
        if (flat != null) {
            return flat.isBlank() ? null : flat.trim();
        }
        JsonNode formsNode = body == null ? null : body.get("forms");
        JsonNode slotNode = formsNode == null ? null : formsNode.get(slot);
        if (slotNode == null || slotNode.isNull()) {
            return null;
        }
        String key = slotNode.isString() ? slotNode.asString()
                : text(slotNode, "key");
        return key == null || key.isBlank() ? null : key.trim();
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    field + " must be a string");
        }
        return value.asString();
    }

    // W4-DOC-1 (wave4, reopened): seed atomically in the caller's own
    // transaction/connection. No JVM lock and no REQUIRES_NEW second
    // connection, so concurrent first-use requests cannot exhaust the
    // pool waiting on each other; the unique constraint plus savepoint
    // handling in AtomicSeedInserter makes exactly one seeder win.
    private void ensureDefaults(String tenant) {
        Instant now = Instant.now();
        for (ContentConstants.DefaultDefinition def
                : ContentConstants.DEFAULT_DEFINITIONS) {
            if (!repository.existsByTenantIdAndDefinitionKey(
                    tenant, def.key())) {
                seedInserter.insertContentDefinitionIfAbsent(
                        tenant, def.key(), def.name(), now);
            }
        }
    }
}
