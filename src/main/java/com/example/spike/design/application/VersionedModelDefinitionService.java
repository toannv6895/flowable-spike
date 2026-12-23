package com.example.spike.design.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.example.spike.security.api.ModelContentGuard;
import com.example.spike.design.api.ModelReferences;
import com.example.spike.design.api.VersionedModelJson;
import com.example.spike.design.api.VersionedModelConstants;
import com.example.spike.design.api.VersionedModelException;
import com.example.spike.design.infrastructure.persistence.VersionedModelEntity;
import com.example.spike.design.infrastructure.persistence.VersionedModelRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shared authoring pattern for đợt-3 model types (document/template
 * pattern): deploying stores a new version with the content
 * verbatim, delete is soft and blocked 409 while another model
 * references the key, another tenant reads 404. Subclasses own the
 * type-specific validation and seed.
 */
public abstract class VersionedModelDefinitionService<
        T extends VersionedModelEntity> {

    private static final Pattern KEY_PATTERN = Pattern.compile(
            VersionedModelConstants.MODEL_KEY_PATTERN);

    protected final VersionedModelRepository<T> repository;
    protected final ModelReferences references;
    protected final ObjectMapper objectMapper = new ObjectMapper();
    private final Function<Object[], T> factory;

    protected VersionedModelDefinitionService(
            VersionedModelRepository<T> repository,
            ModelReferences references,
            Function<Object[], T> factory) {
        this.repository = repository;
        this.references = references;
        this.factory = factory;
    }

    /** One authored model (latest version of a key). */
    public record Model(String id, String key, String name, int version,
                        JsonNode content, long usageCount,
                        Instant updatedAt) {
    }

    protected abstract String modelType();

    protected abstract String label();

    protected abstract String seedKey();

    protected abstract ObjectNode seedContent();

    /** Type validation; throws VersionedModelException on problems. */
    protected abstract void validate(ObjectNode content);

    /** Defaults applied before validation (observed demo defaults). */
    protected void applyDefaults(ObjectNode content) {
    }

    @Transactional
    public List<Model> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, T> latest = new LinkedHashMap<>();
        for (T definition : repository.findByTenantIdOrderByNameAsc(
                tenant)) {
            latest.merge(definition.getModelKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<Model> models = new ArrayList<>();
        for (T definition : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public Model getModel(String tenant, String key) {
        ensureSeed(tenant);
        return toModel(tenant, latestRequired(tenant, key));
    }

    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        return (ObjectNode) getModel(tenant, key).content().deepCopy();
    }

    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    @Transactional
    public Model deployModel(String tenant, String key, JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw VersionedModelException.invalid(label() + " key must match "
                    + VersionedModelConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        if (body == null || !body.isObject()) {
            throw VersionedModelException.invalid(
                    label() + " body must be a JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        content.put("key", key);
        if (text(content, "name") == null) {
            content.put("name", key);
        }
        applyDefaults(content);
        ModelContentGuard.rejectCredentials(content,
                VersionedModelException::invalid);
        validate(content);
        List<T> versions = repository
                .findByTenantIdAndModelKeyOrderByVersionDesc(tenant, key);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        T definition = factory.apply(new Object[] {
                UUID.randomUUID().toString(), tenant, key,
                text(content, "name"), nextVersion, content.toString(),
                Instant.now()});
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<T> versions = repository
                .findByTenantIdAndModelKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw VersionedModelException.notFound(label(), key);
        }
        List<String> refs = references.references(tenant, modelType(),
                key);
        if (!refs.isEmpty()) {
            throw VersionedModelException.conflict(
                    label() + " " + key + " is referenced by " + refs);
        }
        Instant now = Instant.now();
        for (T version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    protected T latestRequired(String tenant, String key) {
        List<T> versions = repository
                .findByTenantIdAndModelKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw VersionedModelException.notFound(label(), key);
        }
        return versions.get(0);
    }

    protected Model toModel(String tenant, T definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(definition.getContentJson());
        } catch (Exception e) {
            content = objectMapper.createObjectNode();
        }
        return new Model(definition.getId(), definition.getModelKey(),
                definition.getName(), definition.getVersion(), content,
                references.usageCount(tenant, modelType(),
                        definition.getModelKey()),
                definition.getUpdatedAt());
    }

    private void ensureSeed(String tenant) {
        if (repository.existsByTenantIdAndModelKey(tenant, seedKey())) {
            return;
        }
        ObjectNode content = seedContent();
        repository.save(factory.apply(new Object[] {
                UUID.randomUUID().toString(), tenant, seedKey(),
                text(content, "name"), 1, content.toString(),
                Instant.now()}));
    }

    // --- JSON helpers shared by subclasses ---

    public static String text(JsonNode node, String field) {
        return VersionedModelJson.text(node, field);
    }

    public static List<String> stringList(JsonNode node, String field) {
        return VersionedModelJson.stringList(node, field);
    }

    protected static void requireArray(ObjectNode content, String field,
                                       String label) {
        JsonNode node = content.get(field);
        if (node != null && !node.isNull() && !node.isArray()) {
            throw VersionedModelException.invalid(
                    label + " '" + field + "' must be an array");
        }
    }
}
