package com.example.spike.modeling.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned, tenant-scoped store for modeling definitions. Every save
 * inserts a new version (drafts may be invalid; validation is a separate
 * endpoint), reads return the latest version per key, and another tenant's
 * definition is indistinguishable from a missing one (404). A save is
 * blocked with 409 when another user holds the edit lock, or when the
 * caller's {@code expectedVersion} no longer matches the latest version.
 */
@Service
public class ModelingDefinitionService {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");

    private final ModelingDefinitionRepository repository;
    private final ModelingLockService lockService;
    private final ModelingJsonCodec codec;

    public ModelingDefinitionService(ModelingDefinitionRepository repository,
                                     ModelingLockService lockService,
                                     ModelingJsonCodec codec) {
        this.repository = repository;
        this.lockService = lockService;
        this.codec = codec;
    }

    /** Backward-compatible save (seed/internal callers): no version expectation. */
    @Transactional
    public ModelingDefinition save(String tenantId, String type, String key, String name,
                                   JsonNode content, String xml) {
        return save(tenantId, null, type, key, name, content, xml, null);
    }

    /**
     * Saves a new version as {@code user} (null acts as 'system'). Fails
     * with 409 {@code MODELING_LOCKED} when another user holds an unexpired
     * edit lock, and with 409 {@code MODELING_VERSION_CONFLICT} when
     * {@code expectedVersion} is non-null and differs from the current
     * latest version (0 when the definition does not exist yet).
     */
    @Transactional
    public ModelingDefinition save(String tenantId, String user, String type, String key,
                                   String name, JsonNode content, String xml,
                                   Integer expectedVersion) {
        requireSupportedType(type);
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400,
                    "key must match " + KEY_PATTERN.pattern());
        }
        if (name == null || name.isBlank()) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400, "name is required");
        }
        lockService.assertSaveAllowed(tenantId, user, type, key);
        int latestVersion = repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .map(ModelingDefinitionEntity::getVersion)
                .orElse(0);
        if (expectedVersion != null && expectedVersion != latestVersion) {
            throw new ModelingException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Version conflict for " + type + " '" + key + "': expected version "
                            + expectedVersion + " but actual latest version is " + latestVersion);
        }
        ModelingDefinitionEntity saved = repository.save(new ModelingDefinitionEntity(
                tenantId, type, key, name, latestVersion + 1, codec.toJson(content), xml,
                Instant.now()));
        return view(saved);
    }

    /** Latest version per key in the tenant, optionally filtered by type. */
    @Transactional(readOnly = true)
    public List<ModelingDefinition> list(String tenantId, String type) {
        List<ModelingDefinitionEntity> rows = type == null || type.isBlank()
                ? repository.findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(tenantId)
                : repository.findByTenantIdAndModelTypeOrderByDefinitionKeyAscVersionDesc(
                        tenantId, requireSupportedType(type));
        Map<String, ModelingDefinition> latest = new LinkedHashMap<>();
        for (ModelingDefinitionEntity row : rows) {
            latest.putIfAbsent(row.getModelType() + "/" + row.getDefinitionKey(), view(row));
        }
        return new ArrayList<>(latest.values());
    }

    @Transactional(readOnly = true)
    public ModelingDefinition getRequired(String tenantId, String type, String key) {
        requireSupportedType(type);
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .map(this::view)
                .orElseThrow(() -> notFound(type, key));
    }

    /** Latest definition or empty; never throws for a missing key. */
    @Transactional(readOnly = true)
    public java.util.Optional<ModelingDefinition> findLatest(
            String tenantId, String type, String key) {
        requireSupportedType(type);
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenantId, type, key)
                .map(this::view);
    }

    /** All versions of one definition, newest first; 404 when none exist in the tenant. */
    @Transactional(readOnly = true)
    public List<ModelingDefinition> listVersions(String tenantId, String type, String key) {
        requireSupportedType(type);
        List<ModelingDefinitionEntity> rows = repository
                .findByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key);
        if (rows.isEmpty()) {
            throw notFound(type, key);
        }
        return rows.stream().map(this::view).toList();
    }

    /** One exact version; 404 when missing or owned by another tenant. */
    @Transactional(readOnly = true)
    public ModelingDefinition getVersion(String tenantId, String type, String key, int version) {
        requireSupportedType(type);
        return repository
                .findByTenantIdAndModelTypeAndDefinitionKeyAndVersion(tenantId, type, key, version)
                .map(this::view)
                .orElseThrow(() -> new ModelingException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "No " + type + " definition '" + key + "' version " + version
                                + " in this tenant"));
    }

    @Transactional(readOnly = true)
    public boolean exists(String tenantId, String type, String key) {
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .isPresent();
    }

    public String requireSupportedType(String type) {
        if (!ModelingTypes.isSupported(type)) {
            throw new ModelingException(ErrorCodes.TYPE_UNSUPPORTED, 400,
                    "type must be one of " + ModelingTypes.ALL);
        }
        return type;
    }

    private ModelingException notFound(String type, String key) {
        return new ModelingException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "No " + type + " definition '" + key + "' in this tenant");
    }

    private ModelingDefinition view(ModelingDefinitionEntity entity) {
        return new ModelingDefinition(entity.getModelType(), entity.getDefinitionKey(),
                entity.getName(), entity.getVersion(), entity.getTenantId(),
                codec.fromJson(entity.getContentJson()), entity.getXml(), entity.getUpdatedAt());
    }
}
