package com.example.spike.security.abac;

import java.util.List;
import java.util.Set;

import com.example.spike.engineshared.api.AbacPort;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.AbacModels.ParentContext;
import com.example.spike.security.api.AbacModels.ResourceContext;
import com.example.spike.security.api.SecurityPolicies;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link AbacPort} (step 7c, cluster C):
 * the security file that references the port. The resource
 * context is built by the same {@link AbacAccess} service core
 * called before and converted field for field (null/empty
 * distinctions and collection references preserved, parent
 * included); enforce delegates verbatim to
 * {@link SecurityPolicies} — no catch, no fail-open/closed
 * substitution, no transaction annotation of its own, so the
 * audit side-effect inside evaluation stays atomic with
 * enforce exactly as before.
 */
@Component
public class AbacPortAdapter implements AbacPort {

    private final AbacAccess abacAccess;
    private final SecurityPolicies securityPolicies;

    public AbacPortAdapter(AbacAccess abacAccess,
                           SecurityPolicies securityPolicies) {
        this.abacAccess = abacAccess;
        this.securityPolicies = securityPolicies;
    }

    @Override
    public AbacResource forTask(String tenant, Task task, boolean cmmn) {
        return toPort(abacAccess.forTask(tenant, task, cmmn));
    }

    @Override
    public AbacResource forCase(String tenant, CaseInstance instance) {
        return toPort(abacAccess.forCase(tenant, instance));
    }

    @Override
    public List<String> enforce(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                Set<String> policyKeys, String action) {
        return securityPolicies.enforce(tenantId, callerUserId,
                callerGroups, policyKeys, action);
    }

    @Override
    public List<String> enforce(String tenantId, String callerUserId,
                                Set<String> callerGroups,
                                Set<String> policyKeys, String action,
                                AbacResource resource) {
        return securityPolicies.enforce(tenantId, callerUserId,
                callerGroups, policyKeys, action,
                toContext(resource));
    }

    private static AbacResource toPort(ResourceContext resource) {
        if (resource == null) {
            return null;
        }
        ParentContext parent = resource.parent();
        return new AbacResource(resource.resourceType(),
                resource.resourceId(), resource.definitionKey(),
                resource.owner(), resource.assignee(),
                resource.candidateUsers(), resource.candidateGroups(),
                resource.participants(), resource.watchers(),
                resource.initiator(), resource.variables(),
                resource.policyKeys(),
                parent == null ? null : new Parent(parent.resourceType(),
                        parent.resourceId(), parent.owner(),
                        parent.assignee(), parent.candidateUsers(),
                        parent.candidateGroups(), parent.participants(),
                        parent.watchers(), parent.initiator()));
    }

    private static ResourceContext toContext(AbacResource resource) {
        if (resource == null) {
            return null;
        }
        Parent parent = resource.parent();
        return new ResourceContext(resource.resourceType(),
                resource.resourceId(), resource.definitionKey(),
                resource.owner(), resource.assignee(),
                resource.candidateUsers(), resource.candidateGroups(),
                resource.participants(), resource.watchers(),
                resource.initiator(), resource.variables(),
                resource.policyKeys(),
                parent == null ? null : new ParentContext(
                        parent.resourceType(), parent.resourceId(),
                        parent.owner(), parent.assignee(),
                        parent.candidateUsers(), parent.candidateGroups(),
                        parent.participants(), parent.watchers(),
                        parent.initiator()));
    }
}
