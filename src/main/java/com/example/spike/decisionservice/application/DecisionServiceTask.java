package com.example.spike.decisionservice.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.history.application.DecisionAuditRecorder;
import com.example.spike.notification.application.SrReference;
import com.example.spike.notification.application.SrReferenceKeyResolver;
import com.example.spike.notification.domain.SrReferenceKeys;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Decision service task delegate ({@code ${decisionServiceTask}}):
 * a BPMN DMN/business-rule/service task or CMMN decision/service task
 * whose sr:reference carries {@code decisionServiceKey} (excluding a
 * decision table) evaluates the decision service with the execution
 * variables and writes its outputs back as variables, plus
 * {@code decisionServiceOutputs} for the whole map. Compiled at
 * deploy by ModelTypeTaskCompiler.
 */
@Component("decisionServiceTask")
public class DecisionServiceTask implements JavaDelegate,
        PlanItemJavaDelegate {

    private final DecisionServiceExecutionService execution;
    private final SrReferenceKeyResolver keyResolver;

    public DecisionServiceTask(
            DecisionServiceExecutionService execution,
            SrReferenceKeyResolver keyResolver) {
        this.execution = execution;
        this.keyResolver = keyResolver;
    }

    @Override
    public void execute(DelegateExecution execution) {
        SrReference reference = SrReference.fromBpmn(
                execution.getCurrentFlowElement().getExtensionElements());
        Map<String, Object> variables =
                new LinkedHashMap<>(execution.getVariables());
        Map<String, Object> outputs = run(reference,
                tenant(execution.getTenantId()), variables, execution,
                new DecisionAuditRecorder.Scope("bpmn",
                        execution.getProcessInstanceId(),
                        execution.getProcessInstanceId(), null, null,
                        execution.getCurrentActivityId(), null));
        outputs.forEach(execution::setVariable);
        execution.setVariable("decisionServiceOutputs", outputs);
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        SrReference reference = SrReference.fromCmmn(planItemInstance
                .getPlanItemDefinition().getExtensionElements());
        Map<String, Object> variables =
                new LinkedHashMap<>(planItemInstance.getVariables());
        Map<String, Object> outputs = run(reference,
                tenant(planItemInstance.getTenantId()), variables,
                planItemInstance,
                new DecisionAuditRecorder.Scope("cmmn",
                        planItemInstance.getCaseInstanceId(), null,
                        planItemInstance.getCaseInstanceId(), null,
                        planItemInstance.getPlanItemDefinitionId(), null));
        outputs.forEach(planItemInstance::setVariable);
        planItemInstance.setVariable("decisionServiceOutputs", outputs);
    }

    private Map<String, Object> run(SrReference reference, String tenant,
                                    Map<String, Object> variables,
                                    org.flowable.common.engine.api.variable.VariableContainer variableScope,
                                    DecisionAuditRecorder.Scope scope) {
        String key = keyResolver.resolve(
                reference == null ? null
                        : reference.get(
                                SrReferenceKeys.DECISION_SERVICE_KEY),
                variableScope, "Decision service key");
        if (key == null) {
            throw new IllegalStateException(
                    "Decision service task has no decisionServiceKey");
        }
        return execution.evaluateDeployed(tenant, key, variables, scope)
                .outputs();
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
    }
}
