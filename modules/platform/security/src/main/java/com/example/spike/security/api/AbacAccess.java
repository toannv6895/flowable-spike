package com.example.spike.security.api;

import java.util.Map;
import java.util.Set;

import com.example.spike.security.api.AbacModels.ResourceContext;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;

/**
 * ABAC resource-context contract (step 6a): builds the resource
 * context policy evaluation decides on, and answers which policy
 * keys a definition/row carries. Signatures are the existing
 * service surface verbatim. Consumer allowlist is frozen in the
 * architecture ratchet (PORT_CONSUMERS).
 */
public interface AbacAccess {

    ResourceContext forHistoricTask(String tenant,
                                    HistoricTaskInstance task);

    ResourceContext forTask(String tenant, Task task, boolean cmmn);

    ResourceContext forProcess(String tenant,
                               ProcessInstance instance);

    ResourceContext forCase(String tenant, CaseInstance instance);

    boolean hasAnyPolicyKeys(String tenant, String... modelTypes);

    Set<String> policyKeysForDefinition(String tenant,
                                        String modelType,
                                        String definitionKey);

    Map<String, Set<String>> variablePolicyKeysByOwner();

    Map<String, Set<String>> historicVariablePolicyKeysByOwner();
}
