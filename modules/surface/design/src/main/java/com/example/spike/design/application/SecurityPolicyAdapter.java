package com.example.spike.design.application;

import java.util.List;
import java.util.Set;

import com.example.spike.form.api.SecurityPolicyPort;
import com.example.spike.security.api.AbacModels;
import org.springframework.stereotype.Component;
import com.example.spike.security.api.SecurityPolicies;

/**
 * Adapter for form's {@link SecurityPolicyPort}: maps the port DTO
 * back to the ABAC resource context field for field (null/empty
 * distinctions and list references preserved) and delegates.
 * Exceptions propagate unwrapped (403 denial, 422 undefined policy);
 * enforcement warnings are returned (none since the P0 dev-bypass
 * removal). No transaction annotation of its own.
 */
@Component
public class SecurityPolicyAdapter
        implements SecurityPolicyPort, SecurityPolicies {

    private final SecurityPolicyService securityPolicies;

    public SecurityPolicyAdapter(SecurityPolicyService securityPolicies) {
        this.securityPolicies = securityPolicies;
    }

    @Override
    public List<String> enforce(String tenantId, String actor,
                                Set<String> groups, Set<String> policyKeys,
                                String action, Resource resource) {
        return securityPolicies.enforce(tenantId, actor, groups, policyKeys,
                action, toResourceContext(resource));
    }


    // SecurityPolicies: verbatim delegation to the registry.
    @Override
    public java.util.List<String> enforce(String tenantId,
            java.util.Set<String> callerGroups,
            java.util.Set<String> policyKeys, String action) {
        return securityPolicies.enforce(tenantId, callerGroups,
                policyKeys, action);
    }

    @Override
    public java.util.List<String> enforce(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            java.util.Set<String> policyKeys, String action) {
        return securityPolicies.enforce(tenantId, callerUserId,
                callerGroups, policyKeys, action);
    }

    @Override
    public java.util.List<String> enforce(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            java.util.Set<String> policyKeys, String action,
            AbacModels.ResourceContext resource) {
        return securityPolicies.enforce(tenantId, callerUserId,
                callerGroups, policyKeys, action, resource);
    }

    @Override
    public AbacModels.Decision evaluate(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            String policyKey, String action,
            AbacModels.ResourceContext resource,
            boolean auditDecision) {
        return securityPolicies.evaluate(tenantId, callerUserId,
                callerGroups, policyKey, action, resource,
                auditDecision);
    }

    @Override
    public AbacModels.Decision evaluatePermission(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            String policyKey, String permissionKey,
            AbacModels.ResourceContext resource,
            boolean auditDecision) {
        return securityPolicies.evaluatePermission(tenantId,
                callerUserId, callerGroups, policyKey, permissionKey,
                resource, auditDecision);
    }

    @Override
    public java.util.List<String> enforcePermission(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            java.util.Set<String> policyKeys, String permissionKey,
            AbacModels.ResourceContext resource) {
        return securityPolicies.enforcePermission(tenantId,
                callerUserId, callerGroups, policyKeys, permissionKey,
                resource);
    }

    @Override
    public boolean allowsPermission(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            java.util.Set<String> policyKeys, String permissionKey,
            AbacModels.ResourceContext resource) {
        return securityPolicies.allowsPermission(tenantId,
                callerUserId, callerGroups, policyKeys, permissionKey,
                resource);
    }

    @Override
    public java.util.List<String> permissionsFor(String tenantId,
            String callerUserId, java.util.Set<String> callerGroups,
            java.util.Set<String> policyKeys, String scope,
            AbacModels.ResourceContext resource) {
        return securityPolicies.permissionsFor(tenantId, callerUserId,
                callerGroups, policyKeys, scope, resource);
    }

    @Override
    public boolean noPolicyAllows(String tenantId, String callerUserId,
                                  String action) {
        return securityPolicies.noPolicyAllows(tenantId, callerUserId,
                action);
    }

    private AbacModels.ResourceContext toResourceContext(Resource resource) {
        if (resource == null) {
            return null;
        }
        Parent parent = resource.parent();
        return new AbacModels.ResourceContext(resource.resourceType(),
                resource.resourceId(), resource.definitionKey(),
                resource.owner(), resource.assignee(),
                resource.candidateUsers(), resource.candidateGroups(),
                resource.participants(), resource.watchers(),
                resource.initiator(), resource.variables(),
                resource.policyKeys(),
                parent == null ? null : new AbacModels.ParentContext(
                        parent.resourceType(), parent.resourceId(),
                        parent.owner(), parent.assignee(),
                        parent.candidateUsers(), parent.candidateGroups(),
                        parent.participants(), parent.watchers(),
                        parent.initiator()));
    }
}
