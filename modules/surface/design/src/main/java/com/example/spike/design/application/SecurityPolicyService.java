package com.example.spike.design.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentModels.AssignmentContext;
import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.api.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.domain.SecurityPermissions;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyEntity;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyRepository;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.security.api.AbacEvaluator;
import com.example.spike.security.api.AbacModels;
import com.example.spike.security.api.AbacModels.Decision;
import com.example.spike.security.api.AbacModels.ResourceContext;
import com.example.spike.security.api.AbacModels.Rule;
import com.example.spike.engineshared.api.EngineException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;

/**
 * Simple security-policy registry: policy key to allowed groups and/or
 * assignment targets, versioned per tenant in the design registry.
 * Models reference a policy via {@code securityPolicyKey} (BPMN
 * node/process props, CMMN caseProps/node props, or the XML attribute of
 * the same name). A caller passes when their groups intersect
 * {@code allowedGroups} or the caller user matches one of the policy's
 * {@code assignmentTargets} (group/role/orgUnit/position/manager/
 * authority/... resolved against the directory).
 *
 * <p>ABAC rules (action-scoped subject/relation/org/authority/SoD,
 * deny wins) sit beside the legacy allowedGroups/assignmentTargets,
 * which keep applying to every action. Every ABAC decision and every
 * policy save lands in the unified audit.
 *
 * <p>Enforcement fails closed: a defined policy allows callers whose
 * declared groups intersect {@code allowedGroups} (or {@code admin});
 * a referenced policy with NO definition in the caller's tenant
 * blocks the action with 422 {@code DESIGN_SECURITY_POLICY_UNDEFINED}
 * for everyone (including admin) until the policy is defined — a
 * dangling reference must never silently mean "unrestricted". An
 * empty identity / caller with no declared groups is never a
 * dev/system caller (P0 DL-P0-03): it is evaluated like any declared
 * caller and denied unless a target/rule actually matches it.
 *
 * <p>Model type {@code security} [observed-demo shape
 * {@code {key,name,type:"security",validate*PermissionInParent,
 * permissionMappings:[{key,definition:{label,permissionValues}}]}}]
 * wraps this registry: when a policy carries the 61-permission
 * matrix, fine permissions are decided by the caller's instance
 * relation (owner/assignee/candidate/participant/watcher) and the
 * validate-in-parent flags additionally require the corresponding
 * permission on the parent instance. Precedence: ABAC deny rules,
 * then the matrix (when present and the action maps to a fine key),
 * then legacy groups/targets and allow rules — so a legacy policy
 * without a matrix behaves exactly as before, and adding a matrix
 * never opens a fine permission the matrix denies. Actions with no
 * fine key (start/approve/admin) are not matrix-governed. Delete is
 * soft and blocked (409) while a model references the key; a deleted
 * policy reads as undefined (422).
 */
@Service
public class SecurityPolicyService {

    public record Policy(String key, String tenantId, int version,
                         List<String> allowedGroups,
                         List<AssignmentTarget> assignmentTargets,
                         List<Rule> rules,
                         String updatedAt,
                         String name,
                         JsonNode permissionMappings,
                         boolean validateReadPermissionInParent,
                         boolean validateWritePermissionInParent,
                         boolean validateDeletePermissionInParent,
                         long usageCount) {
    }

    public static final String SEED_KEY = "defaultSecurityPolicy";
    public static final String SEED_NAME = "Default Security Policy";

    private final DesignSecurityPolicyRepository policies;
    private final AssignmentTargets assignmentTargets;
    private final AbacEvaluator abacEvaluator;
    private final AuditTrail audit;
    private final ModelReferenceScanner references;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final System.Logger LOG =
            System.getLogger(SecurityPolicyService.class.getName());

    /**
     * Q1 ABAC fail-closed: {@code warn} (default) keeps no-policy
     * resources accessible but logs + counts every would-deny;
     * {@code enforce} denies no-policy access. Flipping the default
     * to enforce is an operator decision (impact inventory first),
     * not a code default.
     */
    private final boolean noPolicyEnforce;
    private final java.util.concurrent.atomic.AtomicLong
            noPolicyWouldDeny = new java.util.concurrent.atomic
                    .AtomicLong();

    public SecurityPolicyService(DesignSecurityPolicyRepository policies,
                                 AssignmentTargets assignmentTargets,
                                 AbacEvaluator abacEvaluator,
                                 AuditTrail audit,
                                 ModelReferenceScanner references) {
        this(policies, assignmentTargets, abacEvaluator, audit,
                references, "warn");
    }

    @Autowired
    public SecurityPolicyService(DesignSecurityPolicyRepository policies,
                                 AssignmentTargets assignmentTargets,
                                 AbacEvaluator abacEvaluator,
                                 AuditTrail audit,
                                 ModelReferenceScanner references,
                                 @Value("${spike.abac.no-policy.mode:warn}")
                                 String noPolicyMode) {
        this.policies = policies;
        this.assignmentTargets = assignmentTargets;
        this.abacEvaluator = abacEvaluator;
        this.audit = audit;
        this.references = references;
        String mode = noPolicyMode == null ? ""
                : noPolicyMode.trim().toLowerCase(java.util.Locale.ROOT);
        if (mode.isEmpty()) {
            mode = "warn";
        }
        // Q1-fix (QA2 minor): an unrecognised mode (e.g. a typo
        // like "enforced") must fail startup, never silently fall
        // back to warn while the operator believes enforce is on.
        if (!mode.equals("warn") && !mode.equals("enforce")) {
            throw new IllegalStateException(
                    "spike.abac.no-policy.mode must be 'warn' or "
                            + "'enforce', got '" + noPolicyMode + "'");
        }
        this.noPolicyEnforce = mode.equals("enforce");
    }

    /**
     * No-policy decision (Q1): warn mode allows + log/counter so the
     * would-deny population is measurable before enforcement;
     * enforce mode denies (fail-closed).
     */
    public boolean noPolicyAllows(String tenantId, String callerUserId,
                                  String action) {
        long count = noPolicyWouldDeny.incrementAndGet();
        LOG.log(System.Logger.Level.WARNING,
                "abac.no-policy would-deny tenant={0} user={1} "
                        + "action={2} mode={3} count={4}",
                tenant(tenantId), callerUserId, action,
                noPolicyEnforce ? "enforce" : "warn", count);
        return !noPolicyEnforce;
    }

    /**
     * Would-deny counter (Q1): one increment per no-policy
     * decision. List endpoints gate once per request (per kind),
     * detail/entry calls once per call, so the count tracks
     * requests/decisions, not rows. Exposed as the Prometheus
     * counter {@code abac_no_policy_would_deny} (ObservabilityConfig)
     * and in every {@code abac.no-policy} log line.
     */
    public long noPolicyWouldDenyCount() {
        return noPolicyWouldDeny.get();
    }

    private void requirePolicyOrNoPolicyAllowed(String tenantId,
            String callerUserId, Set<String> policyKeys, String action) {
        if ((policyKeys == null || policyKeys.isEmpty())
                && !noPolicyAllows(tenantId, callerUserId, action)) {
            throw new EngineException(
                    com.example.spike.engineshared.api.ErrorCodes
                            .SECURITY_POLICY_FORBIDDEN, 403,
                    "No security policy on this resource; access is "
                            + "denied fail-closed "
                            + "(spike.abac.no-policy.mode=enforce)");
        }
    }

    @Transactional
    public List<Policy> list(String tenantId) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        Map<String, Policy> latest = new LinkedHashMap<>();
        for (DesignSecurityPolicyEntity row : policies
                .findByTenantIdOrderByPolicyKeyAscVersionDesc(tenant)) {
            latest.putIfAbsent(row.getPolicyKey(),
                    row.isDeleted() ? null : view(tenant, row));
        }
        latest.values().removeIf(java.util.Objects::isNull);
        return new ArrayList<>(latest.values());
    }

    @Transactional
    public Policy getRequired(String tenantId, String key) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        return policies.findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                        tenant, key)
                .filter(row -> !row.isDeleted())
                .map(row -> view(tenant, row))
                .orElseThrow(() -> new DesignException(ErrorCodes.NOT_FOUND, 404,
                        "Security policy '" + key + "' not found"));
    }

    /**
     * Model deploy (PUT security-models/{key}): same save as the
     * legacy registry endpoint, with the path key winning.
     */
    @Transactional
    public Policy deployModel(String tenantId, String key, JsonNode body,
                              String actor) {
        ObjectNode copy = body != null && body.isObject()
                ? (ObjectNode) body.deepCopy()
                : objectMapper.createObjectNode();
        copy.put("key", key);
        return save(tenantId, copy, actor);
    }

    /** Model JSON snapshot for app-package deploy (observed shape). */
    @Transactional
    public ObjectNode modelSnapshot(String tenantId, String key) {
        Policy policy = getRequired(tenantId, key);
        ObjectNode snapshot = objectMapper.createObjectNode();
        snapshot.put("key", policy.key());
        snapshot.put("name", policy.name());
        snapshot.put("type", ModelTypes.SECURITY);
        snapshot.put("validateReadPermissionInParent",
                policy.validateReadPermissionInParent());
        snapshot.put("validateWritePermissionInParent",
                policy.validateWritePermissionInParent());
        snapshot.put("validateDeletePermissionInParent",
                policy.validateDeletePermissionInParent());
        if (policy.permissionMappings() != null) {
            snapshot.set("permissionMappings",
                    policy.permissionMappings().deepCopy());
        }
        if (!policy.allowedGroups().isEmpty()) {
            ArrayNode groups = snapshot.putArray("allowedGroups");
            policy.allowedGroups().forEach(groups::add);
        }
        if (!policy.assignmentTargets().isEmpty()) {
            snapshot.set("assignmentTargets",
                    objectMapper.valueToTree(policy.assignmentTargets()));
        }
        if (!policy.rules().isEmpty()) {
            snapshot.set("rules",
                    objectMapper.valueToTree(policy.rules()));
        }
        return snapshot;
    }

    public int modelVersion(String tenantId, String key) {
        return getRequired(tenantId, key).version();
    }

    /**
     * Soft delete of the latest version; blocked (409) while a
     * design/modeling/form/page model references the key. A deleted
     * policy evaluates as undefined (422 fail-closed).
     */
    @Transactional
    public Map<String, Object> deleteModel(String tenantId, String key) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        DesignSecurityPolicyEntity latest = policies
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(tenant, key)
                .filter(row -> !row.isDeleted())
                .orElseThrow(() -> new DesignException(ErrorCodes.NOT_FOUND,
                        404, "Security policy '" + key + "' not found"));
        List<String> refs = references.references(tenant,
                ModelTypes.SECURITY, key);
        if (!refs.isEmpty()) {
            throw new DesignException(ErrorCodes.MODEL_IN_USE, 409,
                    "Security policy '" + key + "' is referenced by "
                            + refs);
        }
        latest.setDeleted(true);
        policies.save(latest);
        return Map.of("key", key, "tenantId", tenant, "deleted", true);
    }

    /**
     * Saves a new policy version from
     * {@code {key, allowedGroups:[..]|"a,b", assignmentTargets:[target..]}}
     * (a single {@code assignmentTarget} object is also accepted). At
     * least one of allowedGroups / assignmentTargets is required; targets
     * are validated against the tenant directory.
     */
    @Transactional
    public Policy save(String tenantId, JsonNode body) {
        return save(tenantId, body, null);
    }

    @Transactional
    public Policy save(String tenantId, JsonNode body, String actor) {
        String tenant = tenant(tenantId);
        String key = body != null && body.hasNonNull("key")
                ? body.get("key").asText("").trim() : "";
        if (!key.matches(DesignDefaults.KEY_PATTERN)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'key' is required and must match "
                            + DesignDefaults.KEY_PATTERN);
        }
        // Absent fields keep the previous version's values, so the
        // CMMN editor rule sync ({key, rules}) cannot wipe a matrix
        // authored in the security model editor, and vice versa.
        // An explicit empty array / null clears a field.
        var previous = policies
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(tenant, key)
                .filter(row -> !row.isDeleted());
        List<String> allowedGroups = body != null
                && body.has("allowedGroups")
                ? parseGroups(body.get("allowedGroups"))
                : previous.map(row -> parseGroupsText(row.getAllowedGroups()))
                        .orElse(List.of());
        List<AssignmentTarget> targets = body != null
                && (body.has("assignmentTargets")
                        || body.has("assignmentTarget"))
                ? parseTargets(body)
                : previous.map(row -> parseTargetsJson(
                        row.getAssignmentTargetsJson())).orElse(List.of());
        List<Rule> rules = body != null && body.has("rules")
                ? parseRules(body)
                : previous.map(row -> parseRulesJson(row.getRulesJson()))
                        .orElse(List.of());
        JsonNode matrix = body != null && body.has("permissionMappings")
                ? parseMatrix(body.get("permissionMappings"))
                : previous.map(row -> readMatrix(
                        row.getPermissionMappingsJson())).orElse(null);
        if (allowedGroups.isEmpty() && targets.isEmpty() && rules.isEmpty()
                && matrix == null) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'allowedGroups' must name at least one group, "
                            + "'assignmentTargets' at least one target, "
                            + "'rules' at least one ABAC rule, or "
                            + "'permissionMappings' the permission matrix");
        }
        validateRules(tenant, rules);
        if (!targets.isEmpty()) {
            var validation = assignmentTargets.validate(tenant, targets);
            if (!validation.valid()) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Invalid assignmentTargets: " + validation.problems().stream()
                                .filter(problem -> "error".equals(problem.severity()))
                                .map(problem -> problem.message())
                                .reduce((a, b) -> a + "; " + b).orElse(""));
            }
        }
        int version = policies
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(tenant, key)
                .map(e -> e.getVersion() + 1).orElse(1);
        DesignSecurityPolicyEntity entity = new DesignSecurityPolicyEntity(tenant, key,
                String.join(",", allowedGroups), version, Instant.now());
        entity.setName(body != null && body.hasNonNull("name")
                ? body.get("name").asText().trim()
                : previous.map(DesignSecurityPolicyEntity::getName)
                        .orElse(null));
        entity.setAssignmentTargetsJson(targets.isEmpty() ? null
                : objectMapper.writeValueAsString(targets));
        entity.setRulesJson(rules.isEmpty() ? null
                : objectMapper.writeValueAsString(rules));
        entity.setPermissionMappingsJson(matrix == null ? null
                : matrix.toString());
        entity.setValidateReadInParent(flag(body, previous,
                "validateReadPermissionInParent", "validateReadInParent",
                DesignSecurityPolicyEntity::isValidateReadInParent));
        entity.setValidateWriteInParent(flag(body, previous,
                "validateWritePermissionInParent", "validateWriteInParent",
                DesignSecurityPolicyEntity::isValidateWriteInParent));
        entity.setValidateDeleteInParent(flag(body, previous,
                "validateDeletePermissionInParent",
                "validateDeleteInParent",
                DesignSecurityPolicyEntity::isValidateDeleteInParent));
        Policy saved = view(tenant, policies.save(entity));
        audit.record(tenant, AuditDefaults.CONFIG, "security-policy.save",
                actor, "securityPolicy", key, AuditDefaults.SUCCESS,
                "version=" + saved.version() + " groups="
                        + allowedGroups.size() + " targets=" + targets.size()
                        + " rules=" + rules.size() + " matrix="
                        + (matrix == null ? 0 : matrix.size()));
        return saved;
    }

    /**
     * Enforces every referenced policy for one runtime action. Returns
     * warnings (none are produced since the P0 dev-bypass removal);
     * throws 422 {@code DESIGN_SECURITY_POLICY_UNDEFINED} when a
     * referenced policy has no definition in this tenant, and 403
     * when a defined policy does not allow the caller — including a
     * caller with no declared groups (P0 DL-P0-03).
     */
    public List<String> enforce(String tenantId, Set<String> callerGroups,
                                Set<String> policyKeys, String action) {
        return enforce(tenantId, null, callerGroups, policyKeys, action);
    }

    /**
     * As {@link #enforce(String, Set, Set, String)} plus the caller user:
     * matching one of a policy's assignmentTargets also allows the action.
     * Every policy is enforced against every caller, including one with
     * neither user nor groups declared (P0 DL-P0-03).
     */
    public List<String> enforce(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                Set<String> policyKeys, String action) {
        return enforce(tenantId, callerUserId, callerGroups, policyKeys,
                action, null);
    }

    /** Enforce with the instance resource context (ABAC relations). */
    public List<String> enforce(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                Set<String> policyKeys, String action,
                                ResourceContext resource) {
        List<String> warnings = new ArrayList<>();
        if (policyKeys == null || policyKeys.isEmpty()) {
            requirePolicyOrNoPolicyAllowed(tenantId, callerUserId,
                    policyKeys, action);
            return warnings;
        }
        for (String policyKey : policyKeys) {
            Decision decision = evaluate(tenantId, callerUserId,
                    callerGroups, policyKey, action, resource, true);
            if (!decision.allowed()) {
                throw new EngineException(
                        com.example.spike.engineshared.api.ErrorCodes
                                .SECURITY_POLICY_FORBIDDEN, 403,
                        "Security policy '" + policyKey + "' does not allow "
                                + action + " for user " + callerUserId
                                + ": " + decision.reason());
            }
        }
        return warnings;
    }

    /**
     * One ABAC decision. Undefined policy = 422 (fail closed, audited as
     * DENIED). Deny rules win over legacy/admin allow. Legacy
     * allowedGroups/assignmentTargets allow every action; rules allow
     * their actions; a policy with rules but no matching allow (and no
     * legacy match) denies.
     */
    public Decision evaluate(String tenantId, String callerUserId,
                             Set<String> callerGroups, String policyKey,
                             String action, ResourceContext resource,
                             boolean auditDecision) {
        return evaluateInternal(tenantId, callerUserId, callerGroups,
                policyKey, action, null, resource, auditDecision);
    }

    /**
     * One fine-permission decision (e.g. {@code task.document.create})
     * against the policy matrix. Policies without a matrix fall back
     * to the coarse action the fine key maps from, so legacy policies
     * keep deciding exactly as before.
     */
    public Decision evaluatePermission(String tenantId, String callerUserId,
                                       Set<String> callerGroups,
                                       String policyKey,
                                       String permissionKey,
                                       ResourceContext resource,
                                       boolean auditDecision) {
        if (!SecurityPermissions.isKnown(permissionKey)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown permission '" + permissionKey + "'");
        }
        return evaluateInternal(tenantId, callerUserId, callerGroups,
                policyKey, coarseOf(permissionKey), permissionKey,
                resource, auditDecision);
    }

    /** Enforces one fine permission for every referenced policy. */
    public List<String> enforcePermission(String tenantId,
                                          String callerUserId,
                                          Set<String> callerGroups,
                                          Set<String> policyKeys,
                                          String permissionKey,
                                          ResourceContext resource) {
        List<String> warnings = new ArrayList<>();
        if (policyKeys == null || policyKeys.isEmpty()) {
            requirePolicyOrNoPolicyAllowed(tenantId, callerUserId,
                    policyKeys, permissionKey);
            return warnings;
        }
        for (String policyKey : policyKeys) {
            Decision decision = evaluatePermission(tenantId, callerUserId,
                    callerGroups, policyKey, permissionKey, resource, true);
            if (!decision.allowed()) {
                throw new EngineException(
                        com.example.spike.engineshared.api.ErrorCodes
                                .SECURITY_POLICY_FORBIDDEN, 403,
                        "Security policy '" + policyKey + "' does not allow "
                                + permissionKey + " for user "
                                + callerUserId + ": " + decision.reason());
            }
        }
        return warnings;
    }

    /** True when every policy allows the fine permission (no 403). */
    public boolean allowsPermission(String tenantId, String callerUserId,
                                    Set<String> callerGroups,
                                    Set<String> policyKeys,
                                    String permissionKey,
                                    ResourceContext resource) {
        if (policyKeys == null || policyKeys.isEmpty()) {
            return noPolicyAllows(tenantId, callerUserId,
                    permissionKey);
        }
        for (String policyKey : policyKeys) {
            try {
                if (!evaluatePermission(tenantId, callerUserId,
                        callerGroups, policyKey, permissionKey, resource,
                        false).allowed()) {
                    return false;
                }
            } catch (EngineException e) {
                return false;
            }
        }
        return true;
    }

    /**
     * Fine permissions of one scope the caller holds on the resource
     * (Work detail {@code permissions[]}). No policy = whole scope
     * catalog in warn mode, empty in enforce mode (Q1 fail-closed);
     * an undefined policy grants nothing.
     */
    public List<String> permissionsFor(String tenantId, String callerUserId,
                                       Set<String> callerGroups,
                                       Set<String> policyKeys, String scope,
                                       ResourceContext resource) {
        List<String> catalog = SecurityPermissions.forScope(scope);
        if (policyKeys == null || policyKeys.isEmpty()) {
            return noPolicyAllows(tenantId, callerUserId,
                    scope + ".permissions") ? catalog : List.of();
        }
        return catalog.stream()
                .filter(key -> allowsPermission(tenantId, callerUserId,
                        callerGroups, policyKeys, key, resource))
                .toList();
    }

    private Decision evaluateInternal(String tenantId, String callerUserId,
                                      Set<String> callerGroups,
                                      String policyKey, String action,
                                      String finePermission,
                                      ResourceContext resource,
                                      boolean auditDecision) {
        String tenant = tenant(tenantId);
        String normalized = AbacModels.normalizeAction(action);
        Set<String> groups = callerGroups == null ? Set.of() : callerGroups;
        var policy = policies
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(tenant,
                        policyKey)
                .filter(row -> !row.isDeleted());
        if (policy.isEmpty()) {
            if (auditDecision) {
                audit.record(tenant, AuditDefaults.DENIED,
                        "abac." + normalized, callerUserId,
                        resourceType(resource), resourceId(resource),
                        AuditDefaults.DENY,
                        "policy=" + policyKey + " undefined");
            }
            throw new EngineException(
                    ErrorCodes.SECURITY_POLICY_UNDEFINED, 422,
                    "Security policy '" + policyKey + "' has no "
                            + "definition in tenant '" + tenant + "'; "
                            + action + " is blocked until the policy is "
                            + "defined (POST /api/design/security-policies)");
        }
        List<String> allowed = parseGroupsText(policy.get().getAllowedGroups());
        List<AssignmentTarget> targets =
                parseTargetsJson(policy.get().getAssignmentTargetsJson());
        List<Rule> rules = parseRulesJson(policy.get().getRulesJson());
        Map<String, Map<String, Boolean>> matrix =
                matrixValues(policy.get().getPermissionMappingsJson());
        // P0 DL-P0-03: no dev/system bypass. Empty groups/user are
        // evaluated normally below and denied unless a legacy target
        // or allow rule genuinely matches; Decision.devBypass stays
        // false (field kept for API compatibility, DL-P0-04).
        ResourceContext ctx = resource == null
                ? ResourceContext.empty(null, null) : resource;
        for (Rule rule : rules) {
            if (rule.isDeny() && rule.appliesTo(normalized)
                    && abacEvaluator.matches(tenant, callerUserId, groups,
                            rule, ctx)) {
                return decide(tenant, callerUserId, policyKey, normalized,
                        resource, false, "deny rule matched",
                        auditDecision);
            }
        }
        // Matrix decision: when the policy carries a matrix and the
        // action maps to a fine key, the matrix decides (admin keeps
        // the existing bypass; deny rules above still win). Legacy
        // groups/targets cannot open a permission the matrix denies.
        String scope = finePermission != null
                ? SecurityPermissions.scopeOf(finePermission)
                : ctx.resourceType();
        String fineKey = finePermission != null ? finePermission
                : SecurityPermissions.fineKey(scope, normalized);
        if (matrix != null && fineKey != null
                && SecurityPermissions.isKnown(fineKey)) {
            if (groups.contains(EngineDefaults.PERMISSION_ADMIN)) {
                return decide(tenant, callerUserId, policyKey, fineKey,
                        resource, true, "admin bypass", auditDecision);
            }
            return decideMatrix(tenant, callerUserId, groups, policyKey,
                    fineKey, matrix, policy.get(), ctx, auditDecision);
        }
        AssignmentContext assignmentContext = new AssignmentContext(
                ctx.initiator(), ctx.assignee(), ctx.amount(null),
                java.util.Map.of(),
                ctx.variables() == null ? java.util.Map.of()
                        : ctx.variables());
        boolean legacyAllow = groups.contains(
                        EngineDefaults.PERMISSION_ADMIN)
                || allowed.stream().anyMatch(groups::contains)
                || targets.stream().anyMatch(target ->
                        assignmentTargets.subjectMatches(tenant,
                                callerUserId, groups, target,
                                assignmentContext));
        if (legacyAllow) {
            return decide(tenant, callerUserId, policyKey, normalized,
                    resource, true, "legacy group/target match",
                    auditDecision);
        }
        for (Rule rule : rules) {
            if (!rule.isDeny() && rule.appliesTo(normalized)
                    && abacEvaluator.matches(tenant, callerUserId, groups,
                            rule, ctx)) {
                return decide(tenant, callerUserId, policyKey, normalized,
                        resource, true, "allow rule matched", auditDecision);
            }
        }
        return decide(tenant, callerUserId, policyKey, normalized, resource,
                false, rules.isEmpty()
                        ? "no legacy group/target match"
                        : "no allow rule matched for action " + normalized,
                auditDecision);
    }

    /** True when every policy allows (view filtering; never throws 403). */
    public boolean allows(String tenantId, String callerUserId,
                          Set<String> callerGroups, Set<String> policyKeys,
                          String action, ResourceContext resource) {
        if (policyKeys == null || policyKeys.isEmpty()) {
            return noPolicyAllows(tenantId, callerUserId, action);
        }
        for (String policyKey : policyKeys) {
            try {
                if (!evaluate(tenantId, callerUserId, callerGroups,
                        policyKey, action, resource, false).allowed()) {
                    return false;
                }
            } catch (EngineException e) {
                return false;
            }
        }
        return true;
    }

    private Decision decide(String tenant, String callerUserId,
                            String policyKey, String action,
                            ResourceContext resource, boolean allowed,
                            String reason, boolean auditDecision) {
        if (auditDecision) {
            audit.record(tenant,
                    allowed ? AuditDefaults.ABAC : AuditDefaults.DENIED,
                    "abac." + action, callerUserId, resourceType(resource),
                    resourceId(resource),
                    allowed ? AuditDefaults.ALLOW : AuditDefaults.DENY,
                    "policy=" + policyKey + " " + reason);
        }
        return new Decision(allowed, policyKey, action, reason, false);
    }

    private static String resourceType(ResourceContext resource) {
        return resource == null ? "securityPolicy"
                : resource.resourceType();
    }

    private static String resourceId(ResourceContext resource) {
        return resource == null ? null : resource.resourceId();
    }


    // --- permission matrix ---

    private Decision decideMatrix(String tenant, String callerUserId,
                                  Set<String> groups, String policyKey,
                                  String fineKey,
                                  Map<String, Map<String, Boolean>> matrix,
                                  DesignSecurityPolicyEntity policy,
                                  ResourceContext ctx,
                                  boolean auditDecision) {
        Set<String> relations = relations(callerUserId, groups,
                ctx.owner(), ctx.assignee(), ctx.candidateUsers(),
                ctx.candidateGroups(), ctx.participants(), ctx.watchers(),
                ctx.initiator());
        if (!matrixAllows(matrix, fineKey, relations)) {
            return decide(tenant, callerUserId, policyKey, fineKey, ctx,
                    false, "matrix denies " + fineKey + " for relations "
                            + relations, auditDecision);
        }
        // Validate-in-parent: the corresponding permission must also
        // hold on the parent instance [inferred semantics]. No known
        // parent (standalone task / preview without parent) skips it.
        String category = SecurityPermissions.categoryOf(fineKey);
        boolean validateInParent = switch (category) {
            case "read" -> policy.isValidateReadInParent();
            case "delete" -> policy.isValidateDeleteInParent();
            default -> policy.isValidateWriteInParent();
        };
        if (validateInParent && ctx.parent() != null) {
            String parentKey = SecurityPermissions.parentKey(
                    ctx.parent().resourceType(), fineKey);
            Set<String> parentRelations = relations(callerUserId, groups,
                    ctx.parent().owner(), ctx.parent().assignee(),
                    ctx.parent().candidateUsers(),
                    ctx.parent().candidateGroups(),
                    ctx.parent().participants(), ctx.parent().watchers(),
                    ctx.parent().initiator());
            if (!matrixAllows(matrix, parentKey, parentRelations)) {
                return decide(tenant, callerUserId, policyKey, fineKey,
                        ctx, false, "matrix denies parent permission "
                                + parentKey + " for relations "
                                + parentRelations
                                + " (validate " + category
                                + " permission in parent)",
                        auditDecision);
            }
        }
        return decide(tenant, callerUserId, policyKey, fineKey, ctx, true,
                "matrix allows " + fineKey + " for relations " + relations,
                auditDecision);
    }

    private boolean matrixAllows(Map<String, Map<String, Boolean>> matrix,
                                 String permissionKey,
                                 Set<String> relations) {
        Map<String, Boolean> values = matrix.get(permissionKey);
        if (values == null) {
            return false;
        }
        return relations.stream()
                .anyMatch(relation -> Boolean.TRUE.equals(
                        values.get(relation)));
    }

    /**
     * Instance relations of the caller. The initiator counts as owner
     * when no explicit owner is set (case/process owner expression
     * absent) [own-decision]; candidate/participant/watcher match by
     * user or by group ("group:x" entries / candidate groups).
     */
    static Set<String> relations(String userId, Set<String> groups,
                                 String owner, String assignee,
                                 List<String> candidateUsers,
                                 List<String> candidateGroups,
                                 List<String> participants,
                                 List<String> watchers, String initiator) {
        Set<String> relations = new LinkedHashSet<>();
        if (userId == null || userId.isBlank()) {
            return relations;
        }
        String effectiveOwner = owner == null || owner.isBlank()
                ? initiator : owner;
        if (userId.equals(effectiveOwner)) {
            relations.add(SecurityPermissions.OWNER);
        }
        if (userId.equals(assignee)) {
            relations.add(SecurityPermissions.ASSIGNEE);
        }
        if (containsUserOrGroup(candidateUsers, candidateGroups, userId,
                groups)) {
            relations.add(SecurityPermissions.CANDIDATE);
        }
        if (containsUserOrGroup(participants, List.of(), userId, groups)) {
            relations.add(SecurityPermissions.PARTICIPANT);
        }
        if (containsUserOrGroup(watchers, List.of(), userId, groups)) {
            relations.add(SecurityPermissions.WATCHER);
        }
        return relations;
    }

    private static boolean containsUserOrGroup(List<String> users,
                                               List<String> groupIds,
                                               String userId,
                                               Set<String> groups) {
        if (users != null) {
            for (String entry : users) {
                if (userId.equals(entry)) {
                    return true;
                }
                if (entry != null && entry.startsWith("group:")
                        && groups != null
                        && groups.contains(entry.substring(6))) {
                    return true;
                }
            }
        }
        return groupIds != null && groups != null
                && groupIds.stream().anyMatch(groups::contains);
    }

    /** Coarse ABAC action a fine key falls back to on legacy policies. */
    private static String coarseOf(String permissionKey) {
        String suffix = SecurityPermissions.suffixOf(permissionKey);
        if (suffix == null) {
            return "view";
        }
        if (suffix.equals("view") || suffix.endsWith(".view")) {
            return "view";
        }
        if (suffix.startsWith("document.")) {
            return "document";
        }
        if (suffix.startsWith("comment.")) {
            return "comment";
        }
        if (suffix.equals("claim") || suffix.equals("change-assignee")) {
            return "assign";
        }
        if (suffix.equals("complete")) {
            return "complete";
        }
        return "edit";
    }

    private boolean flag(JsonNode body,
                         java.util.Optional<DesignSecurityPolicyEntity> previous,
                         String observedName, String shortName,
                         java.util.function.Predicate<
                                 DesignSecurityPolicyEntity> getter) {
        if (body != null && body.hasNonNull(observedName)) {
            return body.get(observedName).asBoolean(false);
        }
        if (body != null && body.hasNonNull(shortName)) {
            return body.get(shortName).asBoolean(false);
        }
        return previous.map(getter::test).orElse(false);
    }

    /**
     * Parses + validates permissionMappings (observed array shape, or
     * a {key: {relation: bool}} map) into the normalized stored array
     * in catalog order with all five relations present. Null/empty
     * clears the matrix. Unknown permission keys or relations are
     * rejected so a typo cannot silently grant or deny.
     */
    private JsonNode parseMatrix(JsonNode node) {
        if (node == null || node.isNull()
                || (node.isArray() && node.isEmpty())
                || (node.isObject() && node.isEmpty())) {
            return null;
        }
        Map<String, Map<String, Boolean>> values = new LinkedHashMap<>();
        Map<String, String> labels = new LinkedHashMap<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                String key = text(item, "key");
                JsonNode definition = item == null ? null
                        : item.get("definition");
                JsonNode permissionValues = definition == null ? null
                        : definition.get("permissionValues");
                if (permissionValues == null && item != null) {
                    permissionValues = item.get("permissionValues");
                }
                putMatrixEntry(values, labels, key,
                        definition == null ? null
                                : text(definition, "label"),
                        permissionValues);
            }
        } else if (node.isObject()) {
            node.properties().forEach(entry -> putMatrixEntry(values,
                    labels, entry.getKey(), null, entry.getValue()));
        } else {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'permissionMappings' must be an array of "
                            + "{key, definition:{label, permissionValues}}");
        }
        ArrayNode normalized = objectMapper.createArrayNode();
        for (String key : SecurityPermissions.ALL) {
            Map<String, Boolean> entry = values.get(key);
            if (entry == null) {
                continue;
            }
            ObjectNode item = normalized.addObject();
            item.put("key", key);
            ObjectNode definition = item.putObject("definition");
            definition.put("label", labels.getOrDefault(key,
                    SecurityPermissions.labelOf(key)));
            ObjectNode permissionValues =
                    definition.putObject("permissionValues");
            for (String relation : SecurityPermissions.RELATIONS) {
                permissionValues.put(relation,
                        Boolean.TRUE.equals(entry.get(relation)));
            }
        }
        return normalized;
    }

    private void putMatrixEntry(Map<String, Map<String, Boolean>> values,
                                Map<String, String> labels, String key,
                                String label, JsonNode permissionValues) {
        if (!SecurityPermissions.isKnown(key)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown permission key '" + key
                            + "' in permissionMappings");
        }
        if (values.containsKey(key)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Duplicate permission key '" + key
                            + "' in permissionMappings");
        }
        if (permissionValues == null || !permissionValues.isObject()) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "permissionMappings entry '" + key
                            + "' needs permissionValues");
        }
        Map<String, Boolean> entry = new LinkedHashMap<>();
        permissionValues.properties().forEach(field -> {
            if (!SecurityPermissions.RELATIONS.contains(field.getKey())) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Unknown relation '" + field.getKey()
                                + "' in permissionMappings '" + key + "'");
            }
            if (!field.getValue().isBoolean()) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "permissionValues." + field.getKey() + " of '"
                                + key + "' must be a boolean");
            }
            entry.put(field.getKey(), field.getValue().asBoolean());
        });
        values.put(key, entry);
        if (label != null && !label.isBlank()) {
            labels.put(key, label);
        }
    }

    private JsonNode readMatrix(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Stored matrix as key -> relation -> granted; null when absent. */
    private Map<String, Map<String, Boolean>> matrixValues(String json) {
        JsonNode node = readMatrix(json);
        if (node == null || !node.isArray() || node.isEmpty()) {
            return null;
        }
        Map<String, Map<String, Boolean>> values = new LinkedHashMap<>();
        for (JsonNode item : node) {
            String key = text(item, "key");
            JsonNode permissionValues = item.path("definition")
                    .path("permissionValues");
            if (key == null || !permissionValues.isObject()) {
                continue;
            }
            Map<String, Boolean> entry = new LinkedHashMap<>();
            for (String relation : SecurityPermissions.RELATIONS) {
                entry.put(relation,
                        permissionValues.path(relation).asBoolean(false));
            }
            values.put(key, entry);
        }
        return values.isEmpty() ? null : values;
    }

    /**
     * Clean-room default policy seed: the default matrix (view broad,
     * edit/delete narrow) with no legacy groups, so referencing it
     * behaves by instance relation and starting a case is not blocked
     * (start has no fine key). Seeded once per tenant; the soft-delete
     * row keeps a deleted seed deleted.
     */
    private void ensureSeed(String tenant) {
        if (policies.findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                tenant, SEED_KEY).isPresent()) {
            return;
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.put("key", SEED_KEY);
        body.put("name", SEED_NAME);
        ArrayNode mappings = body.putArray("permissionMappings");
        SecurityPermissions.defaultMatrix().forEach((key, values) -> {
            ObjectNode item = mappings.addObject();
            item.put("key", key);
            ObjectNode definition = item.putObject("definition");
            definition.put("label", SecurityPermissions.labelOf(key));
            ObjectNode permissionValues =
                    definition.putObject("permissionValues");
            values.forEach(permissionValues::put);
        });
        save(tenant, body, null);
    }

    private void validateRules(String tenant, List<Rule> rules) {
        List<AssignmentTarget> subjects = new ArrayList<>();
        for (Rule rule : rules) {
            if (!rule.hasCondition()) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "ABAC rule needs a subject, relation, orgUnit, "
                                + "position, authority or sod condition");
            }
            if (rule.actions() != null) {
                for (String action : rule.actions()) {
                    if (!"*".equals(action) && !AbacModels.ACTIONS.contains(
                            AbacModels.normalizeAction(action))) {
                        throw new DesignException(ErrorCodes.INVALID, 400,
                                "Unknown ABAC action '" + action + "'");
                    }
                }
            }
            if (rule.relation() != null && !rule.relation().isBlank()
                    && !AbacModels.RELATIONS.contains(rule.relation().trim())) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Unknown ABAC relation '" + rule.relation() + "'");
            }
            if (rule.subject() != null) {
                subjects.add(rule.subject());
            }
        }
        if (!subjects.isEmpty()) {
            var validation = assignmentTargets.validate(tenant, subjects);
            if (!validation.valid()) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Invalid ABAC rule subjects: "
                                + validation.problems().stream()
                                        .filter(problem -> "error".equals(
                                                problem.severity()))
                                        .map(problem -> problem.message())
                                        .reduce((a, b) -> a + "; " + b)
                                        .orElse(""));
            }
        }
    }

    /**
     * Parses {@code rules:[...]}; also accepts the editor's legacy rule
     * shape {@code {action, target}} (single action + subject target).
     */
    private List<Rule> parseRules(JsonNode body) {
        List<Rule> rules = new ArrayList<>();
        if (body == null) {
            return rules;
        }
        JsonNode node = body.get("rules");
        if (node != null && node.isArray()) {
            node.forEach(item -> {
                Rule rule = parseRule(item);
                if (rule != null) {
                    rules.add(rule);
                }
            });
        }
        return rules;
    }

    private Rule parseRule(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        try {
            if (item.hasNonNull("action") && !item.hasNonNull("actions")
                    && (item.hasNonNull("target")
                            || item.hasNonNull("assignmentTarget"))) {
                AssignmentTarget subject = assignmentTargets.parseTarget(
                        item.hasNonNull("target") ? item.get("target")
                                : item.get("assignmentTarget"));
                return new Rule(text(item, "effect"),
                        List.of(item.get("action").asText()), subject,
                        text(item, "relation"), text(item, "orgUnit"),
                        text(item, "position"),
                        text(item, "amountVariable"), decimal(item, "amount"),
                        bool(item, "sod"), bool(item, "authority"));
            }
            Rule rule = objectMapper.treeToValue(item, Rule.class);
            if (rule.subject() == null && item.hasNonNull("target")) {
                rule = new Rule(rule.effect(), rule.actions(),
                        assignmentTargets.parseTarget(item.get("target")),
                        rule.relation(), rule.orgUnit(), rule.position(),
                        rule.amountVariable(), rule.amount(), rule.sod(),
                        rule.authority());
            }
            return rule;
        } catch (Exception e) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Invalid ABAC rule: " + e.getMessage());
        }
    }

    private List<Rule> parseRulesJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Rule> rules = new ArrayList<>();
            objectMapper.readTree(json).forEach(item -> {
                Rule rule = parseRule(item);
                if (rule != null) {
                    rules.add(rule);
                }
            });
            return rules;
        } catch (DesignException e) {
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static java.math.BigDecimal decimal(JsonNode node, String field) {
        return node.hasNonNull(field) && node.get(field).isNumber()
                ? node.get(field).decimalValue() : null;
    }

    private static Boolean bool(JsonNode node, String field) {
        return node.hasNonNull(field) && node.get(field).isBoolean()
                ? node.get(field).booleanValue() : null;
    }

    private List<String> parseGroups(JsonNode node) {
        Set<String> groups = new LinkedHashSet<>();
        if (node != null && node.isArray()) {
            node.forEach(item -> {
                if (item.isString() && !item.asText().isBlank()) {
                    groups.add(item.asText().trim());
                }
            });
        } else if (node != null && node.isString()) {
            groups.addAll(parseGroupsText(node.asText()));
        }
        return new ArrayList<>(groups);
    }

    private List<String> parseGroupsText(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Set<String> groups = new LinkedHashSet<>();
        for (String group : text.split(",")) {
            if (!group.isBlank()) {
                groups.add(group.trim());
            }
        }
        return new ArrayList<>(groups);
    }

    private List<AssignmentTarget> parseTargets(JsonNode body) {
        List<AssignmentTarget> targets = new ArrayList<>();
        if (body == null) {
            return targets;
        }
        JsonNode many = body.get("assignmentTargets");
        if (many != null && many.isArray()) {
            many.forEach(item -> {
                AssignmentTarget target = assignmentTargets.parseTarget(item);
                if (target != null) {
                    targets.add(target);
                }
            });
        }
        AssignmentTarget single =
                assignmentTargets.parseTarget(body.get("assignmentTarget"));
        if (single != null) {
            targets.add(single);
        }
        return targets;
    }

    private List<AssignmentTarget> parseTargetsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<AssignmentTarget> targets = new ArrayList<>();
            objectMapper.readTree(json).forEach(item -> {
                AssignmentTarget target = assignmentTargets.parseTarget(item);
                if (target != null) {
                    targets.add(target);
                }
            });
            return targets;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Policy view(String tenant, DesignSecurityPolicyEntity e) {
        return new Policy(e.getPolicyKey(), e.getTenantId(), e.getVersion(),
                parseGroupsText(e.getAllowedGroups()),
                parseTargetsJson(e.getAssignmentTargetsJson()),
                parseRulesJson(e.getRulesJson()),
                e.getUpdatedAt().toString(),
                e.getName() == null || e.getName().isBlank()
                        ? e.getPolicyKey() : e.getName(),
                readMatrix(e.getPermissionMappingsJson()),
                e.isValidateReadInParent(), e.isValidateWriteInParent(),
                e.isValidateDeleteInParent(),
                references.usageCount(tenant, ModelTypes.SECURITY,
                        e.getPolicyKey()));
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
