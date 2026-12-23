package com.example.spike.bpmn.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * BPMN execution capability (step 7b inbound closure, contract
 * freeze; correlate-message/adhoc and the identified-completer
 * completeTask added at 7c2 when their measured consumer, the
 * design engine-model controller, migrated). Home is
 * {@code bpmn.api} since the step 7d physical split.
 *
 * <p>Start/complete/message/adhoc semantics — security-policy,
 * ABAC and authority enforcement, tenant scoping (another tenant's
 * task/process reads as 404), exception shape — are exactly the
 * runtime's, delegated verbatim.
 */
public interface BpmnExecution {

    record StartResult(String processInstanceId,
                       String processDefinitionKey,
                       List<String> warnings) {
    }

    record CompleteTaskResult(String taskId, boolean completed) {
    }

    record MessageResult(String processInstanceId, String messageName,
                         boolean processExists) {
    }

    /** One running ad-hoc subprocess execution and its activities. */
    record AdhocExecutionView(String executionId, String activityId,
                              List<String> enabledActivities) {
    }

    /** Ad-hoc runtime snapshot of one process instance. */
    record AdhocView(String processInstanceId, boolean processExists,
                     List<AdhocExecutionView> adhocExecutions) {
    }

    StartResult start(String tenantId, String key,
                      Map<String, Object> variables,
                      Set<String> callerGroups, String callerUserId);

    CompleteTaskResult completeTask(String tenantId, String taskId,
                                    Map<String, Object> variables);

    /** Complete with completer identity/groups (authority + ABAC). */
    CompleteTaskResult completeTask(String tenantId, String taskId,
                                    Map<String, Object> variables,
                                    String completer,
                                    Set<String> callerGroups);

    MessageResult correlateMessage(String tenantId,
                                   String processInstanceId,
                                   String messageName,
                                   Map<String, Object> variables);

    AdhocView adhocView(String tenantId, String processInstanceId);

    AdhocView executeAdhocActivity(String tenantId,
                                   String processInstanceId,
                                   String executionId,
                                   String activityId);

    AdhocView completeAdhoc(String tenantId, String processInstanceId,
                            String executionId);
}
