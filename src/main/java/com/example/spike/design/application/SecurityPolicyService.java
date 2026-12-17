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
import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyEntity;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyRepository;
import com.example.spike.modeling.domain.ModelingDefaults;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.security.abac.AbacEvaluator;
import com.example.spike.security.abac.AbacModels;
import com.example.spike.security.abac.AbacModels.Decision;
import com.example.spike.security.abac.AbacModels.ResourceContext;
import com.example.spike.security.abac.AbacModels.Rule;
import com.example.spike.modeling.domain.ModelingException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * for everyone (including admin and the dev/system caller) until the
 * policy is defined — a dangling reference must never silently mean
 * "unrestricted". The one remaining dev allowance: in dev-header mode
 * a caller with no declared groups is the internal/system dev caller
 * and passes a defined policy with a warning; in oidc mode the bridge
 * always declares groups (sentinel when the token has none), so that
 * allowance cannot trigger there.
 */
@Service
public class SecurityPolicyService {

    public record Policy(String key, String tenantId, int version,
                         List<String> allowedGroups,
                         List<AssignmentTarget> assignmentTargets,
                         List<Rule> rules,
                         String updatedAt) {
    }

    private final DesignSecurityPolicyRepository policies;
    private final AssignmentTargetService assignmentTargets;
    private final AbacEvaluator abacEvaluator;
    private final UnifiedAuditService audit;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SecurityPolicyService(DesignSecurityPolicyRepository policies,
                                 AssignmentTargetService assignmentTargets,
                                 AbacEvaluator abacEvaluator,
                                 UnifiedAuditService audit) {
        this.policies = policies;
        this.assignmentTargets = assignmentTargets;
        this.abacEvaluator = abacEvaluator;
        this.audit = audit;
    }

    public List<Policy> list(String tenantId) {
        Map<String, Policy> latest = new LinkedHashMap<>();
        for (DesignSecurityPolicyEntity row : policies
                .findByTenantIdOrderByPolicyKeyAscVersionDesc(tenant(tenantId))) {
            latest.putIfAbsent(row.getPolicyKey(), view(row));
        }
        return new ArrayList<>(latest.values());
    }

    public Policy getRequired(String tenantId, String key) {
        return policies.findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                        tenant(tenantId), key)
                .map(this::view)
                .orElseThrow(() -> new DesignException(ErrorCodes.NOT_FOUND, 404,
                        "Security policy '" + key + "' not found"));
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
        List<String> allowedGroups = parseGroups(body == null ? null
                : body.get("allowedGroups"));
        List<AssignmentTarget> targets = parseTargets(body);
        List<Rule> rules = parseRules(body);
        if (allowedGroups.isEmpty() && targets.isEmpty() && rules.isEmpty()) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'allowedGroups' must name at least one group, "
                            + "'assignmentTargets' at least one target, "
                            + "or 'rules' at least one ABAC rule");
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
        entity.setAssignmentTargetsJson(targets.isEmpty() ? null
                : objectMapper.writeValueAsString(targets));
        entity.setRulesJson(rules.isEmpty() ? null
                : objectMapper.writeValueAsString(rules));
        Policy saved = view(policies.save(entity));
        audit.record(tenant, AuditDefaults.CONFIG, "security-policy.save",
                actor, "securityPolicy", key, AuditDefaults.SUCCESS,
                "version=" + saved.version() + " groups="
                        + allowedGroups.size() + " targets=" + targets.size()
                        + " rules=" + rules.size());
        return saved;
    }

    /**
     * Enforces every referenced policy for one runtime action. Returns
     * warnings (dev-mode bypass of a defined policy only); throws 422
     * {@code DESIGN_SECURITY_POLICY_UNDEFINED} when a referenced policy
     * has no definition in this tenant, and 403 when a defined policy
     * does not allow the caller's declared groups.
     */
    public List<String> enforce(String tenantId, Set<String> callerGroups,
                                Set<String> policyKeys, String action) {
        return enforce(tenantId, null, callerGroups, policyKeys, action);
    }

    /**
     * As {@link #enforce(String, Set, Set, String)} plus the caller user:
     * matching one of a policy's assignmentTargets also allows the action.
     * A policy with targets/rules is enforced against a declared user even
     * when no groups are declared (the dev/system bypass only covers
     * legacy-group policies, or a caller with neither user nor groups).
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
            return warnings;
        }
        for (String policyKey : policyKeys) {
            Decision decision = evaluate(tenantId, callerUserId,
                    callerGroups, policyKey, action, resource, true);
            if (decision.devBypass()) {
                warnings.add("Security policy '" + policyKey + "' not "
                        + "enforced for " + action + ": caller declared no "
                        + "groups (dev/system mode)");
                continue;
            }
            if (!decision.allowed()) {
                throw new ModelingException(
                        com.example.spike.modeling.domain.ErrorCodes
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
        String tenant = tenant(tenantId);
        String normalized = AbacModels.normalizeAction(action);
        Set<String> groups = callerGroups == null ? Set.of() : callerGroups;
        var policy = policies
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(tenant,
                        policyKey);
        if (policy.isEmpty()) {
            if (auditDecision) {
                audit.record(tenant, AuditDefaults.DENIED,
                        "abac." + normalized, callerUserId,
                        resourceType(resource), resourceId(resource),
                        AuditDefaults.DENY,
                        "policy=" + policyKey + " undefined");
            }
            throw new ModelingException(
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
        boolean hasSubjectRules = !targets.isEmpty() || !rules.isEmpty();
        boolean devBypass = groups.isEmpty()
                && (!hasSubjectRules || callerUserId == null
                        || callerUserId.isBlank());
        if (devBypass) {
            return new Decision(true, policyKey, normalized,
                    "dev/system bypass", true);
        }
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
        AssignmentContext assignmentContext = new AssignmentContext(
                ctx.initiator(), ctx.assignee(), ctx.amount(null),
                java.util.Map.of(),
                ctx.variables() == null ? java.util.Map.of()
                        : ctx.variables());
        boolean legacyAllow = groups.contains(
                        ModelingDefaults.PERMISSION_ADMIN)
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
            return true;
        }
        for (String policyKey : policyKeys) {
            try {
                if (!evaluate(tenantId, callerUserId, callerGroups,
                        policyKey, action, resource, false).allowed()) {
                    return false;
                }
            } catch (ModelingException e) {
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

    private Policy view(DesignSecurityPolicyEntity e) {
        return new Policy(e.getPolicyKey(), e.getTenantId(), e.getVersion(),
                parseGroupsText(e.getAllowedGroups()),
                parseTargetsJson(e.getAssignmentTargetsJson()),
                parseRulesJson(e.getRulesJson()),
                e.getUpdatedAt().toString());
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
