package com.example.spike.form.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Driven port (step 4): form enforces security policies before task
 * submit/view without depending on design. Only the owning module
 * (form) and the adapter module (design) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist.
 *
 * <p>The resource DTO carries every field of the ABAC resource
 * context (including parent and variables) with null/empty
 * distinctions preserved; dropping a field would loosen policy.
 * Exceptions propagate unwrapped: denial is 403, an undefined policy
 * is 422 fail-closed, and dev-bypass warnings are returned.
 */
public interface SecurityPolicyPort {

    record Parent(String resourceType, String resourceId, String owner,
                  String assignee, List<String> candidateUsers,
                  List<String> candidateGroups, List<String> participants,
                  List<String> watchers, String initiator) {
    }

    record Resource(String resourceType, String resourceId,
                    String definitionKey, String owner, String assignee,
                    List<String> candidateUsers,
                    List<String> candidateGroups, List<String> participants,
                    List<String> watchers, String initiator,
                    Map<String, Object> variables, Set<String> policyKeys,
                    Parent parent) {
    }

    List<String> enforce(String tenantId, String actor, Set<String> groups,
                         Set<String> policyKeys, String action,
                         Resource resource);
}
