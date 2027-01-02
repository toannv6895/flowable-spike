package com.example.spike.security.api;

import java.util.List;
import java.util.Set;

import com.example.spike.security.api.AbacModels.Decision;
import com.example.spike.security.api.AbacModels.ResourceContext;

/**
 * Security-policy enforcement contract (step 6a), owned by security
 * and implemented by the design policy registry behind an adapter.
 * Method list is exactly the surface existing consumers call
 * (allowsPermission/enforcePermission/permissionsFor/enforce, plus
 * evaluate/evaluatePermission for the design surface); the registry
 * CRUD/model surface is not exposed here.
 *
 * <p>Exceptions propagate verbatim from the registry: undefined
 * policy fails closed (422), denial is 403, unknown fine permission
 * is 400 — same types, codes and statuses as before the move; no
 * translation and no widening. Consumer allowlist is frozen in the
 * architecture ratchet (PORT_CONSUMERS).
 */
public interface SecurityPolicies {

    List<String> enforce(String tenantId, Set<String> callerGroups,
                         Set<String> policyKeys, String action);

    List<String> enforce(String tenantId, String callerUserId,
                         Set<String> callerGroups,
                         Set<String> policyKeys, String action);

    List<String> enforce(String tenantId, String callerUserId,
                         Set<String> callerGroups,
                         Set<String> policyKeys, String action,
                         ResourceContext resource);

    Decision evaluate(String tenantId, String callerUserId,
                      Set<String> callerGroups, String policyKey,
                      String action, ResourceContext resource,
                      boolean auditDecision);

    Decision evaluatePermission(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                String policyKey,
                                String permissionKey,
                                ResourceContext resource,
                                boolean auditDecision);

    List<String> enforcePermission(String tenantId,
                                   String callerUserId,
                                   Set<String> callerGroups,
                                   Set<String> policyKeys,
                                   String permissionKey,
                                   ResourceContext resource);

    boolean allowsPermission(String tenantId, String callerUserId,
                             Set<String> callerGroups,
                             Set<String> policyKeys,
                             String permissionKey,
                             ResourceContext resource);

    List<String> permissionsFor(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                Set<String> policyKeys, String scope,
                                ResourceContext resource);

    /**
     * Q1 ABAC fail-closed: decision for a resource with NO security
     * policy key. Real implementation: mode
     * {@code spike.abac.no-policy.mode=warn} (default) allows but
     * logs + counts every would-deny so impact can be inventoried;
     * {@code enforce} denies. Default here is allow only so legacy
     * test doubles keep compiling/behaving; the production adapter
     * overrides it.
     */
    default boolean noPolicyAllows(String tenantId, String callerUserId,
                                   String action) {
        return true;
    }
}
