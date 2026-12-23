package com.example.spike.notification.application;

import com.example.spike.notification.api.NotificationRuntime;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.engineshared.api.SrReferenceKeys;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;
import com.example.spike.engineshared.api.SrReference;
import com.example.spike.engineshared.api.SrReferenceResolverPort;

/**
 * Notification task delegate ({@code ${notificationTask}}): a BPMN
 * service/send task or CMMN task whose sr:reference carries
 * {@code notificationKey} (+ optional {@code customEventKey}) raises
 * the model's custom entry (or all entries when no custom key) with
 * the execution variables. Compiled at deploy by
 * ModelTypeTaskCompiler. Outcome lands in {@code notificationStatus}
 * / {@code notificationQueueIds} variables; a teams-only entry fails
 * the task with the clear unsupported-delivery error.
 */
@Component("notificationTask")
public class NotificationTask implements JavaDelegate, PlanItemJavaDelegate {

    private final NotificationRuntimeService runtime;
    private final SrReferenceResolverPort keyResolver;

    public NotificationTask(NotificationRuntimeService runtime,
                            SrReferenceResolverPort keyResolver) {
        this.runtime = runtime;
        this.keyResolver = keyResolver;
    }

    @Override
    public void execute(DelegateExecution execution) {
        SrReference reference = SrReference.fromBpmn(
                execution.getCurrentFlowElement().getExtensionElements());
        Map<String, Object> variables =
                new LinkedHashMap<>(execution.getVariables());
        var outcomes = run(reference, tenant(execution.getTenantId()),
                variables, execution, null,
                execution.getProcessInstanceId(), null);
        execution.setVariable("notificationStatus", status(outcomes));
        execution.setVariable("notificationQueueIds", queueIds(outcomes));
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        SrReference reference = SrReference.fromCmmn(planItemInstance
                .getPlanItemDefinition().getExtensionElements());
        Map<String, Object> variables =
                new LinkedHashMap<>(planItemInstance.getVariables());
        var outcomes = run(reference,
                tenant(planItemInstance.getTenantId()), variables,
                planItemInstance,
                planItemInstance.getCaseInstanceId(), null,
                planItemInstance.getId());
        planItemInstance.setVariable("notificationStatus",
                status(outcomes));
        planItemInstance.setVariable("notificationQueueIds",
                queueIds(outcomes));
    }

    private List<NotificationRuntime.Outcome> run(
            SrReference reference, String tenant,
            Map<String, Object> variables,
            org.flowable.common.engine.api.variable.VariableContainer scope,
            String caseInstanceId,
            String processInstanceId, String taskId) {
        String notificationKey = keyResolver.resolve(
                reference == null ? null
                        : reference.get(
                                SrReferenceKeys.NOTIFICATION_KEY),
                scope, "Notification key");
        if (notificationKey == null) {
            throw new IllegalStateException(
                    "Notification task has no notificationKey");
        }
        String customEventKey = reference.get(
                SrReferenceKeys.CUSTOM_EVENT_KEY);
        var context = NotificationRuntime.Context
                .builder(tenant, "custom")
                .customEventKey(customEventKey)
                .variables(variables)
                .initiator(text(variables.get("initiator")))
                .taskAssignee(text(variables.get("assignee")))
                .caseInstanceId(caseInstanceId)
                .processInstanceId(processInstanceId)
                .taskId(taskId)
                .build();
        // A notification task is an explicit raise: teams-only and
        // missing required parameters fail clearly (testSend strict).
        return runtime.testSend(tenant, notificationKey, context);
    }

    private String status(
            List<NotificationRuntime.Outcome> outcomes) {
        return outcomes.isEmpty() ? "NO_ENTRY"
                : outcomes.get(0).status();
    }

    private List<Long> queueIds(
            List<NotificationRuntime.Outcome> outcomes) {
        return outcomes.stream().map(
                NotificationRuntime.Outcome::queueId)
                .filter(java.util.Objects::nonNull).toList();
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
    }

    private String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
