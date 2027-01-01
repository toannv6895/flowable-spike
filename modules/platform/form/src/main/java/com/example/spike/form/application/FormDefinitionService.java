package com.example.spike.form.application;

import com.example.spike.form.api.ProblemEnrichment;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.form.api.FormDefinitions;
import com.example.spike.form.api.ModelRegistryPort;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.form.api.SeedDefinitionSync;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;

/**
 * Versioned form definition management. The stored document is the submitted
 * content (unknown fields preserved for the future form engine) enriched with
 * version, tenantId and deployedAt. Every deploy creates a new version under
 * the caller's tenant; other tenants cannot see it (404).
 *
 * <p>The {@code loanApplication} sample seed materialises lazily per
 * tenant on first access (list, or a read of the seed key itself),
 * like every other module's {@code ensureSeed(tenant)}: the seed
 * loanCase/action reference that key, so seeding it only in the
 * default tenant left a fresh tenant's loanCase validate/deploy
 * blocked 422 on a dangling form reference (EXP-W5-5 residual).
 * Seeding is insert-only: an existing version (seed or user edit) is
 * never overwritten, and a custom key in another tenant still reads
 * as 404. The process/case overview seeds keep their startup +
 * Sample*Service copy behaviour.
 */
@Service
public class FormDefinitionService implements FormDefinitions {

    /** Serialises first-access seeding per tenant in this JVM (the
     *  same JVM-local limitation TenantDeployLock documents); without
     *  it two concurrent first accesses race the unique
     *  (tenant,key,version) constraint and one fails. */
    private static final ConcurrentHashMap<String, Object> SEED_LOCKS =
            new ConcurrentHashMap<>();

    private final FormDefinitionRepository repository;
    private final FormDefinitionValidator validator;
    private final AuditTrail unifiedAudit;
    private final ModelRegistryPort designRegistry;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Self proxy so seeding runs in its own write transaction even
     *  when the caller is a read-only read; null in hand-built tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ObjectProvider<FormDefinitionService> selfProvider;

    /** Submission validator for the test-set contract (step 6b B4);
     *  optional so hand-built services keep constructing. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ObjectProvider<FormSubmissionValidator>
            submissionValidatorProvider;

    public FormDefinitionService(FormDefinitionRepository repository,
                                 FormDefinitionValidator validator) {
        this(repository, validator, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public FormDefinitionService(FormDefinitionRepository repository,
                                 FormDefinitionValidator validator,
                                 AuditTrail unifiedAudit,
                                 ModelRegistryPort designRegistry) {
        this.repository = repository;
        this.validator = validator;
        this.unifiedAudit = unifiedAudit;
        this.designRegistry = designRegistry;
        seedSamples();
    }

    /**
     * Materialises the loanApplication seed in {@code tenantId} when
     * absent. Fast path is one existence read; the insert runs under
     * a per-tenant lock in a REQUIRES_NEW transaction so a read-only
     * caller still gets a committed seed it can then read, and
     * concurrent first accesses cannot race the version constraint.
     */
    public void ensureSeed(String tenantId) {
        if (repository == null) {
            return;
        }
        String tenant = effectiveTenant(tenantId);
        if (seedPresent(tenant)) {
            return;
        }
        synchronized (SEED_LOCKS.computeIfAbsent(tenant,
                ignored -> new Object())) {
            FormDefinitionService self = selfProvider == null
                    ? null : selfProvider.getIfAvailable();
            if (self != null && self != this) {
                self.seedTx(tenant);
            } else {
                seedTx(tenant);
            }
        }
    }

    /** Insert-only seed write; existing versions are left untouched. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void seedTx(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        if (seedPresent(tenant)) {
            return;
        }
        store(tenant, FormDefaults.SEED_FORM_KEY, 1,
                fromJson(SEED_FORM_JSON), true);
    }

    private boolean seedPresent(String tenant) {
        return publishedEntity(tenant, FormDefaults.SEED_FORM_KEY)
                .isPresent();
    }

    // ---- Gate B draft/publish helpers --------------------------------
    // Draft lives at version 0; published versions are >= 1 and rows
    // without a status field (pre-gate-B) are published. Runtime reads
    // (getRequired with no version) therefore never see a draft.

    private java.util.Optional<FormDefinitionEntity> publishedEntity(
            String tenant, String key) {
        return repository
                .findByTenantIdAndFormKeyOrderByVersionDesc(tenant, key)
                .stream().filter(e -> e.getVersion() > 0).findFirst();
    }

    private java.util.Optional<FormDefinitionEntity> draftEntity(
            String tenant, String key) {
        return repository.findByTenantIdAndFormKeyAndVersion(
                tenant, key, FormDefaults.DRAFT_VERSION);
    }

    private int publishedVersion(String tenant, String key) {
        return publishedEntity(tenant, key)
                .map(FormDefinitionEntity::getVersion).orElse(0);
    }

    private void deleteDraft(String tenant, String key) {
        draftEntity(tenant, key).ifPresent(entity -> {
            repository.delete(entity);
            repository.flush();
        });
    }

    static boolean draftRequested(JsonNode content) {
        return content != null && content.isObject()
                && FormDefaults.STATUS_DRAFT.equals(
                        content.path(FormFields.STATUS).asString(null));
    }

    private void requireKnownStatus(JsonNode content) {
        if (content == null || !content.isObject()) {
            return;
        }
        JsonNode status = content.get(FormFields.STATUS);
        if (status != null && !status.isNull()
                && !FormDefaults.STATUS_DRAFT.equals(status.asString(null))
                && !FormDefaults.STATUS_PUBLISHED.equals(
                        status.asString(null))) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Form status must be DRAFT or PUBLISHED",
                    List.of(ValidationProblem.of(
                            ProblemIds.INVALID_DEFINITION,
                            "status must be DRAFT or PUBLISHED")
                            .atPath(FormFields.STATUS)));
        }
    }

    /** Response-only fields never persist into the stored document. */
    private void stripResponseFields(ObjectNode node) {
        node.remove(FormFields.EXPECTED_VERSION);
        node.remove(FormFields.VALIDATIONS);
        node.remove(FormFields.PUBLISHABLE);
        node.remove(FormFields.HAS_DRAFT);
    }

    private JsonNode enrichResponse(String tenant, JsonNode definition) {
        if (!(definition instanceof ObjectNode object)) {
            return definition;
        }
        ObjectNode copy = object.deepCopy();
        List<ValidationProblem> problems = validate(tenant, copy);
        copy.set(FormFields.VALIDATIONS,
                objectMapper.valueToTree(problems));
        copy.put(FormFields.PUBLISHABLE, problems.isEmpty());
        String key = text(copy, FormFields.KEY);
        copy.put(FormFields.HAS_DRAFT, key != null
                && draftEntity(tenant, key).isPresent());
        if (!copy.hasNonNull(FormFields.STATUS)) {
            copy.put(FormFields.STATUS, FormDefaults.STATUS_PUBLISHED);
        }
        return copy;
    }

    /**
     * Gate B save entry: {@code draft=true} or body {@code status:DRAFT}
     * saves a draft (unconfigured elements allowed); anything else is
     * the legacy deploy/publish with full validation.
     */
    @Transactional
    public JsonNode save(String tenantId, JsonNode content, String actor,
                         boolean draft) {
        requireKnownStatus(content);
        if (draft || draftRequested(content)) {
            String key = content == null ? null
                    : text(content, FormFields.KEY);
            return saveDraft(tenantId, key, content, actor);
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
     * expectedVersion conflict); element/config validation problems
     * are returned in {@code validations} instead of blocking, and
     * the published version (if any) is untouched.
     */
    @Transactional
    public JsonNode saveDraft(String tenantId, String key, JsonNode content,
                              String actor) {
        String tenant = effectiveTenant(tenantId);
        if (content == null || !content.isObject()) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Form definition is invalid",
                    List.of(ValidationProblem.of(
                            ProblemIds.INVALID_DEFINITION,
                            "Form definition content must be a JSON object")));
        }
        String bodyKey = text(content, FormFields.KEY);
        if (key == null || key.isBlank()) {
            key = bodyKey;
        }
        if (key == null || key.isBlank()) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Form definition is invalid",
                    List.of(ValidationProblem.of(ProblemIds.MISSING_KEY,
                            "Form definition key is required and must be"
                                    + " a non-blank string")
                            .atPath(FormFields.KEY)));
        }
        if (bodyKey != null && !key.equals(bodyKey)) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Form definition key does not match the path key",
                    List.of(ValidationProblem.of(ProblemIds.KEY_MISMATCH,
                            "Body key " + bodyKey
                                    + " does not match path key " + key)
                            .atPath(FormFields.KEY)));
        }
        int base = publishedVersion(tenant, key);
        Integer expected = expectedVersion(content);
        int draftBase = draftEntity(tenant, key)
                .map(e -> fromJson(e.getDefinitionJson())
                        .path(FormFields.VERSION).asInt(base))
                .orElse(base);
        if (expected != null && expected != base && expected != draftBase) {
            throw new FormException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Form " + key + " is at version " + base
                            + "; reload it and save again with"
                            + " expectedVersion=" + base);
        }
        ObjectNode clean = ((ObjectNode) content).deepCopy();
        stripResponseFields(clean);
        clean.put(FormFields.KEY, key);
        clean.put(FormFields.STATUS, FormDefaults.STATUS_DRAFT);
        clean.put(FormFields.VERSION, base);
        clean.put(FormFields.TENANT_ID, tenant);
        Instant now = Instant.now();
        clean.put(FormFields.DRAFT_SAVED_AT, now.toString());
        clean.put(FormFields.DEPLOYED_AT, now.toString());
        if (!clean.hasNonNull(FormFields.OUTCOMES)) {
            clean.set(FormFields.OUTCOMES, objectMapper.createArrayNode());
        }
        SeedDefinitionSync.markUserOwned(clean);
        deleteDraft(tenant, key);
        repository.save(new FormDefinitionEntity(tenant, key,
                FormDefaults.DRAFT_VERSION, toJson(clean), now));
        audit(tenant, actor, "form.draft.save", key, "baseVersion=" + base);
        if (designRegistry != null) {
            designRegistry.ensureModel(tenant, ModelRegistryPort.TYPE_FORM,
                    key, displayName(clean), actor);
        }
        return enrichResponse(tenant, clean);
    }

    /**
     * Gate B publish: with a body, publishes that content (full
     * validation, legacy deploy rules); without a body, promotes the
     * saved draft. Blocked publishes keep draft and published intact
     * and return structured problems naming element/field.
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
            copy.remove(FormFields.STATUS);
            return deployForKey(tenant, key, copy, actor, true);
        }
        var draft = draftEntity(tenant, key);
        if (draft.isEmpty()) {
            var published = publishedEntity(tenant, key);
            if (published.isPresent()) {
                return enrichResponse(tenant, toView(published.get()));
            }
            ensureSeedIfRequested(tenant, key);
            published = publishedEntity(tenant, key);
            if (published.isPresent()) {
                return enrichResponse(tenant, toView(published.get()));
            }
            throw notFound(tenant, key);
        }
        JsonNode draftContent = fromJson(draft.get().getDefinitionJson());
        int base = draftContent.path(FormFields.VERSION).asInt(0);
        int current = publishedVersion(tenant, key);
        if (base != current) {
            throw new FormException(ErrorCodes.VERSION_CONFLICT, 409,
                    "Form " + key + " draft is based on version " + base
                            + " but version " + current
                            + " is published; reload it before publishing");
        }
        ObjectNode copy = ((ObjectNode) draftContent).deepCopy();
        copy.remove(FormFields.STATUS);
        copy.remove(FormFields.DRAFT_SAVED_AT);
        copy.remove(FormFields.VERSION);
        copy.put(FormFields.EXPECTED_VERSION, current);
        return deploy(tenant, copy, actor, true);
    }

    /** Designer read: draft when asked and present, else published. */
    public JsonNode getForDesigner(String tenantId, String key,
                                   Integer version, boolean draft) {
        String tenant = effectiveTenant(tenantId);
        ensureSeedIfRequested(tenant, key);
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
        ensureSeedIfRequested(tenant, key);
        var draftRow = draftEntity(tenant, key);
        if (draftRow.isPresent()) {
            return toView(draftRow.get());
        }
        return getRequired(tenant, key, null);
    }

    private void ensureSeedIfRequested(String tenant, String key) {
        if (FormDefaults.SEED_FORM_KEY.equals(key)) {
            ensureSeed(tenant);
        }
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return ProblemEnrichment.enrich(content, validator.validate(content));
    }

    /**
     * Tenant-aware validate: structural rules plus subform formKey
     * references resolving to a deployed form in the same tenant with
     * no reference cycle (matrix adv-11). Deploy uses the same verdict
     * (§7.1 validate⇔deploy); a dangling or cyclic reference is a
     * validation problem, never silently stored.
     */
    public List<ValidationProblem> validate(String tenantId,
                                            JsonNode content) {
        List<ValidationProblem> problems =
                new java.util.ArrayList<>(validator.validate(content));
        if (content == null || !content.isObject()) {
            return ProblemEnrichment.dedupExact(problems);
        }
        String tenant = effectiveTenant(tenantId);
        String ownKey = text(content, FormFields.KEY);
        // A subform reference to the seed form resolves in a fresh
        // tenant too (same lazy seed as a direct read).
        if (subformReferences(content)
                .contains(FormDefaults.SEED_FORM_KEY)) {
            ensureSeed(tenant);
        }
        for (String ref : subformReferences(content)) {
            if (ref.equals(ownKey)) {
                continue; // self-reference already reported structurally
            }
            java.util.Set<String> visiting = new java.util.HashSet<>();
            visiting.add(ownKey);
            checkReference(tenant, ref, visiting, problems);
        }
        return ProblemEnrichment.enrich(content, problems);
    }

    private void checkReference(String tenant, String ref,
                                java.util.Set<String> visiting,
                                List<ValidationProblem> problems) {
        if (!visiting.add(ref)) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Subform formKey reference cycle through form: " + ref));
            return;
        }
        JsonNode target = publishedEntity(tenant, ref)
                .map(entity -> {
                    try {
                        return objectMapper.readTree(
                                entity.getDefinitionJson());
                    } catch (Exception e) {
                        return null;
                    }
                }).orElse(null);
        if (target == null) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_COMPONENT,
                    "Subform formKey references a form that does not exist"
                            + " in this tenant: " + ref));
            visiting.remove(ref);
            return;
        }
        for (String nested : subformReferences(target)) {
            checkReference(tenant, nested, visiting, problems);
        }
        visiting.remove(ref);
    }

    /** Every subform formKey in the component tree (containers, tabs…). */
    private List<String> subformReferences(JsonNode definition) {
        List<String> refs = new java.util.ArrayList<>();
        collectSubformReferences(definition.get(FormFields.COMPONENTS),
                refs);
        return refs;
    }

    private void collectSubformReferences(JsonNode components,
                                          List<String> refs) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            if (com.example.spike.form.api.ComponentTypes.SUBFORM
                    .equals(text(component, FormFields.TYPE))) {
                String ref = text(component, FormFields.FORM_KEY);
                if (ref != null && !ref.isBlank()
                        && !refs.contains(ref)) {
                    refs.add(ref);
                }
            }
            collectSubformReferences(
                    component.get(FormFields.COMPONENTS), refs);
            collectSubformReferences(
                    component.get(FormFields.DETAIL_COMPONENTS), refs);
            for (String field : List.of(FormFields.TABS,
                    FormFields.STEPS, FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (group != null) {
                            collectSubformReferences(
                                    group.get(FormFields.COMPONENTS), refs);
                        }
                    }
                }
            }
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    @Override
    @Transactional
    public JsonNode deploy(String tenantId, JsonNode content) {
        return deploy(tenantId, content, null, true);
    }

    @Transactional
    public JsonNode deploy(String tenantId, JsonNode content, String actor) {
        return deploy(tenantId, content, actor, true);
    }

    /**
     * @param requireExpectedVersion false only for explicit internal
     *        overwrites (app-package deploy, where publishing the package
     *        is the opt-in); API saves always require it (finding
     *        form-page-qa-adversarial-1, style guide 7.5: no silent
     *        overwrite). {@code expectedVersion} wins; a body {@code version}
     *        (the loaded definition echoed back) counts as the expectation.
     *        Creating requires expected 0/absent.
     */
    @Transactional
    JsonNode deploy(String tenantId, JsonNode content, String actor,
                    boolean requireExpectedVersion) {
        if (requireExpectedVersion && draftRequested(content)) {
            return saveDraft(tenantId, text(content, FormFields.KEY),
                    content, actor);
        }
        String tenant = effectiveTenant(tenantId);
        List<ValidationProblem> problems = validate(tenant, content);
        if (!problems.isEmpty()) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Form definition is invalid", problems);
        }
        String key = content.get(FormFields.KEY).asString();
        int currentVersion = publishedVersion(tenant, key);
        if (requireExpectedVersion) {
            Integer expected = expectedVersion(content);
            if (expected == null ? currentVersion != 0
                    : expected != currentVersion) {
                throw new FormException(ErrorCodes.VERSION_CONFLICT, 409,
                        "Form " + key + " is at version " + currentVersion
                                + "; reload it and save again with"
                                + " expectedVersion=" + currentVersion);
            }
        }
        ObjectNode clean = ((ObjectNode) content).deepCopy();
        stripResponseFields(clean);
        clean.remove(FormFields.DRAFT_SAVED_AT);
        JsonNode stored = store(tenant, key, currentVersion + 1, clean, false);
        deleteDraft(tenant, key);
        audit(tenant, actor, "form.deploy", key,
                "version=" + (currentVersion + 1));
        // Definition deployed qua API không được mồ côi khỏi Design:
        // đăng ký vào app mặc định để deep-link #/design/form/<key>
        // mở đúng editor (finding form-page-qa-ui-5).
        if (designRegistry != null) {
            designRegistry.ensureModel(tenant, ModelRegistryPort.TYPE_FORM, key,
                    displayName(content), actor);
        }
        return enrichResponse(tenant, stored);
    }

    private Integer expectedVersion(JsonNode content) {
        JsonNode expected = content.get(FormFields.EXPECTED_VERSION);
        if (expected == null || expected.isNull()) {
            expected = content.get(FormFields.VERSION);
        }
        return expected != null && expected.isIntegralNumber()
                ? expected.asInt() : null;
    }

    private String displayName(JsonNode content) {
        JsonNode name = content.get(FormFields.NAME);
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
        return content.get(FormFields.KEY).asString();
    }

    private void audit(String tenant, String actor, String action,
                       String key, String detail) {
        if (unifiedAudit != null) {
            unifiedAudit.record(AuditTrail.AuditEvent.user(
                    tenant, AuditDefaults.CONFIG, action, actor,
                    "form", key, AuditDefaults.SUCCESS, detail));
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
                .findByTenantIdOrderByFormKeyAscVersionDesc(tenantId)
                .stream().filter(row -> row.getVersion() > 0)
                .map(row -> new DefinitionRow(row.getFormKey(),
                        row.getVersion(), row.getDefinitionJson()))
                .toList();
    }

    @Override
    public SubmissionResult validateSubmission(JsonNode definition,
                                               String outcome,
                                               JsonNode variables) {
        var validated = submissionValidatorProvider.getObject()
                .validate(definition, outcome, variables);
        return new SubmissionResult(validated.outcome(),
                validated.variables(), validated.problems().size());
    }

    private JsonNode deployForKey(String tenantId, String key, JsonNode content,
                                  String actor, boolean requireExpectedVersion) {
        if (content != null && content.isObject()) {
            JsonNode bodyKey = content.get(FormFields.KEY);
            if (bodyKey == null || bodyKey.isNull()) {
                ObjectNode copy = ((ObjectNode) content).deepCopy();
                copy.put(FormFields.KEY, key);
                return deploy(tenantId, copy, actor, requireExpectedVersion);
            }
            if (bodyKey.isString() && !key.equals(bodyKey.asString())) {
                throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                        "Form definition key does not match the path key",
                        List.of(ValidationProblem.of(ProblemIds.KEY_MISMATCH,
                                "Body key " + bodyKey.asString() + " does not match path key " + key)));
            }
        }
        return deploy(tenantId, content, actor, requireExpectedVersion);
    }

    @Override
    public JsonNode getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        ensureSeedIfRequested(tenant, key);
        // No version = latest published (runtime); version 0 = draft.
        var entity = version != null
                ? repository.findByTenantIdAndFormKeyAndVersion(tenant, key, version)
                : publishedEntity(tenant, key);
        return entity.map(this::toView)
                .orElseThrow(() -> notFound(tenant, key));
    }

    public List<JsonNode> list(String tenantId) {
        ensureSeed(tenantId);
        String tenant = effectiveTenant(tenantId);
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        Map<String, Boolean> drafts = new LinkedHashMap<>();
        // Published latest per key; draft-only keys still listed (DRAFT).
        repository.findByTenantIdOrderByFormKeyAscVersionDesc(tenant)
                .forEach(e -> {
                    if (e.getVersion() == FormDefaults.DRAFT_VERSION) {
                        drafts.put(e.getFormKey(), true);
                        latest.putIfAbsent(e.getFormKey(), toView(e));
                    } else if (!latest.containsKey(e.getFormKey())
                            || FormDefaults.STATUS_DRAFT.equals(latest
                                    .get(e.getFormKey())
                                    .path(FormFields.STATUS)
                                    .asString(null))) {
                        latest.put(e.getFormKey(), toView(e));
                    }
                });
        latest.values().forEach(node -> {
            if (node instanceof ObjectNode object) {
                object.put(FormFields.HAS_DRAFT, drafts.containsKey(
                        text(object, FormFields.KEY)));
            }
        });
        return List.copyOf(latest.values());
    }

    /**
     * Light list projection for GET /api/forms (GF-3): latest version
     * per key as {key, name, version, tenantId, deployedAt} only, so a
     * large tenant never ships every form's full components to a
     * picker. The full definition stays on GET /api/forms/{key}.
     */
    public List<JsonNode> listSummaries(String tenantId) {
        ensureSeed(tenantId);
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        Map<String, Boolean> drafts = new LinkedHashMap<>();
        repository.findByTenantIdOrderByFormKeyAscVersionDesc(effectiveTenant(tenantId))
                .forEach(e -> {
                    if (e.getVersion() == FormDefaults.DRAFT_VERSION) {
                        drafts.put(e.getFormKey(), true);
                        latest.putIfAbsent(e.getFormKey(), toSummary(e));
                    } else if (!latest.containsKey(e.getFormKey())
                            || FormDefaults.STATUS_DRAFT.equals(latest
                                    .get(e.getFormKey())
                                    .path(FormFields.STATUS)
                                    .asString(null))) {
                        latest.put(e.getFormKey(), toSummary(e));
                    }
                });
        latest.values().forEach(node -> {
            if (node instanceof ObjectNode object) {
                object.put(FormFields.HAS_DRAFT, drafts.containsKey(
                        text(object, FormFields.KEY)));
            }
        });
        return List.copyOf(latest.values());
    }

    private JsonNode toSummary(FormDefinitionEntity entity) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put(FormFields.KEY, entity.getFormKey());
        JsonNode definition = fromJson(entity.getDefinitionJson());
        JsonNode name = definition.get(FormFields.NAME);
        if (name != null && !name.isNull()) {
            summary.set(FormFields.NAME, name);
        }
        JsonNode allowedGroups = definition.get(FormFields.ALLOWED_GROUPS);
        if (allowedGroups != null && !allowedGroups.isNull()) {
            summary.set(FormFields.ALLOWED_GROUPS, allowedGroups);
        }
        summary.put(FormFields.VERSION,
                entity.getVersion() == FormDefaults.DRAFT_VERSION
                        ? definition.path(FormFields.VERSION).asInt(0)
                        : entity.getVersion());
        summary.put(FormFields.STATUS,
                entity.getVersion() == FormDefaults.DRAFT_VERSION
                        ? FormDefaults.STATUS_DRAFT
                        : FormDefaults.STATUS_PUBLISHED);
        summary.put(FormFields.TENANT_ID, entity.getTenantId());
        summary.put(FormFields.DEPLOYED_AT,
                entity.getDeployedAt().toString());
        return summary;
    }

    public List<JsonNode> versions(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        ensureSeedIfRequested(tenant, key);
        List<JsonNode> versions = repository
                .findByTenantIdAndFormKeyOrderByVersionDesc(tenant, key).stream()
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
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenant, key);
        if (existing.isEmpty()) {
            throw notFound(tenant, key);
        }
        repository.deleteByTenantIdAndFormKey(tenant, key);
        if (designRegistry != null) {
            designRegistry.removeModel(tenant, ModelRegistryPort.TYPE_FORM, key);
        }
        audit(tenant, actor, "form.delete", key,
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
        if (!stored.hasNonNull(FormFields.OUTCOMES)) {
            stored.set(FormFields.OUTCOMES, objectMapper.createArrayNode());
        }
        stripResponseFields(stored);
        stored.remove(FormFields.DRAFT_SAVED_AT);
        stored.put(FormFields.STATUS, FormDefaults.STATUS_PUBLISHED);
        stored.put(FormFields.VERSION, version);
        stored.put(FormFields.TENANT_ID, tenant);
        stored.put(FormFields.DEPLOYED_AT, deployedAt.toString());
        repository.save(new FormDefinitionEntity(tenant, key, version, toJson(stored), deployedAt));
        return stored;
    }

    private JsonNode toView(FormDefinitionEntity entity) {
        JsonNode node = fromJson(entity.getDefinitionJson());
        if (node instanceof ObjectNode object) {
            boolean draft = entity.getVersion()
                    == FormDefaults.DRAFT_VERSION;
            if (!draft) {
                object.put(FormFields.VERSION, entity.getVersion());
            }
            // Draft keeps its baseVersion in version; legacy rows
            // without status are published.
            object.put(FormFields.STATUS, draft
                    ? FormDefaults.STATUS_DRAFT
                    : FormDefaults.STATUS_PUBLISHED);
            object.put(FormFields.TENANT_ID, entity.getTenantId());
            object.put(FormFields.DEPLOYED_AT, entity.getDeployedAt().toString());
        }
        return node;
    }

    private FormException notFound(String tenant, String key) {
        return new FormException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "Form definition " + key + " not found in tenant " + tenant);
    }

    private JsonNode fromJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored form definition cannot be parsed: " + e.getMessage());
        }
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Form definition cannot be serialized: " + e.getMessage());
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    // Seed mirrors frontend schema.ts loanForm: every label/placeholder/
    // outcome carries vi + en LocalizedText. One source for the startup
    // default-tenant seed and the per-tenant lazy ensureSeed.
    private static final String SEED_FORM_JSON = """
                {"key":"loanApplication","name":{"vi":"Đơn vay","en":"Loan application"},
                 "components":[
                   {"id":"c0badge","type":"badge","label":{"vi":"Trạng thái","en":"Status"},
                    "text":{"vi":"Hồ sơ mẫu","en":"Sample application"},"level":"info"},
                   {"id":"c0progress","type":"progress",
                    "label":{"vi":"Mức hoàn thiện hồ sơ","en":"Application completeness"},"value":40},
                   {"id":"c1","span":6,"type":"text","variable":"applicant",
                    "label":{"vi":"Người vay","en":"Applicant"},"required":true,
                    "placeholder":{"vi":"Họ và tên","en":"Full name"}},
                   {"id":"c2","span":6,"type":"number","variable":"amount",
                    "label":{"vi":"Số tiền","en":"Amount"},"required":true,
                    "validations":[
                      {"type":"min","value":0,
                       "message":{"vi":"Số tiền không được âm",
                                  "en":"Amount must not be negative"}}]},
                   {"id":"c3","span":6,"type":"select","variable":"loanType",
                    "label":{"vi":"Loại khoản vay","en":"Loan type"},"required":true,
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Cá nhân","en":"Personal"},"value":"personal"},
                      {"label":{"vi":"Doanh nghiệp","en":"Business"},"value":"business"}]}},
                   {"id":"c6","span":6,"type":"date","variable":"disbursementDate",
                    "label":{"vi":"Ngày giải ngân","en":"Disbursement date"}},
                   {"id":"c7","span":6,"type":"radio","variable":"channel",
                    "label":{"vi":"Kênh nộp","en":"Channel"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Chi nhánh","en":"Branch"},"value":"branch"},
                      {"label":{"vi":"Trực tuyến","en":"Online"},"value":"online"}]}},
                   {"id":"c8","span":6,"type":"switch","variable":"hasDebt",
                    "label":{"vi":"Có nợ hiện hữu","en":"Has existing debt"}},
                   {"id":"c9","type":"textarea","variable":"debtDetails",
                    "label":{"vi":"Chi tiết khoản nợ","en":"Debt details"},
                    "visibleWhen":{"op":"and","conditions":[
                      {"op":"eq","variable":"hasDebt","value":true},
                      {"op":"notEmpty","variable":"applicant"}]},
                    "requiredWhen":{"op":"eq","variable":"hasDebt","value":true}},
                   {"id":"c10","span":6,"type":"userPicker","variable":"approver",
                    "label":{"vi":"Người phê duyệt","en":"Approver"}},
                   {"id":"c11","span":6,"type":"file","variable":"document",
                    "label":{"vi":"Tài liệu kèm theo","en":"Supporting document"},"maxSize":5000000},
                   {"id":"c12","type":"subform","variable":"guarantors",
                    "label":{"vi":"Người bảo lãnh","en":"Guarantors"},"repeat":true,
                    "components":[
                      {"id":"c12a","span":6,"type":"text","variable":"name",
                       "label":{"vi":"Tên người bảo lãnh","en":"Guarantor name"},"required":true},
                      {"id":"c12b","span":6,"type":"number","variable":"guaranteedAmount",
                       "label":{"vi":"Số tiền bảo lãnh","en":"Guaranteed amount"},
                       "validations":[
                         {"type":"min","value":0,
                          "message":{"vi":"Số tiền bảo lãnh không được âm",
                                     "en":"Guaranteed amount must not be negative"}}]}]},
                   {"id":"c13","type":"checkbox","variable":"confirmed",
                    "label":{"vi":"Người vay xác nhận thông tin là đúng",
                             "en":"Applicant confirms information is correct"},"required":true},
                   {"id":"c4","type":"textarea","variable":"collateral",
                    "label":{"vi":"Mô tả tài sản thế chấp","en":"Collateral description"},
                    "visibleWhen":{"op":"gt","variable":"amount","value":100000},
                    "requiredWhen":{"op":"gt","variable":"amount","value":100000},
                    "placeholder":{"vi":"Bắt buộc với khoản vay trên 100,000",
                                   "en":"Required for loans over 100,000"}},
                   {"id":"c5","type":"hidden","variable":"outcome","label":""}],
                 "outcomes":[
                   {"value":"approve","label":{"vi":"Phê duyệt","en":"Approve"},"primary":true},
                   {"value":"reject","label":{"vi":"Từ chối","en":"Reject"},"ignoreValidation":true}]}
                """;

    private void seedSamples() {
        seedSync(FormDefaults.SEED_PROCESS_FORM_KEY, """
                {"key":"loanProcessOverview","name":{"vi":"Tổng quan quy trình vay","en":"Loan process overview"},
                 "components":[
                   {"id":"h1","type":"heading","label":{"vi":"Tổng quan quy trình vay","en":"Loan process overview"}},
                   {"id":"l1","type":"label","text":{"vi":"Cập nhật thông tin tổng quan của quy trình.","en":"Update the overall process information."}},
                   {"id":"d1","type":"divider"},
                   {"id":"p1","type":"textarea","variable":"processNote","label":{"vi":"Ghi chú quy trình","en":"Process note"}},
                   {"id":"p2","type":"select","variable":"priority","label":{"vi":"Mức ưu tiên","en":"Priority"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Thấp","en":"Low"},"value":"low"},{"label":{"vi":"Bình thường","en":"Normal"},"value":"normal"},
                      {"label":{"vi":"Cao","en":"High"},"value":"high"}]}},
                   {"id":"d2","type":"divider"}],
                 "outcomes":[
                   {"value":"save","label":{"vi":"Lưu","en":"Save"},"primary":true}]}
                """);
        seedSync(FormDefaults.SEED_CASE_FORM_KEY, """
                {"key":"loanCaseOverview","name":{"vi":"Tổng quan hồ sơ vay","en":"Loan case overview"},
                 "components":[
                   {"id":"h1","type":"heading","label":{"vi":"Tổng quan hồ sơ vay","en":"Loan case overview"}},
                   {"id":"l1","type":"label","text":{"vi":"Cập nhật thông tin tổng quan của hồ sơ.","en":"Update the overall case information."}},
                   {"id":"d1","type":"divider"},
                   {"id":"p1","type":"textarea","variable":"caseNote","label":{"vi":"Ghi chú hồ sơ","en":"Case note"}},
                   {"id":"p2","type":"select","variable":"casePriority","label":{"vi":"Mức ưu tiên hồ sơ","en":"Case priority"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Thấp","en":"Low"},"value":"low"},{"label":{"vi":"Bình thường","en":"Normal"},"value":"normal"},
                      {"label":{"vi":"Cao","en":"High"},"value":"high"}]}},
                   {"id":"d2","type":"divider"}],
                 "outcomes":[
                   {"value":"save","label":{"vi":"Lưu","en":"Save"},"primary":true}]}
                """);
        seedSync(FormDefaults.SEED_FORM_KEY, SEED_FORM_JSON);
    }

    /**
     * Inserts the seed, or stores it as a new version when the stored row
     * is an older seed (or a pre-hash legacy seed), so seed changes reach
     * existing databases. A user-saved definition is never overwritten;
     * see {@link SeedDefinitionSync} for the decision and its tradeoff.
     */
    private void seedSync(String key, String json) {
        ObjectNode seed = (ObjectNode) fromJson(json);
        if (!seed.hasNonNull(FormFields.OUTCOMES)) {
            seed.set(FormFields.OUTCOMES, objectMapper.createArrayNode());
        }
        var existing = publishedEntity(FormDefaults.DEFAULT_TENANT, key);
        SeedDefinitionSync.Decision decision;
        try {
            JsonNode existingContent = existing
                    .map(e -> fromJson(e.getDefinitionJson()))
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
            case INSERT -> store(FormDefaults.DEFAULT_TENANT, key, 1, seed, true);
            case UPDATE -> store(FormDefaults.DEFAULT_TENANT, key,
                    existing.orElseThrow().getVersion() + 1, seed, true);
            case SKIP -> { }
        }
    }
}
