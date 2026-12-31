package com.example.spike.page.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageDefaults;
import com.example.spike.page.api.PageException;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ProblemIds;
import com.example.spike.page.api.ValidationProblem;
import com.example.spike.page.infrastructure.persistence.PageDefinitionEntity;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.page.api.ModelRegistryPort;
import com.example.spike.page.api.PageDefinitions;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.form.api.SeedDefinitionSync;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;

/**
 * Versioned page definition management, mirroring the form definition
 * service: the stored document is the submitted content enriched with
 * version, tenantId and deployedAt; every deploy creates a new version under
 * the caller's tenant and other tenants cannot see it (404). Seeds
 * {@code slaDefinitionsPage} (datatable over the slaDefinitions datasource)
 * in the default tenant.
 */
@Service
public class PageDefinitionService implements PageDefinitions {

    private final PageDefinitionRepository repository;
    private final PageDefinitionValidator validator;
    private final AuditTrail unifiedAudit;
    private final ModelRegistryPort designRegistry;
    private final PageDefinitionConverter converter = new PageDefinitionConverter();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PageDefinitionService(PageDefinitionRepository repository,
                                 PageDefinitionValidator validator) {
        this(repository, validator, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PageDefinitionService(PageDefinitionRepository repository,
                                 PageDefinitionValidator validator,
                                 AuditTrail unifiedAudit,
                                 ModelRegistryPort designRegistry) {
        this.repository = repository;
        this.validator = validator;
        this.unifiedAudit = unifiedAudit;
        this.designRegistry = designRegistry;
        seedSample();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        List<ValidationProblem> problems =
                new java.util.ArrayList<>(validator.validate(content));
        // Robert 30/12/2026 (V3): legacy shapes were validated raw, then
        // converted and stored unified without revalidation, so the
        // stored scopeDetail/text-flipped tree was never checked as
        // stored. Validate the converted document too and merge,
        // de-duplicated, so validate and deploy agree.
        if (content != null && content.isObject()) {
            JsonNode converted = converter.toUnified(content);
            if (!converted.equals(content)) {
                for (ValidationProblem problem : validator.validate(converted)) {
                    boolean duplicate = problems.stream().anyMatch(existing ->
                            existing.problemId().equals(problem.problemId())
                                    && existing.description()
                                            .equals(problem.description()));
                    if (!duplicate) {
                        problems.add(problem);
                    }
                }
            }
        }
        return List.copyOf(new java.util.LinkedHashSet<>(
                enrichProblems(content, problems)));
    }

    /** Gate B: element/field enrichment shared with the form validator. */
    private List<ValidationProblem> enrichProblems(
            JsonNode content, List<ValidationProblem> problems) {
        List<com.example.spike.form.api.ValidationProblem> formProblems =
                problems.stream().map(p ->
                        new com.example.spike.form.api.ValidationProblem(
                                p.problemId(), p.variable(), p.description(),
                                p.code(), p.path(), p.message(),
                                p.suggestion(), p.elementId(),
                                p.elementType(), p.field())).toList();
        return com.example.spike.form.application.ProblemEnrichment
                .enrich(content, formProblems).stream()
                .map(ValidationProblem::from).toList();
    }

    // ---- Gate B draft/publish helpers --------------------------------
    // Draft lives at version 0; published versions are >= 1 and rows
    // without a status field (pre-gate-B) are published. Runtime reads
    // (getRequired with no version) therefore never see a draft.

    private java.util.Optional<PageDefinitionEntity> publishedEntity(
            String tenant, String key) {
        return repository
                .findByTenantIdAndPageKeyOrderByVersionDesc(tenant, key)
                .stream().filter(e -> e.getVersion() > 0).findFirst();
    }

    private java.util.Optional<PageDefinitionEntity> draftEntity(
            String tenant, String key) {
        return repository.findByTenantIdAndPageKeyAndVersion(
                tenant, key, PageDefaults.DRAFT_VERSION);
    }

    private int publishedVersion(String tenant, String key) {
        return publishedEntity(tenant, key)
                .map(PageDefinitionEntity::getVersion).orElse(0);
    }

    private void deleteDraft(String tenant, String key) {
        draftEntity(tenant, key).ifPresent(entity -> {
            repository.delete(entity);
            repository.flush();
        });
    }

    static boolean draftRequested(JsonNode content) {
        return content != null && content.isObject()
                && PageDefaults.STATUS_DRAFT.equals(
                        content.path(PageFields.STATUS).asString(null));
    }

    private void requireKnownStatus(JsonNode content) {
        if (content == null || !content.isObject()) {
            return;
        }
        JsonNode status = content.get(PageFields.STATUS);
        if (status != null && !status.isNull()
                && !PageDefaults.STATUS_DRAFT.equals(status.asString(null))
                && !PageDefaults.STATUS_PUBLISHED.equals(
                        status.asString(null))) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Page status must be DRAFT or PUBLISHED",
                    List.of(ValidationProblem.of(
                            ProblemIds.INVALID_DEFINITION,
                            "status must be DRAFT or PUBLISHED")
                            .atPath(PageFields.STATUS)));
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    /** Response-only fields never persist into the stored document. */
    private void stripResponseFields(ObjectNode node) {
        node.remove(PageFields.EXPECTED_VERSION);
        node.remove(PageFields.VALIDATIONS);
        node.remove(PageFields.PUBLISHABLE);
        node.remove(PageFields.HAS_DRAFT);
    }

    private JsonNode enrichResponse(String tenant, JsonNode definition) {
        if (!(definition instanceof ObjectNode object)) {
            return definition;
        }
        ObjectNode copy = object.deepCopy();
        List<ValidationProblem> problems = validate(copy);
        copy.set(PageFields.VALIDATIONS,
                objectMapper.valueToTree(problems));
        copy.put(PageFields.PUBLISHABLE, problems.isEmpty());
        String key = text(copy, PageFields.KEY);
        copy.put(PageFields.HAS_DRAFT, key != null
                && draftEntity(tenant, key).isPresent());
        if (!copy.hasNonNull(PageFields.STATUS)) {
            copy.put(PageFields.STATUS, PageDefaults.STATUS_PUBLISHED);
        }
        return copy;
    }

    /** Gate B save entry: draft flag/status saves a draft, else deploy. */
    @Transactional
    public JsonNode save(String tenantId, JsonNode content, String actor,
                         boolean draft) {
        requireKnownStatus(content);
        if (draft || draftRequested(content)) {
            return saveDraft(tenantId, text(content, PageFields.KEY),
                    content, actor);
        }
        return deploy(tenantId, content, actor, true);
    }

    @Transactional
    public JsonNode saveForKey(String tenantId, String key, JsonNode content,
                               String actor, boolean draft) {
        requireKnownStatus(content);
        if (draft || draftRequested(content)) {
            return saveDraft(tenantId, key, content, actor);
        }
        return deployForKey(tenantId, key, content, actor, true);
    }

    /**
     * Saves the single draft slot for a key. Only structural minimums
     * block (non-object body, missing/mismatched key, explicit
     * expectedVersion conflict); element/config problems are returned
     * in {@code validations}; the published version is untouched.
     */
    @Transactional
    public JsonNode saveDraft(String tenantId, String key, JsonNode content,
                              String actor) {
        String tenant = effectiveTenant(tenantId);
        if (content == null || !content.isObject()) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Page definition is invalid",
                    List.of(ValidationProblem.of(
                            ProblemIds.INVALID_DEFINITION,
                            "Page definition content must be a JSON object")));
        }
        String bodyKey = text(content, PageFields.KEY);
        if (key == null || key.isBlank()) {
            key = bodyKey;
        }
        if (key == null || key.isBlank()) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Page definition is invalid",
                    List.of(ValidationProblem.of(ProblemIds.MISSING_KEY,
                            "Page definition key is required and must be"
                                    + " a non-blank string")
                            .atPath(PageFields.KEY)));
        }
        if (bodyKey != null && !key.equals(bodyKey)) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Page definition key does not match the path key",
                    List.of(ValidationProblem.of(ProblemIds.KEY_MISMATCH,
                            "Body key " + bodyKey
                                    + " does not match path key " + key)
                            .atPath(PageFields.KEY)));
        }
        int base = publishedVersion(tenant, key);
        Integer expected = expectedVersion(content);
        int draftBase = draftEntity(tenant, key)
                .map(e -> fromJson(e.getDefinitionJson())
                        .path(PageFields.VERSION).asInt(base))
                .orElse(base);
        if (expected != null && expected != base && expected != draftBase) {
            throw new PageException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Page " + key + " is at version " + base
                            + "; reload it and save again with"
                            + " expectedVersion=" + base);
        }
        ObjectNode clean = (ObjectNode) converter.toUnified(content)
                .deepCopy();
        stripResponseFields(clean);
        clean.put(PageFields.KEY, key);
        clean.put(PageFields.STATUS, PageDefaults.STATUS_DRAFT);
        clean.put(PageFields.VERSION, base);
        clean.put(PageFields.TENANT_ID, tenant);
        Instant now = Instant.now();
        clean.put(PageFields.DRAFT_SAVED_AT, now.toString());
        clean.put(PageFields.DEPLOYED_AT, now.toString());
        SeedDefinitionSync.markUserOwned(clean);
        deleteDraft(tenant, key);
        repository.save(new PageDefinitionEntity(tenant, key,
                PageDefaults.DRAFT_VERSION, toJson(clean), now));
        audit(tenant, actor, "page.draft.save", key, "baseVersion=" + base);
        if (designRegistry != null) {
            designRegistry.ensureModel(tenant, ModelRegistryPort.TYPE_PAGE,
                    key, displayName(clean), actor);
        }
        return enrichResponse(tenant, clean);
    }

    /**
     * Gate B publish: with a body, publishes that content (full
     * validation, legacy deploy rules); without a body, promotes the
     * saved draft. Blocked publishes keep draft and published intact.
     */
    @Transactional
    public JsonNode publish(String tenantId, String key, JsonNode content,
                            String actor) {
        String tenant = effectiveTenant(tenantId);
        requireKnownStatus(content);
        boolean hasBody = content != null && content.isObject()
                && !content.isEmpty();
        if (hasBody) {
            ObjectNode copy = ((ObjectNode) content).deepCopy();
            copy.remove(PageFields.STATUS);
            return deployForKey(tenant, key, copy, actor, true);
        }
        var draft = draftEntity(tenant, key);
        if (draft.isEmpty()) {
            var published = publishedEntity(tenant, key);
            if (published.isPresent()) {
                return enrichResponse(tenant, toView(published.get()));
            }
            throw notFound(tenant, key);
        }
        JsonNode draftContent = fromJson(draft.get().getDefinitionJson());
        int base = draftContent.path(PageFields.VERSION).asInt(0);
        int current = publishedVersion(tenant, key);
        if (base != current) {
            throw new PageException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Page " + key + " draft is based on version " + base
                            + " but version " + current
                            + " is published; reload it before publishing");
        }
        ObjectNode copy = ((ObjectNode) draftContent).deepCopy();
        copy.remove(PageFields.STATUS);
        copy.remove(PageFields.DRAFT_SAVED_AT);
        copy.remove(PageFields.VERSION);
        copy.put(PageFields.EXPECTED_VERSION, current);
        return deploy(tenant, copy, actor, true);
    }

    /** Designer read: draft when asked and present, else published. */
    public JsonNode getForDesigner(String tenantId, String key,
                                   Integer version, boolean draft) {
        String tenant = effectiveTenant(tenantId);
        JsonNode definition;
        if (draft && version == null) {
            var draftRow = draftEntity(tenant, key);
            definition = draftRow.isPresent() ? toView(draftRow.get())
                    : getRequired(tenant, key, null);
        } else {
            definition = getRequired(tenant, key, version);
        }
        return enrichResponse(tenant, definition);
    }

    /** Draft if present else published; 404 when neither exists. */
    public JsonNode getDraftOrPublished(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        var draftRow = draftEntity(tenant, key);
        if (draftRow.isPresent()) {
            return toView(draftRow.get());
        }
        return getRequired(tenant, key, null);
    }

    @Transactional
    public JsonNode deploy(String tenantId, JsonNode content) {
        return deploy(tenantId, content, null, true);
    }

    @Transactional
    public JsonNode deploy(String tenantId, JsonNode content, String actor) {
        return deploy(tenantId, content, actor, true);
    }

    /**
     * Same no-silent-overwrite contract as forms (finding
     * form-page-qa-adversarial-1): API saves need {@code expectedVersion}
     * (or the echoed body {@code version}) matching the current version;
     * creating requires 0/absent. Internal package publish opts out.
     */
    @Transactional
    JsonNode deploy(String tenantId, JsonNode content, String actor,
                    boolean requireExpectedVersion) {
        if (requireExpectedVersion && draftRequested(content)) {
            return saveDraft(tenantId, text(content, PageFields.KEY),
                    content, actor);
        }
        List<ValidationProblem> problems = validate(content);
        if (!problems.isEmpty()) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Page definition is invalid", problems);
        }
        String tenant = effectiveTenant(tenantId);
        String key = content.get(PageFields.KEY).asString();
        Integer expected = expectedVersion(content);
        content = converter.toUnified(content);
        int currentVersion = publishedVersion(tenant, key);
        if (requireExpectedVersion
                && (expected == null ? currentVersion != 0
                        : expected != currentVersion)) {
            throw new PageException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Page " + key + " is at version " + currentVersion
                            + "; reload it and save again with"
                            + " expectedVersion=" + currentVersion);
        }
        ObjectNode clean = ((ObjectNode) content).deepCopy();
        stripResponseFields(clean);
        clean.remove(PageFields.DRAFT_SAVED_AT);
        JsonNode stored = store(tenant, key, currentVersion + 1, clean, false);
        deleteDraft(tenant, key);
        audit(tenant, actor, "page.deploy", key,
                "version=" + (currentVersion + 1));
        // Definition deployed qua API không được mồ côi khỏi Design:
        // đăng ký vào app mặc định để deep-link #/design/page/<key>
        // mở đúng editor (finding form-page-qa-ui-5).
        if (designRegistry != null) {
            designRegistry.ensureModel(tenant, ModelRegistryPort.TYPE_PAGE, key,
                    displayName(content), actor);
        }
        return enrichResponse(tenant, stored);
    }

    private Integer expectedVersion(JsonNode content) {
        JsonNode expected = content.get(PageFields.EXPECTED_VERSION);
        if (expected == null || expected.isNull()) {
            expected = content.get(PageFields.VERSION);
        }
        return expected != null && expected.isIntegralNumber()
                ? expected.asInt() : null;
    }

    private String displayName(JsonNode content) {
        JsonNode name = content.get(PageFields.NAME);
        if (name != null && name.isString() && !name.asString().isBlank()) {
            return name.asString();
        }
        if (name != null && name.isObject()) {
            for (String locale : java.util.List.of("vi", "en")) {
                JsonNode text = name.get(locale);
                if (text != null && text.isString()
                        && !text.asString().isBlank()) {
                    return text.asString();
                }
            }
        }
        return content.get(PageFields.KEY).asString();
    }

    private void audit(String tenant, String actor, String action,
                       String key, String detail) {
        if (unifiedAudit != null) {
            unifiedAudit.record(AuditTrail.AuditEvent.user(
                    tenant, AuditDefaults.CONFIG, action, actor,
                    "page", key, AuditDefaults.SUCCESS, detail));
        }
    }

    /**
     * PUT semantics: deploy a new version under the path key. A missing key in
     * the body is filled from the path; a different key is rejected.
     */
    @Transactional
    public JsonNode deployForKey(String tenantId, String key, JsonNode content) {
        return deployForKey(tenantId, key, content, null, true);
    }

    @Transactional
    public JsonNode deployForKey(String tenantId, String key, JsonNode content,
                                 String actor) {
        return deployForKey(tenantId, key, content, actor, true);
    }

    /** App-package publish: explicit overwrite, no expectedVersion needed. */
    @Transactional
    public JsonNode deployForKeyInternal(String tenantId, String key,
                                         JsonNode content, String actor) {
        return deployForKey(tenantId, key, content, actor, false);
    }

    @Override
    public java.util.List<DefinitionRow> rows(String tenantId) {
        return repository
                .findByTenantIdOrderByPageKeyAscVersionDesc(tenantId)
                .stream().filter(row -> row.getVersion() > 0)
                .map(row -> new DefinitionRow(row.getPageKey(),
                        row.getVersion(), row.getDefinitionJson()))
                .toList();
    }

    private JsonNode deployForKey(String tenantId, String key, JsonNode content,
                                  String actor, boolean requireExpectedVersion) {
        if (content != null && content.isObject()) {
            JsonNode bodyKey = content.get(PageFields.KEY);
            if (bodyKey == null || bodyKey.isNull()) {
                ObjectNode copy = ((ObjectNode) content).deepCopy();
                copy.put(PageFields.KEY, key);
                return deploy(tenantId, copy, actor, requireExpectedVersion);
            }
            if (bodyKey.isString() && !key.equals(bodyKey.asString())) {
                throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                        "Page definition key does not match the path key",
                        List.of(ValidationProblem.of(ProblemIds.KEY_MISMATCH,
                                "Body key " + bodyKey.asString() + " does not match path key " + key)));
            }
        }
        return deploy(tenantId, content, actor, requireExpectedVersion);
    }

    @Override
    public boolean exists(String tenantId, String key) {
        // Runtime mounting: a draft-only page does not exist yet.
        return publishedEntity(effectiveTenant(tenantId), key).isPresent();
    }

    @Override
    public JsonNode getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        // No version = latest published (runtime); version 0 = draft.
        var entity = version != null
                ? repository.findByTenantIdAndPageKeyAndVersion(tenant, key, version)
                : publishedEntity(tenant, key);
        return entity.map(this::toView)
                .orElseThrow(() -> notFound(tenant, key));
    }

    public List<JsonNode> list(String tenantId) {
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        Map<String, Boolean> drafts = new LinkedHashMap<>();
        // Published latest per key; draft-only keys still listed (DRAFT).
        repository.findByTenantIdOrderByPageKeyAscVersionDesc(effectiveTenant(tenantId))
                .forEach(e -> {
                    if (e.getVersion() == PageDefaults.DRAFT_VERSION) {
                        drafts.put(e.getPageKey(), true);
                        latest.putIfAbsent(e.getPageKey(), toView(e));
                    } else if (!latest.containsKey(e.getPageKey())
                            || PageDefaults.STATUS_DRAFT.equals(latest
                                    .get(e.getPageKey())
                                    .path(PageFields.STATUS)
                                    .asString(null))) {
                        latest.put(e.getPageKey(), toView(e));
                    }
                });
        latest.values().forEach(node -> {
            if (node instanceof ObjectNode object) {
                object.put(PageFields.HAS_DRAFT, drafts.containsKey(
                        text(object, PageFields.KEY)));
            }
        });
        return List.copyOf(latest.values());
    }

    /**
     * Light list projection for GET /api/pages (GF-3): latest version
     * per key as {key, name, version, tenantId, deployedAt} only, so a
     * large tenant never ships every page's full components to a
     * picker. The full definition stays on GET /api/pages/{key}.
     */
    public List<JsonNode> listSummaries(String tenantId) {
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        Map<String, Boolean> drafts = new LinkedHashMap<>();
        repository.findByTenantIdOrderByPageKeyAscVersionDesc(effectiveTenant(tenantId))
                .forEach(e -> {
                    if (e.getVersion() == PageDefaults.DRAFT_VERSION) {
                        drafts.put(e.getPageKey(), true);
                        latest.putIfAbsent(e.getPageKey(), toSummary(e));
                    } else if (!latest.containsKey(e.getPageKey())
                            || PageDefaults.STATUS_DRAFT.equals(latest
                                    .get(e.getPageKey())
                                    .path(PageFields.STATUS)
                                    .asString(null))) {
                        latest.put(e.getPageKey(), toSummary(e));
                    }
                });
        latest.values().forEach(node -> {
            if (node instanceof ObjectNode object) {
                object.put(PageFields.HAS_DRAFT, drafts.containsKey(
                        text(object, PageFields.KEY)));
            }
        });
        return List.copyOf(latest.values());
    }

    private JsonNode toSummary(PageDefinitionEntity entity) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put(PageFields.KEY, entity.getPageKey());
        JsonNode definition = fromJson(entity.getDefinitionJson());
        JsonNode name = definition.get(PageFields.NAME);
        if (name != null && !name.isNull()) {
            summary.set(PageFields.NAME, name);
        }
        JsonNode allowedGroups = definition.get(PageFields.ALLOWED_GROUPS);
        if (allowedGroups != null && !allowedGroups.isNull()) {
            summary.set(PageFields.ALLOWED_GROUPS, allowedGroups);
        }
        summary.put(PageFields.VERSION,
                entity.getVersion() == PageDefaults.DRAFT_VERSION
                        ? definition.path(PageFields.VERSION).asInt(0)
                        : entity.getVersion());
        summary.put(PageFields.STATUS,
                entity.getVersion() == PageDefaults.DRAFT_VERSION
                        ? PageDefaults.STATUS_DRAFT
                        : PageDefaults.STATUS_PUBLISHED);
        summary.put(PageFields.TENANT_ID, entity.getTenantId());
        summary.put(PageFields.DEPLOYED_AT,
                entity.getDeployedAt().toString());
        return summary;
    }

    public List<JsonNode> versions(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        List<JsonNode> versions = repository
                .findByTenantIdAndPageKeyOrderByVersionDesc(tenant, key).stream()
                .filter(e -> e.getVersion() > 0)
                .map(this::toView)
                .toList();
        if (versions.isEmpty()) {
            throw notFound(tenant, key);
        }
        return versions;
    }

    @Transactional
    public void delete(String tenantId, String key) {
        delete(tenantId, key, null);
    }

    @Transactional
    public void delete(String tenantId, String key, String actor) {
        String tenant = effectiveTenant(tenantId);
        var existing = repository
                .findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenant, key);
        if (existing.isEmpty()) {
            throw notFound(tenant, key);
        }
        repository.deleteByTenantIdAndPageKey(tenant, key);
        if (designRegistry != null) {
            designRegistry.removeModel(tenant, ModelRegistryPort.TYPE_PAGE, key);
        }
        audit(tenant, actor, "page.delete", key,
                "version=" + existing.get().getVersion());
    }

    private JsonNode store(String tenant, String key, int version, JsonNode content,
                           boolean seed) {
        Instant deployedAt = Instant.now();
        ObjectNode stored = ((ObjectNode) content).deepCopy();
        if (seed) {
            SeedDefinitionSync.stampSeed(stored);
        } else {
            SeedDefinitionSync.markUserOwned(stored);
        }
        stripResponseFields(stored);
        stored.remove(PageFields.DRAFT_SAVED_AT);
        stored.put(PageFields.STATUS, PageDefaults.STATUS_PUBLISHED);
        stored.put(PageFields.VERSION, version);
        stored.put(PageFields.TENANT_ID, tenant);
        stored.put(PageFields.DEPLOYED_AT, deployedAt.toString());
        repository.save(new PageDefinitionEntity(tenant, key, version, toJson(stored), deployedAt));
        return stored;
    }

    private JsonNode toView(PageDefinitionEntity entity) {
        // Legacy stored versions read back as the unified schema.
        JsonNode node = converter.toUnified(fromJson(entity.getDefinitionJson()));
        if (node instanceof ObjectNode object) {
            boolean draft = entity.getVersion()
                    == PageDefaults.DRAFT_VERSION;
            if (!draft) {
                object.put(PageFields.VERSION, entity.getVersion());
            }
            object.put(PageFields.STATUS, draft
                    ? PageDefaults.STATUS_DRAFT
                    : PageDefaults.STATUS_PUBLISHED);
            object.put(PageFields.TENANT_ID, entity.getTenantId());
            object.put(PageFields.DEPLOYED_AT, entity.getDeployedAt().toString());
        }
        return node;
    }

    private PageException notFound(String tenant, String key) {
        return new PageException(ErrorCodes.DEFINITION_NOT_FOUND, 404, ProblemIds.PAGE_NOT_FOUND,
                "Page definition " + key + " not found in tenant " + tenant);
    }

    private JsonNode fromJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored page definition cannot be parsed: " + e.getMessage());
        }
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Page definition cannot be serialized: " + e.getMessage());
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? PageDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSample() {
        seedSync(PageDefaults.SEED_PAGE_KEY, sampleJson());
        seedSync("operationsDashboard", dashboardJson());
        seedSync("loanCasePage", casePageJson());
        seedSync("validationEventDemoPage", validationEventDemoJson());
    }

    /**
     * Inserts the seed, or stores it as a new version when the stored row
     * is an older seed (or a pre-hash legacy seed), so seed changes reach
     * existing databases. A user-saved definition is never overwritten;
     * see {@link SeedDefinitionSync} for the decision and its tradeoff.
     */
    private void seedSync(String key, String json) {
        JsonNode seed = converter.toUnified(fromJson(json));
        var existing = publishedEntity(PageDefaults.DEFAULT_TENANT, key);
        SeedDefinitionSync.Decision decision;
        try {
            JsonNode existingContent = existing
                    .map(e -> converter.toUnified(fromJson(e.getDefinitionJson())))
                    .orElse(null);
            decision = SeedDefinitionSync.decide(existingContent, seed);
        } catch (RuntimeException e) {
            // Corrupt stored seed row: self-heal with the current seed
            // (new version) instead of failing startup.
            decision = existing.isPresent()
                    ? SeedDefinitionSync.Decision.UPDATE
                    : SeedDefinitionSync.Decision.INSERT;
        }
        switch (decision) {
            case INSERT -> store(PageDefaults.DEFAULT_TENANT, key, 1, seed, true);
            case UPDATE -> store(PageDefaults.DEFAULT_TENANT, key,
                    existing.orElseThrow().getVersion() + 1, seed, true);
            case SKIP -> { }
        }
    }

    private String dashboardJson() {
        // Unified Page/Form seed: filter inputs write $temp, tabs, a
        // datatable bound to the filter, KPI/chart server aggregate, a
        // create-instance button and a repeat subform.
        return """
                {"key":"operationsDashboard","modelType":"page","schemaVersion":2,
                 "name":{"vi":"Bảng điều khiển vận hành","en":"Operations dashboard"},
                 "favorite":true,"outcomes":[],
                 "components":[
                   {"id":"title","type":"heading","span":12,
                    "label":{"vi":"Vận hành khoản vay",
                             "en":"Loan operations"}},
                   {"id":"filterType","type":"radio","span":6,"variable":"slaType",
                    "label":{"vi":"Loại SLA","en":"SLA type"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Tất cả","en":"All"},"value":""},
                      {"label":{"vi":"Hoàn thành","en":"Completion"},
                       "value":"completion"},
                      {"label":{"vi":"Phản hồi","en":"Response"},
                       "value":"response"}]}},
                   {"id":"filterKeyword","type":"text","span":6,"variable":"keyword",
                    "label":{"vi":"Tìm kiếm","en":"Search"}},
                   {"id":"kpiTasks","type":"kpi","span":4,
                    "label":{"vi":"Task đang mở","en":"Open tasks"},
                    "aggregate":"count","pageDatasource":{"type":"tasks"},
                    "pollingSeconds":30},
                   {"id":"kpiCases","type":"kpi","span":4,
                    "label":{"vi":"Case đang chạy","en":"Running cases"},
                    "aggregate":"count","pageDatasource":{"type":"cases"}},
                   {"id":"kpiSla","type":"kpi","span":4,
                    "label":{"vi":"Định nghĩa SLA","en":"SLA definitions"},
                    "aggregate":"count","pageDatasource":{"type":"slaDefinitions"},
                    "parameters":{"slaType":"{{$temp.slaType}}"}},
                   {"id":"chartCases","type":"chart","span":6,"chartType":"bar",
                    "label":{"vi":"Case theo định nghĩa","en":"Cases by definition"},
                    "labelField":"definitionKey",
                    "pageDatasource":{"type":"cases"}},
                   {"id":"chartTasks","type":"chart","span":6,"chartType":"line",
                    "label":{"vi":"Task theo ngày tạo","en":"Tasks by creation day"},
                    "labelField":"createDay",
                    "pageDatasource":{"type":"tasks"}},
                   {"id":"createCase","type":"createInstanceButton","span":6,"variant":"primary",
                    "label":{"vi":"Tạo case khoản vay","en":"Create loan case"},
                    "instanceKind":"case","definitionKey":"loanCaseSample"},
                   {"id":"notes","type":"subform","span":6,"variable":"notes",
                    "repeat":true,
                    "label":{"vi":"Ghi chú nhanh","en":"Quick notes"},
                    "components":[
                      {"id":"noteText","type":"text","span":12,"variable":"note",
                       "label":{"vi":"Ghi chú","en":"Note"}}]},
                   {"id":"mainTabs","type":"tabs","span":12,
                    "label":{"vi":"Dữ liệu","en":"Data"},
                    "tabs":[
                      {"label":{"vi":"SLA","en":"SLA"},"components":[
                        {"id":"chartSla","type":"chart","span":6,"chartType":"bar",
                         "label":{"vi":"SLA theo loại","en":"SLA by type"},
                         "labelField":"slaType","valueField":"version",
                         "pageDatasource":{"type":"slaDefinitions"}},
                        {"id":"slaTable","type":"datatable","span":12,"exportCsv":true,
                         "label":{"vi":"Định nghĩa SLA","en":"SLA definitions"},
                         "pageDatasource":{"type":"slaDefinitions"},
                         "parameters":{"slaType":"{{$temp.slaType}}"},
                         "groupBy":"slaType","selectable":"multiple",
                         "selectionVariable":"selectedSla","showTotal":true,
                         "showRefresh":true,"pageSize":5,
                         "pageSizeOptions":[5,10,20],
                         "noDataMessage":{"vi":"Chưa có định nghĩa SLA",
                                          "en":"No SLA definitions"},
                         "expandableFields":["key","businessCalendarType",
                           "timezone","completionDueDateValue",
                           "completionDueDateTimeUnit"],
                         "conditionalRules":[
                           {"field":"slaType","operator":"eq",
                            "value":"completion","background":"#f6ffed"}],
                         "columns":[
                           {"name":"name","label":{"vi":"Tên","en":"Name"},
                            "filterable":true},
                           {"name":"slaType","label":{"vi":"Loại SLA","en":"SLA type"},
                            "cellType":"badge","filterable":true,
                            "valueLabels":{
                              "completion":{"vi":"Hoàn thành","en":"Completion"},
                              "response":{"vi":"Phản hồi","en":"Response"}},
                            "badgeColors":{"completion":"green","response":"gold"}},
                           {"name":"version","label":{"vi":"Phiên bản","en":"Version"},
                            "cellType":"number","align":"right","width":110},
                           {"name":"timezone","label":{"vi":"Múi giờ","en":"Timezone"},
                            "hidden":true},
                           {"name":"businessCalendarType",
                            "label":{"vi":"Lịch","en":"Calendar"},"hidden":true}]}]},
                      {"label":{"vi":"Task","en":"Tasks"},"components":[
                        {"id":"taskTable","type":"datatable","span":12,
                         "label":{"vi":"Task","en":"Tasks"},
                         "pageDatasource":{"type":"tasks"},
                         "rowClickScopeType":"task","rowClickIdField":"id",
                         "columns":[
                           {"name":"name","label":{"vi":"Task","en":"Task"}},
                           {"name":"assignee","label":{"vi":"Người xử lý","en":"Assignee"}}]}]}]}]}
                """;
    }


    /**
     * Validation/event demo page: regex + email + min/max rules with
     * custom messages, a server-recomputed total, onChange assign+reload,
     * and a confirm + permissionGroups + responseMapping button whose
     * actions[] creates a loan case. Seed-synced on existing databases
     * too (see seedSync); the Workspace App mount only lands on a fresh
     * config.
     */
    private String validationEventDemoJson() {
        return """
                {"key":"validationEventDemoPage","modelType":"page","schemaVersion":2,
                 "name":{"vi":"Kiểm tra & sự kiện","en":"Validation & event demo"},
                 "favorite":false,"outcomes":[],
                 "components":[
                   {"id":"title","type":"heading","span":12,
                    "label":{"vi":"Tạo khoản vay","en":"Create a loan"}},
                   {"id":"loanCode","type":"text","span":6,"variable":"loanCode",
                    "required":true,
                    "label":{"vi":"Mã khoản vay","en":"Loan code"},
                    "placeholder":"LN-1234",
                    "validations":[
                      {"type":"pattern","pattern":"^LN-[0-9]{4}$",
                       "message":{"vi":"Mã khoản vay phải có dạng LN-1234",
                                  "en":"Loan code must look like LN-1234"}}],
                    "onChange":[
                      {"kind":"assign","targetVariable":"$temp.loanCodeLabel",
                       "expression":"'Mã: ' + loanCode"},
                      {"kind":"reload","targetComponentId":"loanTable"}]},
                   {"id":"email","type":"text","span":6,"variable":"applicantEmail",
                    "label":{"vi":"Email người vay","en":"Applicant email"},
                    "validations":[
                      {"type":"email",
                       "message":{"vi":"Email không hợp lệ","en":"Invalid email"}}]},
                   {"id":"principal","type":"number","span":4,"variable":"principal",
                    "required":true,"defaultValue":10000000,
                    "label":{"vi":"Số tiền vay","en":"Principal"},
                    "validations":[
                      {"type":"min","value":1000000,
                       "message":{"vi":"Vay tối thiểu 1.000.000",
                                  "en":"Minimum principal is 1,000,000"}},
                      {"type":"max","value":500000000}]},
                   {"id":"fee","type":"number","span":4,"variable":"fee",
                    "defaultValue":"{{round(principal * 0.01)}}",
                    "label":{"vi":"Phí hồ sơ","en":"Processing fee"},
                    "validations":[
                      {"type":"min","value":0,
                       "message":{"vi":"Phí hồ sơ không được âm",
                                  "en":"Processing fee must not be negative"}}]},
                   {"id":"total","type":"number","span":4,"variable":"totalAmount",
                    "computed":"principal + fee",
                    "label":{"vi":"Tổng phải trả","en":"Total payable"}},
                   {"id":"term","type":"number","span":6,"variable":"termMonths",
                    "defaultValue":12,
                    "label":{"vi":"Kỳ hạn (tháng)","en":"Term (months)"},
                    "validations":[
                      {"type":"min","value":3},{"type":"max","value":60},
                      {"type":"custom","condition":"value % 3 == 0",
                       "message":{"vi":"Kỳ hạn phải là bội số của 3 tháng",
                                  "en":"Term must be a multiple of 3 months"}}],
                    "onChange":[
                      {"kind":"assign","targetVariable":"$temp.termLabel",
                       "expression":"termMonths >= 12 ? 'Dài hạn' : 'Ngắn hạn'"}]},
                   {"id":"createLoan","type":"button","span":6,"variant":"primary",
                    "label":{"vi":"Tạo case khoản vay","en":"Create loan case"},
                    "confirm":{"title":{"vi":"Xác nhận tạo case","en":"Create case?"},
                               "message":{"vi":"Tạo case cho mã {{loanCode}}?",
                                          "en":"Create a case for {{loanCode}}?"}},
                    "permissionGroups":["approvers"],
                    "responseMapping":{"createdCaseId":"id"},
                    "actions":[
                      {"kind":"createInstance","instanceKind":"case",
                       "definitionKey":"loanCaseSample",
                       "responseMapping":{"createdCaseId":"id"},
                       "navigationUrl":"#/loan/validation-event"}]},
                   {"id":"loanCodeLabel","type":"textDisplay","span":4,
                    "variable":"loanCodeLabel",
                    "label":{"vi":"Mã đã nhập","en":"Entered code"}},
                   {"id":"termLabel","type":"textDisplay","span":4,
                    "variable":"termLabel",
                    "label":{"vi":"Loại kỳ hạn","en":"Term type"}},
                   {"id":"createdCase","type":"textDisplay","span":4,
                    "variable":"createdCaseId",
                    "label":{"vi":"Case đã tạo","en":"Created case"}},
                   {"id":"loanTable","type":"datatable","span":12,
                    "label":{"vi":"Case khoản vay","en":"Loan cases"},
                    "pageDatasource":{"type":"cases"},
                    "rowClickScopeType":"case","rowClickIdField":"id",
                    "columns":[
                      {"name":"id","label":"ID"},
                      {"name":"name","label":{"vi":"Tên","en":"Name"}}]}]}
                """;
    }

    private String casePageJson() {
        return """
                {"key":"loanCasePage",
                 "name":{"vi":"Trang case khoản vay","en":"Loan case page"},
                 "scopeType":"case","scopeFormKey":"loanCaseOverview",
                 "components":[
                   {"id":"title","type":"heading","span":12,
                    "label":{"vi":"Chi tiết case","en":"Case detail"}},
                   {"id":"detail","type":"detail","span":8,
                    "label":{"vi":"Biến của case","en":"Case variables"}},
                   {"id":"caseTasks","type":"list","span":4,
                    "label":{"vi":"Task của case","en":"Case tasks"},
                    "datasource":{"type":"tasks"},
                    "columns":[{"field":"name","label":{"vi":"Task","en":"Task"}},
                               {"field":"assignee","label":{"vi":"Người xử lý","en":"Assignee"}}]}]}
                """;
    }

    private String sampleJson() {
        return """
                {"key":"slaDefinitionsPage","name":"SLA definitions",
                 "description":"Datatable over the tenant SLA definitions",
                 "components":[
                   {"id":"title","type":"heading","label":"SLA definitions"},
                   {"id":"slaTable","type":"datatable","label":"SLA definitions",
                    "datasource":{"type":"slaDefinitions"},
                    "columns":[
                      {"field":"key","label":"Key"},
                      {"field":"name","label":"Name"},
                      {"field":"version","label":"Version"},
                      {"field":"slaType","label":"Type"},
                      {"field":"businessCalendarType","label":"Calendar"},
                      {"field":"completionDueDateValue","label":"Completion due"},
                      {"field":"completionDueDateTimeUnit","label":"Unit"}]}]}
                """;
    }
}
