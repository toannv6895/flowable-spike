package com.example.spike.design.application;

import java.util.List;
import java.util.Set;

import com.example.spike.form.api.SecurityPolicyPort;
import com.example.spike.security.abac.AbacModels;
import org.springframework.stereotype.Component;

/**
 * Adapter for form's {@link SecurityPolicyPort}: maps the port DTO
 * back to the ABAC resource context field for field (null/empty
 * distinctions and list references preserved) and delegates.
 * Exceptions propagate unwrapped (403 denial, 422 undefined policy);
 * dev-bypass warnings are returned. No transaction annotation of
 * its own.
 */
@Component
public class SecurityPolicyAdapter implements SecurityPolicyPort {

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
