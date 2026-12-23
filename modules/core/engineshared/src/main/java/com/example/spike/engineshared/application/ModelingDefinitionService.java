package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefinitionWriter;

import com.example.spike.engineshared.api.EngineDefinitionReader;


import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned, tenant-scoped store for modeling definitions. Every save
 * inserts a new version (drafts may be invalid; validation is a separate
 * endpoint), reads return the latest version per key, and another tenant's
 * definition is indistinguishable from a missing one (404). A save is
 * blocked with 409 when another user holds the edit lock, or when the
 * caller's {@code expectedVersion} no longer matches the latest version.
 *
 * <p>The {@code loanDecision} DMN / {@code loanCase} CMMN sample seeds
 * materialise lazily per tenant on first access (list, or a read of the
 * seed key itself), like every other module's {@code ensureSeed(tenant)}:
 * the editor defaults and the per-tenant action/businessApi/test seeds
 * reference those keys, so seeding them only in the default tenant left
 * a fresh tenant with dangling references — the default decisionService
 * save failed 422 and its orphan registry entry blocked app-package
 * deploy (EXP-W5-5). Seeding is insert-only: an existing version (seed
 * or user edit) is never overwritten, and a custom key in another
 * tenant still reads as 404.
 */
@Service
public class ModelingDefinitionService
        implements EngineDefinitionReader, EngineDefinitionWriter {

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

    /** Serialises first-access seeding per tenant in this JVM (the
     *  same JVM-local limitation TenantDeployLock documents); without
     *  it two concurrent first accesses race the unique
     *  (tenant,type,key,version) constraint and one fails 409. */
    private static final ConcurrentHashMap<String, Object> SEED_LOCKS =
            new ConcurrentHashMap<>();

    private final ModelingDefinitionRepository repository;
    private final ModelingLockService lockService;
    private final ModelingJsonCodec codec;

    /** Self proxy so seeding runs in its own write transaction even
     *  when the caller is a read-only read; null in hand-built tests. */
    @Autowired(required = false)
    private ObjectProvider<ModelingDefinitionService> selfProvider;

    /** Content-to-XML compilers by model type (dmn bean); empty in
     *  hand-built tests, where a blank-XML DMN save then fails with
     *  the same XML_MISSING error as uncompilable content. */
    @Autowired(required = false)
    private java.util.List<EngineDefinitionWriter.DefinitionContentCompilerPort>
            contentCompilers;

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
    public EngineDefinition save(String tenantId, String type, String key, String name,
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
    public EngineDefinition save(String tenantId, String user, String type, String key,
                                   String name, JsonNode content, String xml,
                                   Integer expectedVersion) {
        return saveInternal(tenantId, user, type, key, name, content, xml,
                expectedVersion, true);
    }

    private EngineDefinition saveInternal(String tenantId, String user,
            String type, String key, String name, JsonNode content,
            String xml, Integer expectedVersion,
            boolean requireExpectedVersion) {
        requireSupportedType(type);
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 400,
                    "key must match " + KEY_PATTERN.pattern());
        }
        if (name == null || name.isBlank()) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 400, "name is required");
        }
        if (codec.toJson(content) == null
                && (xml == null || xml.isBlank())) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 400,
                    "content or xml is required: a definition with "
                            + "neither cannot be opened or deployed");
        }
        // A CMMN/BPMN definition saved from content alone (no XML) can
        // be opened but never deployed or started: reject it at save
        // time with the reason instead of storing a dead definition.
        // Drafts with an empty graph and no XML stay allowed (editor
        // creates those before the first element); only real content
        // needs its XML.
        if ((EngineModelTypes.CMMN.equals(type)
                || EngineModelTypes.BPMN.equals(type))
                && (xml == null || xml.isBlank())
                && content != null && content.has("nodes")
                && content.get("nodes").isArray()
                && !content.get("nodes").isEmpty()) {
            throw new EngineException(ErrorCodes.XML_MISSING, 422,
                    type.toUpperCase(java.util.Locale.ROOT)
                            + " content with nodes must be saved together "
                            + "with its XML; content alone cannot be "
                            + "deployed or started");
        }
        // DMN content without XML: the server compiles the table to
        // XML (like the editor does), so a 200 save is always
        // deployable/evaluable and a blank-XML overwrite can never
        // silently wipe a working artifact (dmn-qa-runtime-1).
        // Content with no table at all is rejected instead of stored
        // as a dead definition.
        if (EngineModelTypes.DMN.equals(type)
                && (xml == null || xml.isBlank())) {
            xml = compileContent(type, key, name, content)
                    .orElseThrow(() -> new EngineException(
                            ErrorCodes.XML_MISSING, 422,
                            "DMN content has no decision table to "
                                    + "compile; supply a table "
                                    + "(inputs, outputs, rules) or "
                                    + "DMN XML"));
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
            throw new EngineException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Version conflict for " + type + " '" + key
                            + "': expectedVersion is required when saving "
                            + "over version " + latestVersion
                            + "; reload and retry so another save is not "
                            + "overwritten silently");
        }
        if (expectedVersion != null && expectedVersion != latestVersion) {
            throw new EngineException(ErrorCodes.VERSION_CONFLICT, 409,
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
            throw new EngineException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Version conflict for " + type + " '" + key
                            + "': another save landed first; reload and retry");
        }
    }

    /** True for the two per-tenant sample seeds (EXP-W5-5). */
    static boolean isSeedDefinition(String type, String key) {
        return (EngineModelTypes.DMN.equals(type)
                && ModelingSeedDefinitions.DMN_KEY.equals(key))
                || (EngineModelTypes.CMMN.equals(type)
                && ModelingSeedDefinitions.CMMN_KEY.equals(key));
    }

    private void ensureSeedIfRequested(String tenantId, String type,
                                       String key) {
        if (isSeedDefinition(type, key)) {
            ensureSeedDefinitions(tenantId);
        }
    }

    /**
     * Materialises the loanDecision/loanCase seeds in {@code tenantId}
     * when absent. Fast path is two existence reads; the insert runs
     * under a per-tenant lock in a REQUIRES_NEW transaction so a
     * read-only caller still gets a committed seed it can then read,
     * and concurrent first accesses cannot race the version constraint.
     */
    public void ensureSeedDefinitions(String tenantId) {
        if (tenantId == null || tenantId.isBlank() || repository == null) {
            return;
        }
        if (seedPresent(tenantId, EngineModelTypes.DMN,
                ModelingSeedDefinitions.DMN_KEY)
                && seedPresent(tenantId, EngineModelTypes.CMMN,
                        ModelingSeedDefinitions.CMMN_KEY)) {
            return;
        }
        synchronized (SEED_LOCKS.computeIfAbsent(tenantId,
                ignored -> new Object())) {
            ModelingDefinitionService self = selfProvider == null
                    ? null : selfProvider.getIfAvailable();
            if (self != null && self != this) {
                self.seedDefinitionsTx(tenantId);
            } else {
                seedDefinitionsTx(tenantId);
            }
        }
    }

    /** Insert-only seed write; existing versions are left untouched. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void seedDefinitionsTx(String tenantId) {
        seedOne(tenantId, EngineModelTypes.DMN,
                ModelingSeedDefinitions.DMN_KEY,
                ModelingSeedDefinitions.DMN_NAME,
                ModelingSeedDefinitions.DMN_CONTENT,
                ModelingSeedDefinitions.DMN_XML);
        seedOne(tenantId, EngineModelTypes.CMMN,
                ModelingSeedDefinitions.CMMN_KEY,
                ModelingSeedDefinitions.CMMN_NAME,
                ModelingSeedDefinitions.CMMN_CONTENT,
                ModelingSeedDefinitions.CMMN_XML);
    }

    private boolean seedPresent(String tenantId, String type, String key) {
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenantId, type, key)
                .isPresent();
    }

    private void seedOne(String tenantId, String type, String key,
                         String name, String contentJson, String xml) {
        if (seedPresent(tenantId, type, key)) {
            return;
        }
        saveInternal(tenantId, null, type, key, name,
                codec.parse(contentJson), xml, null, false);
    }

    /** Latest version per key in the tenant, optionally filtered by type. */
    @Transactional(readOnly = true)
    public List<EngineDefinition> list(String tenantId, String type) {
        ensureSeedDefinitions(tenantId);
        List<ModelingDefinitionEntity> rows = type == null || type.isBlank()
                ? repository.findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(tenantId)
                : repository.findByTenantIdAndModelTypeOrderByDefinitionKeyAscVersionDesc(
                        tenantId, requireSupportedType(type));
        Map<String, EngineDefinition> latest = new LinkedHashMap<>();
        for (ModelingDefinitionEntity row : rows) {
            latest.putIfAbsent(row.getModelType() + "/" + row.getDefinitionKey(), view(row));
        }
        return new ArrayList<>(latest.values());
    }

    @Transactional(readOnly = true)
    public EngineDefinition getRequired(String tenantId, String type, String key) {
        requireSupportedType(type);
        ensureSeedIfRequested(tenantId, type, key);
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .map(this::view)
                .orElseThrow(() -> notFound(type, key));
    }

    /** Latest definition or empty; never throws for a missing key. */
    @Transactional(readOnly = true)
    public java.util.Optional<EngineDefinition> findLatest(
            String tenantId, String type, String key) {
        requireSupportedType(type);
        ensureSeedIfRequested(tenantId, type, key);
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenantId, type, key)
                .map(this::view);
    }

    /** All versions of one definition, newest first; 404 when none exist in the tenant. */
    @Transactional(readOnly = true)
    public List<EngineDefinition> listVersions(String tenantId, String type, String key) {
        requireSupportedType(type);
        ensureSeedIfRequested(tenantId, type, key);
        List<ModelingDefinitionEntity> rows = repository
                .findByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key);
        if (rows.isEmpty()) {
            throw notFound(type, key);
        }
        return rows.stream().map(this::view).toList();
    }

    /** One exact version; 404 when missing or owned by another tenant. */
    @Transactional(readOnly = true)
    public EngineDefinition getVersion(String tenantId, String type, String key, int version) {
        requireSupportedType(type);
        ensureSeedIfRequested(tenantId, type, key);
        return repository
                .findByTenantIdAndModelTypeAndDefinitionKeyAndVersion(tenantId, type, key, version)
                .map(this::view)
                .orElseThrow(() -> new EngineException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "No " + type + " definition '" + key + "' version " + version
                                + " in this tenant"));
    }

    @Transactional(readOnly = true)
    public boolean exists(String tenantId, String type, String key) {
        ensureSeedIfRequested(tenantId, type, key);
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(tenantId, type, key)
                .isPresent();
    }

    public String requireSupportedType(String type) {
        if (!EngineModelTypes.isSupported(type)) {
            throw new EngineException(ErrorCodes.TYPE_UNSUPPORTED, 400,
                    "type must be one of " + EngineModelTypes.ALL);
        }
        return type;
    }

    private void requireLength(String field, String value, int max) {
        if (value != null && value.length() > max) {
            throw new EngineException(ErrorCodes.DEFINITION_INVALID, 400,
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

    public EngineException notFound(String type, String key) {
        return new EngineException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "No " + type + " definition '" + key + "' in this tenant");
    }

    private java.util.Optional<String> compileContent(
            String type, String key, String name, JsonNode content) {
        if (contentCompilers == null) {
            return java.util.Optional.empty();
        }
        return contentCompilers.stream()
                .filter(compiler -> type.equals(compiler.type()))
                .findFirst()
                .flatMap(compiler -> compiler.compileContent(key, name,
                        content));
    }

    @Override
    public List<ReferenceRow> referenceRows(String tenantId) {
        return repository
                .findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(
                        tenantId)
                .stream()
                .map(row -> new ReferenceRow(row.getModelType(),
                        row.getDefinitionKey(), row.getVersion(),
                        row.getContentJson(), row.getXml()))
                .toList();
    }

    @Override
    public java.util.Optional<ReferenceRow> latestReferenceRow(
            String tenantId, String type, String key) {
        return repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenantId, type, key)
                .map(row -> new ReferenceRow(row.getModelType(),
                        row.getDefinitionKey(), row.getVersion(),
                        row.getContentJson(), row.getXml()));
    }

    private EngineDefinition view(ModelingDefinitionEntity entity) {
        return new EngineDefinition(entity.getModelType(), entity.getDefinitionKey(),
                entity.getName(), entity.getVersion(), entity.getTenantId(),
                codec.fromJson(entity.getContentJson()), entity.getXml(), entity.getUpdatedAt());
    }
}
