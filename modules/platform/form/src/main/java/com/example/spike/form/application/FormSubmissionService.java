package com.example.spike.form.application;

import com.example.spike.form.api.GroupAccess;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ScopeTypes;
import com.example.spike.form.infrastructure.persistence.FormSubmissionEntity;
import com.example.spike.form.infrastructure.persistence.FormSubmissionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runtime form submission: validate against the latest (or pinned) definition
 * version in the caller's tenant, persist the cleaned variables as the audit
 * record (password values masked before storage, runtime-11), and list past
 * submissions. The in-memory {@link Submission} still carries the real
 * values so completion is unaffected.
 */
@Service
public class FormSubmissionService {

    /** Outcome of an accepted submission. */
    public record Submission(long submissionId, String formKey, int definitionVersion, String outcome,
                             ObjectNode variables, String actor, String taskId,
                             String scopeType, String scopeId, Instant createdAt,
                             boolean resolved) {
        public Submission(long submissionId, String formKey,
                          int definitionVersion, String outcome,
                          ObjectNode variables, String actor, String taskId,
                          String scopeType, String scopeId,
                          Instant createdAt) {
            this(submissionId, formKey, definitionVersion, outcome,
                    variables, actor, taskId, scopeType, scopeId,
                    createdAt, false);
        }

        public Submission withResolved(boolean value) {
            return new Submission(submissionId, formKey,
                    definitionVersion, outcome, variables, actor, taskId,
                    scopeType, scopeId, createdAt, value);
        }
    }

    private final FormDefinitionService definitionService;
    private final FormSubmissionValidator submissionValidator;
    private final FormSubmissionRepository submissionRepository;
    private final AttachmentFileLookup attachmentLookup;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormSubmissionService(FormDefinitionService definitionService,
                                 FormSubmissionValidator submissionValidator,
                                 FormSubmissionRepository submissionRepository,
                                 AttachmentFileLookup attachmentLookup) {
        this.definitionService = definitionService;
        this.submissionValidator = submissionValidator;
        this.submissionRepository = submissionRepository;
        this.attachmentLookup = attachmentLookup;
    }

    @Transactional
    public Submission submit(String tenantId, String formKey, String outcome, JsonNode variables, String actor) {
        return submit(tenantId, formKey, outcome, variables, actor, null);
    }

    /** As above, with the caller's groups for datasource existence checks. */
    @Transactional
    public Submission submit(String tenantId, String formKey, String outcome,
                             JsonNode variables, String actor,
                             java.util.Set<String> groups) {
        return submit(tenantId, formKey, outcome, variables, actor,
                groups, null);
    }

    /**
     * L58: standalone submit with an Idempotency-Key. Same key +
     * same payload replays the original submission (double-click /
     * network retry creates exactly one); same key + different
     * payload is a 409 conflict, never a silent second submission.
     */
    @Transactional
    public Submission submit(String tenantId, String formKey, String outcome,
                             JsonNode variables, String actor,
                             java.util.Set<String> groups,
                             String idempotencyKey) {
        JsonNode definition = definitionService.getRequired(tenantId, formKey, null);
        // allowedGroups gates the submit itself, before any idempotent
        // replay read-back (groups may have been revoked since).
        GroupAccess.requireDefinition(definition, groups,
                actor == null || actor.isBlank()
                        || FormDefaults.SYSTEM_ACTOR.equals(actor));
        String key = normalizeIdempotencyKey(idempotencyKey);
        if (key == null) {
            return submitAgainst(tenantId, definition, outcome, variables,
                    actor, null, null, null, groups);
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
        String effectiveActor = actor == null || actor.isBlank()
                ? FormDefaults.SYSTEM_ACTOR : actor;
        String hash = payloadHash(outcome, variables);
        var existing = submissionRepository
                .findFirstByTenantIdAndFormKeyAndActorAndIdempotencyKeyOrderByIdDesc(
                        tenant, formKey, effectiveActor, key);
        if (existing.isPresent()) {
            FormSubmissionEntity prior = existing.get();
            if (!hash.equals(prior.getPayloadHash())) {
                throw new FormException(ErrorCodes.IDEMPOTENCY_CONFLICT,
                        409, "Idempotency-Key was already used with a "
                        + "different payload");
            }
            JsonNode stored = fromJson(prior.getVariablesJson());
            // Integrator combo L11xL58: a replay is a read-back, so
            // it gets the same permission-group strip + password
            // mask as the submissions view (groups may have been
            // revoked since the original submit).
            if (stored.isObject()) {
                JsonNode pinned = definition;
                try {
                    pinned = definitionService.getRequired(tenant,
                            formKey, prior.getDefinitionVersion());
                } catch (RuntimeException ignored) {
                    // Pinned version gone: latest definition.
                }
                stripPermissionGroupVariables(
                        pinned.get(FormFields.COMPONENTS),
                        (ObjectNode) stored, groups);
                maskPasswords(pinned.get(FormFields.COMPONENTS),
                        (ObjectNode) stored);
                FormP0GridValidator.maskSensitiveProperties(
                        pinned.get(FormFields.COMPONENTS),
                        (ObjectNode) stored, PASSWORD_MASK);
            }
            return new Submission(prior.getId(), prior.getFormKey(),
                    prior.getDefinitionVersion(), prior.getOutcome(),
                    stored.isObject() ? (ObjectNode) stored
                            : objectMapper.createObjectNode(),
                    prior.getActor(), prior.getTaskId(),
                    prior.getScopeType(), prior.getScopeId(),
                    prior.getCreatedAt());
        }
        return submitAgainst(tenantId, definition, outcome, variables,
                actor, null, null, null, groups, key, hash);
    }

    static String normalizeIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String trimmed = key.trim();
        if (trimmed.length() > 128) {
            throw new FormException(ErrorCodes.IDEMPOTENCY_CONFLICT,
                    400, "Idempotency-Key is too long");
        }
        return trimmed;
    }

    static String payloadHash(String outcome, JsonNode variables) {
        try {
            String canonical = (outcome == null ? "" : outcome) + "\n"
                    + (variables == null ? "null"
                            : variables.toString());
            byte[] digest = java.security.MessageDigest
                    .getInstance("SHA-256")
                    .digest(canonical.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Validates and persists a submission against an already-resolved
     * definition (task flow pins the version from form:reference).
     * Throws 422 with problems when validation fails; nothing is persisted.
     */
    @Transactional
    public Submission submitAgainst(String tenantId, JsonNode definition, String outcome,
                                    JsonNode variables, String actor, String taskId) {
        return submitAgainst(tenantId, definition, outcome, variables, actor, taskId,
                taskId == null ? null : ScopeTypes.TASK, taskId);
    }

    /**
     * As above, recording the scope the form was submitted against
     * (task/process/case + scope id) on the audit record.
     */
    @Transactional
    public Submission submitAgainst(String tenantId, JsonNode definition, String outcome,
                                    JsonNode variables, String actor, String taskId,
                                    String scopeType, String scopeId) {
        return submitAgainst(tenantId, definition, outcome, variables, actor,
                taskId, scopeType, scopeId, null);
    }

    /** As above, with the caller's groups for datasource existence checks. */
    @Transactional
    public Submission submitAgainst(String tenantId, JsonNode definition, String outcome,
                                    JsonNode variables, String actor, String taskId,
                                    String scopeType, String scopeId,
                                    java.util.Set<String> groups) {
        return submitAgainst(tenantId, definition, outcome, variables,
                actor, taskId, scopeType, scopeId, groups, null, null);
    }

    @Transactional
    public Submission submitAgainst(String tenantId, JsonNode definition, String outcome,
                                    JsonNode variables, String actor, String taskId,
                                    String scopeType, String scopeId,
                                    java.util.Set<String> groups,
                                    String idempotencyKey,
                                    String payloadHash) {
        String formKey = definition.path(FormFields.KEY).asString();
        int version = definition.path(FormFields.VERSION).asInt(0);
        String tenant = tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
        boolean system = actor == null || actor.isBlank()
                || FormDefaults.SYSTEM_ACTOR.equals(actor);
        GroupAccess.requireDefinition(definition, groups, system);
        // Protected outcome: direct API submit by an outsider is 403,
        // not a 422 validation problem (the button is hidden in the UI,
        // the API must not be the back door). Unknown outcomes fall
        // through to the validator's unknownOutcome problem.
        JsonNode outcomes = definition.get(FormFields.OUTCOMES);
        if (outcomes != null && outcomes.isArray() && outcome != null) {
            for (JsonNode candidate : outcomes) {
                if (outcome.equals(candidate.path(FormFields.VALUE)
                        .asString(null))) {
                    GroupAccess.requireOutcome(candidate, groups, system);
                    break;
                }
            }
        }
        // Bản đã lưu gần nhất cùng scope (nếu có) là mốc append-only
        // cho chatThread và dấu người tích approvalChecklist; nộp
        // không scope không có mốc này (dữ liệu form tự khai).
        JsonNode previousVariables = null;
        if (scopeId != null && !scopeId.isBlank()) {
            var previous = submissionRepository
                    .findFirstByTenantIdAndFormKeyAndScopeTypeAndScopeIdOrderByIdDesc(
                            tenant, formKey, scopeType, scopeId);
            if (previous.isPresent()) {
                JsonNode parsed = fromJson(
                        previous.get().getVariablesJson());
                previousVariables = parsed.isObject() ? parsed : null;
            }
        }
        var result = submissionValidator.validate(definition, outcome, variables,
                new AttachmentSubmissionValidator.Context(tenant, actor, system,
                        scopeType, scopeId, groups),
                previousVariables);
        if (!result.problems().isEmpty()) {
            throw new FormException(ErrorCodes.SUBMISSION_INVALID, 422,
                    "Form submission is invalid", result.problems());
        }
        // DOC-06: referenced files stop being "new" for the newOnly
        // delete policy once a submission succeeds.
        attachmentLookup.markSubmitted(tenant, result.attachmentFileIds(),
                actor == null || actor.isBlank()
                        ? FormDefaults.SYSTEM_ACTOR : actor);
        ObjectNode cleaned = result.variables();
        // Keep a hidden "outcome" component (seed schema) in sync with the outcome.
        if (hasComponentVariable(definition, FormDefaults.OUTCOME_VARIABLE)) {
            cleaned.put(FormDefaults.OUTCOME_VARIABLE, outcome);
        }
        String effectiveActor = actor == null || actor.isBlank() ? FormDefaults.SYSTEM_ACTOR : actor;
        Instant createdAt = Instant.now();
        // The audit record never stores a password in plaintext
        // (runtime-11): mask a copy for storage; the returned
        // submission keeps the real values for completion.
        ObjectNode stored = cleaned.deepCopy();
        maskPasswords(definition.get(FormFields.COMPONENTS), stored);
        FormP0GridValidator.maskSensitiveProperties(
                definition.get(FormFields.COMPONENTS), stored,
                PASSWORD_MASK);
        FormSubmissionEntity toSave = new FormSubmissionEntity(
                tenant, formKey, version, outcome, toJson(stored), effectiveActor, taskId,
                scopeType, scopeId, createdAt);
        if (idempotencyKey != null) {
            toSave.setIdempotency(idempotencyKey, payloadHash);
        }
        FormSubmissionEntity entity = submissionRepository.save(toSave);
        return new Submission(entity.getId(), formKey, version, outcome, cleaned,
                effectiveActor, taskId, scopeType, scopeId, createdAt);
    }

    /** Fail-closed overload: no groups, permission fields stripped. */
    public List<Map<String, Object>> submissions(String tenantId, String formKey) {
        return submissions(tenantId, formKey, java.util.Set.of());
    }

    /** Robert L72: audit list is bounded, latest first. */
    public static final int DEFAULT_SUBMISSIONS_LIMIT = 200;
    public static final int MAX_SUBMISSIONS_LIMIT = 1000;

    public List<Map<String, Object>> submissions(
            String tenantId, String formKey,
            java.util.Set<String> groups) {
        return submissions(tenantId, formKey, groups,
                DEFAULT_SUBMISSIONS_LIMIT);
    }

    public List<Map<String, Object>> submissions(
            String tenantId, String formKey,
            java.util.Set<String> groups, int limit) {
        // 404 when the form does not exist in this tenant (isolation).
        JsonNode definition = definitionService.getRequired(tenantId, formKey, null);
        GroupAccess.requireDefinition(definition, groups, false);
        String tenant = tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        int bounded = Math.max(1,
                Math.min(MAX_SUBMISSIONS_LIMIT, limit));
        // Pinned-definition lookup memoized per version: the audit
        // list previously re-fetched the definition per row (N+1).
        java.util.Map<Integer, JsonNode> pinnedByVersion =
                new java.util.HashMap<>();
        return submissionRepository
                .findByTenantIdAndFormKeyOrderByIdDesc(tenant, formKey,
                        org.springframework.data.domain.PageRequest
                                .of(0, bounded))
                .stream()
                .map(entity -> toView(entity, definition, groups,
                        pinnedByVersion))
                .toList();
    }

    private Map<String, Object> toView(FormSubmissionEntity entity,
                                       JsonNode definition,
                                       java.util.Set<String> groups,
                                       java.util.Map<Integer, JsonNode>
                                               pinnedByVersion) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("submissionId", entity.getId());
        view.put("formKey", entity.getFormKey());
        view.put("definitionVersion", entity.getDefinitionVersion());
        view.put("outcome", entity.getOutcome());
        JsonNode variables = fromJson(entity.getVariablesJson());
        // Password values are never read back in plaintext: mask every
        // password-typed variable (containers and subform rows included)
        // in the submissions view, using the definition version the
        // submission was made against. New audit rows are already
        // stored masked; this also covers rows stored before that.
        if (variables.isObject()) {
            JsonNode pinned = pinnedByVersion.computeIfAbsent(
                    entity.getDefinitionVersion(), version -> {
                        try {
                            return definitionService.getRequired(
                                    entity.getTenantId(),
                                    entity.getFormKey(), version);
                        } catch (RuntimeException ignored) {
                            // Pinned version gone: latest definition.
                            return definition;
                        }
                    });
            stripPermissionGroupVariables(
                    pinned.get(FormFields.COMPONENTS),
                    (ObjectNode) variables, groups);
            maskPasswords(pinned.get(FormFields.COMPONENTS),
                    (ObjectNode) variables);
            FormP0GridValidator.maskSensitiveProperties(
                    pinned.get(FormFields.COMPONENTS),
                    (ObjectNode) variables, PASSWORD_MASK);
        }
        view.put("variables", variables);
        view.put("actor", entity.getActor());
        view.put("taskId", entity.getTaskId());
        view.put("scopeType", entity.getScopeType());
        view.put("scopeId", entity.getScopeId());
        view.put("createdAt", entity.getCreatedAt().toString());
        return view;
    }

    /**
     * Robert L10/L11: a variable whose component declares
     * permissionGroups is removed from the submissions view for
     * callers outside those groups (admin passes). UI hiding is
     * not an ACL; the audit list must not leak e.g. salary.
     */
    private void stripPermissionGroupVariables(
            JsonNode components, ObjectNode variables,
            java.util.Set<String> groups) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            JsonNode permissionGroups =
                    component.get(FormFields.PERMISSION_GROUPS);
            String variable = component.path(FormFields.VARIABLE)
                    .asString("");
            if (!variable.isBlank() && permissionGroups != null
                    && permissionGroups.isArray()
                    && !permissionGroups.isEmpty()
                    && !inAnyGroup(permissionGroups, groups)) {
                variables.remove(variable);
            }
            stripPermissionGroupVariables(
                    component.get(FormFields.COMPONENTS),
                    variables, groups);
            for (String field : List.of(FormFields.TABS,
                    FormFields.STEPS, FormFields.SECTIONS)) {
                JsonNode nested = component.get(field);
                if (nested != null && nested.isArray()) {
                    for (JsonNode group : nested) {
                        if (group != null && group.isObject()) {
                            stripPermissionGroupVariables(
                                    group.get(FormFields.COMPONENTS),
                                    variables, groups);
                        }
                    }
                }
            }
        }
    }

    private boolean inAnyGroup(JsonNode permissionGroups,
                               java.util.Set<String> groups) {
        return GroupAccess.allows(permissionGroups, groups, false);
    }

    /** Mask shown instead of a stored password value. */
    static final String PASSWORD_MASK = "••••••";

    private void maskPasswords(JsonNode components, ObjectNode variables) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String type = component.path(FormFields.TYPE).asString("");
            String variable = component.path(FormFields.VARIABLE).asString("");
            boolean sensitive = ComponentTypes.PASSWORD.equals(type)
                    || FormElementValidator.isSensitive(component, type)
                    || ((ComponentTypes.RICH_TEXT.equals(type)
                            || ComponentTypes.QUERY_BUILDER.equals(type))
                            && component.path(type).path("sensitive")
                                    .asBoolean(false));
            if (sensitive && !variable.isBlank()
                    && variables.hasNonNull(variable)) {
                variables.put(variable, PASSWORD_MASK);
            } else if (ComponentTypes.isContainer(type)) {
                maskPasswords(component.get(FormFields.COMPONENTS), variables);
                for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                        FormFields.SECTIONS)) {
                    JsonNode groups = component.get(field);
                    if (groups != null && groups.isArray()) {
                        for (JsonNode group : groups) {
                            if (group != null && group.isObject()) {
                                maskPasswords(group.get(FormFields.COMPONENTS),
                                        variables);
                            }
                        }
                    }
                }
            } else if (ComponentTypes.SUBFORM.equals(type) && !variable.isBlank()) {
                JsonNode nested = component.get(FormFields.COMPONENTS);
                JsonNode value = variables.get(variable);
                if (value != null && value.isArray()) {
                    for (JsonNode row : value) {
                        if (row != null && row.isObject()) {
                            maskPasswords(nested, (ObjectNode) row);
                        }
                    }
                } else if (value != null && value.isObject()) {
                    maskPasswords(nested, (ObjectNode) value);
                }
            }
        }
    }

    private boolean hasComponentVariable(JsonNode definition, String variable) {
        return hasComponentVariableIn(definition.get(FormFields.COMPONENTS), variable);
    }

    /** Top-level and panel/tabs children bind flat; subform rows do not. */
    private boolean hasComponentVariableIn(JsonNode components, String variable) {
        if (components == null || !components.isArray()) {
            return false;
        }
        for (JsonNode component : components) {
            JsonNode componentVariable = component.get(FormFields.VARIABLE);
            if (componentVariable != null && componentVariable.isString()
                    && variable.equals(componentVariable.asString())) {
                return true;
            }
            String type = component.path(FormFields.TYPE).asString("");
            if ((ComponentTypes.PANEL.equals(type)
                    || ComponentTypes.SIDE_PANEL.equals(type))
                    && hasComponentVariableIn(component.get(FormFields.COMPONENTS), variable)) {
                return true;
            }
            if (ComponentTypes.TABS.equals(type)) {
                JsonNode tabs = component.get(FormFields.TABS);
                if (tabs != null && tabs.isArray()) {
                    for (JsonNode tab : tabs) {
                        if (hasComponentVariableIn(tab.get(FormFields.COMPONENTS), variable)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private JsonNode fromJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored submission cannot be parsed: " + e.getMessage());
        }
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Submission cannot be serialized: " + e.getMessage());
        }
    }
}
