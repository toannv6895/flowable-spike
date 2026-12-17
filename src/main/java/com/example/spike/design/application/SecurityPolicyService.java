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
                         String updatedAt) {
    }

    private final DesignSecurityPolicyRepository policies;
    private final AssignmentTargetService assignmentTargets;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SecurityPolicyService(DesignSecurityPolicyRepository policies,
                                 AssignmentTargetService assignmentTargets) {
        this.policies = policies;
        this.assignmentTargets = assignmentTargets;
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
        if (allowedGroups.isEmpty() && targets.isEmpty()) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'allowedGroups' must name at least one group, "
                            + "or 'assignmentTargets' at least one target");
        }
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
        return view(policies.save(entity));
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
     * A policy with targets is enforced against a declared user even when
     * no groups are declared (the dev/system bypass only covers policies
     * without targets, or a caller with neither user nor groups).
     */
    public List<String> enforce(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                Set<String> policyKeys, String action) {
        List<String> warnings = new ArrayList<>();
        if (policyKeys == null || policyKeys.isEmpty()) {
            return warnings;
        }
        Set<String> groups = callerGroups == null ? Set.of() : callerGroups;
        for (String policyKey : policyKeys) {
            var policy = policies
                    .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                            tenant(tenantId), policyKey);
            if (policy.isEmpty()) {
                throw new ModelingException(
                        ErrorCodes.SECURITY_POLICY_UNDEFINED, 422,
                        "Security policy '" + policyKey + "' has no "
                                + "definition in tenant '"
                                + tenant(tenantId) + "'; " + action
                                + " is blocked until the policy is "
                                + "defined (POST /api/design/"
                                + "security-policies)");
            }
            List<String> allowed = parseGroupsText(policy.get().getAllowedGroups());
            List<AssignmentTarget> targets =
                    parseTargetsJson(policy.get().getAssignmentTargetsJson());
            boolean devBypass = groups.isEmpty()
                    && (targets.isEmpty() || callerUserId == null
                            || callerUserId.isBlank());
            if (devBypass) {
                warnings.add("Security policy '" + policyKey + "' not "
                        + "enforced for " + action + ": caller declared no "
                        + "groups (dev/system mode)");
                continue;
            }
            if (groups.contains(ModelingDefaults.PERMISSION_ADMIN)
                    || allowed.stream().anyMatch(groups::contains)
                    || targets.stream().anyMatch(target ->
                            assignmentTargets.subjectMatches(tenant(tenantId),
                                    callerUserId, groups, target,
                                    AssignmentContext.empty()))) {
                continue;
            }
            throw new ModelingException(
                    com.example.spike.modeling.domain.ErrorCodes
                            .SECURITY_POLICY_FORBIDDEN, 403,
                    "Security policy '" + policyKey + "' does not allow "
                            + action + " for user " + callerUserId
                            + " groups " + groups
                            + "; allowed groups: " + allowed
                            + "; assignment targets: " + targets);
        }
        return warnings;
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
                e.getUpdatedAt().toString());
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
