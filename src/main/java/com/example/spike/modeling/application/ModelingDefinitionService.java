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

    /** Column limits of ModelingDefinitionEntity; checked up front so an
     *  over-long value is a 400 naming the limit, not a 500 from the DB. */
    static final int MAX_KEY_LENGTH = 255;
    static final int MAX_NAME_LENGTH = 255;
    // 1000 plan items serialize to ~155k chars of content and a
    // comparable XML; 2M keeps large cases saveable with headroom
    // while still bounding abuse. Production columns are text.
    static final int MAX_CONTENT_LENGTH = 2_000_000;
    static final int MAX_XML_LENGTH = 2_000_000;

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

    /**
     * Internal save (seed/package import): the caller is the system
     * itself replacing content deliberately, so no version expectation
     * is required. API callers must use the user save below.
     */
    @Transactional
    public ModelingDefinition save(String tenantId, String type, String key, String name,
                                   JsonNode content, String xml) {
        return saveInternal(tenantId, null, type, key, name, content, xml,
                null, false);
    }

    /**
     * Saves a new version as {@code user} (null acts as 'system'). Fails
     * with 409 {@code MODELING_LOCKED} when another user holds an unexpired
     * edit lock, and with 409 {@code MODELING_VERSION_CONFLICT} when
     * {@code expectedVersion} differs from the current latest version
     * (0 when the definition does not exist yet). Overwrite protection
     * is not opt-in: saving over an existing definition without an
     * {@code expectedVersion} is also a 409, never a silent overwrite;
     * only creating a brand-new definition may omit it.
     */
    @Transactional
    public ModelingDefinition save(String tenantId, String user, String type, String key,
                                   String name, JsonNode content, String xml,
                                   Integer expectedVersion) {
        return saveInternal(tenantId, user, type, key, name, content, xml,
                expectedVersion, true);
    }

    private ModelingDefinition saveInternal(String tenantId, String user,
            String type, String key, String name, JsonNode content,
            String xml, Integer expectedVersion,
            boolean requireExpectedVersion) {
        requireSupportedType(type);
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400,
                    "key must match " + KEY_PATTERN.pattern());
        }
        if (name == null || name.isBlank()) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400, "name is required");
        }
        if (codec.toJson(content) == null
                && (xml == null || xml.isBlank())) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400,
                    "content or xml is required: a definition with "
                            + "neither cannot be opened or deployed");
        }
        // A CMMN/BPMN definition saved from content alone (no XML) can
        // be opened but never deployed or started: reject it at save
        // time with the reason instead of storing a dead definition.
        // Drafts with an empty graph and no XML stay allowed (editor
        // creates those before the first element); only real content
        // needs its XML.
        if ((ModelingTypes.CMMN.equals(type)
                || ModelingTypes.BPMN.equals(type))
                && (xml == null || xml.isBlank())
                && content != null && content.has("nodes")
                && content.get("nodes").isArray()
                && !content.get("nodes").isEmpty()) {
            throw new ModelingException(ErrorCodes.XML_MISSING, 422,
                    type.toUpperCase(java.util.Locale.ROOT)
                            + " content with nodes must be saved together "
                            + "with its XML; content alone cannot be "
                            + "deployed or started");
        }
        requireLength("key", key, MAX_KEY_LENGTH);
        requireLength("name", name, MAX_NAME_LENGTH);
        requireLength("xml", xml, MAX_XML_LENGTH);
        requireLength("content", codec.toJson(content), MAX_CONTENT_LENGTH);
        lockService.assertSaveAllowed(tenantId, user, type, key);
        int latestVersion = repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .map(ModelingDefinitionEntity::getVersion)
                .orElse(0);
        if (requireExpectedVersion && expectedVersion == null
                && latestVersion > 0) {
            throw new ModelingException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Version conflict for " + type + " '" + key
                            + "': expectedVersion is required when saving "
                            + "over version " + latestVersion
                            + "; reload and retry so another save is not "
                            + "overwritten silently");
        }
        if (expectedVersion != null && expectedVersion != latestVersion) {
            throw new ModelingException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Version conflict for " + type + " '" + key + "': expected version "
                            + expectedVersion + " but actual latest version is " + latestVersion);
        }
        try {
            ModelingDefinitionEntity saved = repository.saveAndFlush(
                    new ModelingDefinitionEntity(
                            tenantId, type, key, name, latestVersion + 1,
                            codec.toJson(content), xml, Instant.now()));
            return view(saved);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Concurrent save won the unique (tenant,type,key,version)
            // race between the latest-version read and this insert.
            throw new ModelingException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Version conflict for " + type + " '" + key
                            + "': another save landed first; reload and retry");
        }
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

    private void requireLength(String field, String value, int max) {
        if (value != null && value.length() > max) {
            throw new ModelingException(ErrorCodes.DEFINITION_INVALID, 400,
                    field + " is too long: " + value.length()
                            + " characters, maximum is " + max);
        }
    }

    /** True when the key exists only under a different tenant. */
    @Transactional(readOnly = true)
    public boolean existsInAnotherTenant(String tenantId, String type,
                                         String key) {
        requireSupportedType(type);
        return repository
                .findFirstByModelTypeAndDefinitionKeyOrderByVersionDesc(type, key)
                .map(entity -> !entity.getTenantId().equals(tenantId))
                .orElse(false);
    }

    public ModelingException notFound(String type, String key) {
        return new ModelingException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "No " + type + " definition '" + key + "' in this tenant");
    }

    private ModelingDefinition view(ModelingDefinitionEntity entity) {
        return new ModelingDefinition(entity.getModelType(), entity.getDefinitionKey(),
                entity.getName(), entity.getVersion(), entity.getTenantId(),
                codec.fromJson(entity.getContentJson()), entity.getXml(), entity.getUpdatedAt());
    }
}
