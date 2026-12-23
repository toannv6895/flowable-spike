package com.example.spike.engineshared.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.task.api.Task;

/**
 * Driven port (step 7c outbound inversion): the engine runtimes
 * enforce security policies / ABAC without depending on the
 * platform security module or the design policy registry. Only
 * the owning module (modeling) and the adapter module (security)
 * may reference this port; ArchitectureRatchetTest enforces the
 * allowlist. Home is {@code engineshared.api}; step 7d
 * moves this port to {@code engineshared.api} unchanged.
 *
 * <p>Semantics are exactly the wrapped contracts': the resource
 * context is built by the adapter from the live task/case (the
 * same builder core called before), {@link AbacResource} carries
 * every field of that context (including definitionKey, parent
 * and variables) with null/empty distinctions and list/map/set
 * references preserved, and enforce delegates to the policy
 * registry unchanged — denial and undefined-policy failures keep
 * their exception type, error code and status, dev-bypass
 * warnings are returned in order, and the audit side-effect
 * inside evaluation stays atomic with enforce (no transaction
 * split is introduced here). The tenant is passed verbatim; it
 * comes from the caller's authenticated context, never from a
 * payload. A missing adapter bean fails Spring startup (the
 * runtimes require this port); there is no fail-open mode.
 *
 * <p>No {@code evaluate} method: no core consumer measured at
 * 7c calls it, so the port does not grant it (least privilege,
 * step 7b precedent).
 */
public interface AbacPort {

    /** Parent instance relations, field for field. */
    record Parent(String resourceType, String resourceId, String owner,
                  String assignee, List<String> candidateUsers,
                  List<String> candidateGroups, List<String> participants,
                  List<String> watchers, String initiator) {
    }

    /** Instance relations + variables a policy evaluates against. */
    record AbacResource(String resourceType, String resourceId,
                        String definitionKey, String owner,
                        String assignee,
                        List<String> candidateUsers,
                        List<String> candidateGroups,
                        List<String> participants,
                        List<String> watchers, String initiator,
                        Map<String, Object> variables,
                        Set<String> policyKeys,
                        Parent parent) {
    }

    /** Resource context for a BPMN or CMMN task, as built today. */
    AbacResource forTask(String tenant, Task task, boolean cmmn);

    /** Resource context for a case instance, as built today. */
    AbacResource forCase(String tenant, CaseInstance instance);

    /**
     * Enforce the named policies for an action without an
     * instance resource (process/case start, case view/terminate).
     * Returns dev-bypass warnings; denial throws.
     */
    List<String> enforce(String tenantId, String callerUserId,
                         Set<String> callerGroups,
                         Set<String> policyKeys, String action);

    /**
     * Enforce the named policies against the instance resource
     * (task complete, case plan-item actions). Returns dev-bypass
     * warnings; denial throws.
     */
    List<String> enforce(String tenantId, String callerUserId,
                         Set<String> callerGroups,
                         Set<String> policyKeys, String action,
                         AbacResource resource);
}
