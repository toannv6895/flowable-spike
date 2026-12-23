package com.example.spike.engineshared.api;

import java.util.Map;

import org.flowable.task.api.Task;

/**
 * Driven port (step 7c outbound inversion): task completion
 * enforces approval authority / segregation of duties without
 * depending on the platform assignment module. Only the owning
 * module (modeling) and the adapter module (assignment) may
 * reference this port; ArchitectureRatchetTest enforces the
 * allowlist. Home is {@code engineshared.api}; step 7d
 * moves this port to {@code engineshared.api} unchanged.
 *
 * <p>The signature is the wrapped contract verbatim, live
 * {@link Task} included: enforcement reads existing instance
 * variables, the modeled sr:reference and the initiator from
 * the engine through that task, so a field-only DTO would force
 * a re-query and could decide on different state than the task
 * the caller just tenant-checked. Ordering is the caller's
 * (ABAC first, authority second, completion last) and is not
 * changed here; denial keeps its exception type, error code,
 * status and message, and every enforced check is audited by
 * the adapter's service exactly as before. Inert unless the
 * task opts in. The tenant is passed verbatim.
 */
public interface AuthorityPort {

    void enforceComplete(String tenantId, Task task, boolean cmmn,
                         String completer,
                         Map<String, Object> submittedVariables);
}
