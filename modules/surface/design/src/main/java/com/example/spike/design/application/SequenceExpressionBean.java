package com.example.spike.design.application;

import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.engine.delegate.DelegateExecution;
import org.springframework.stereotype.Component;

/**
 * Sequence runtime bindings [docs]:
 * <ul>
 *   <li>Expression bean {@code seq}: {@code ${seq.next(execution,
 *       'invoiceNumber')}} and scoped
 *       {@code ${seq.next(execution, 'invoiceNumber', branch)}}.
 *       The execution carries the tenant; there is no free-form
 *       tenant argument a modeller could point at another tenant.</li>
 *   <li>Generate Sequence task: service task with
 *       {@code delegateExpression="${sequenceTask}"} and extension
 *       {@code <seq:sequence key=".." variable=".."
 *       scopeVariable=".." formatted="true"/>} in BPMN or CMMN.
 *       {@code formatted=false} stores the raw numeric value.</li>
 * </ul>
 * Allocation fails closed (undefined sequence, missing scope,
 * exhausted) as a BPMN error / plan-item failure, never silently.
 */
@Component("seq")
public class SequenceExpressionBean {

    private final SequenceService sequences;

    SequenceExpressionBean(SequenceService sequences) {
        this.sequences = sequences;
    }

    public String next(DelegateExecution execution, String key) {
        return next(execution, key, null);
    }

    public String next(DelegateExecution execution, String key,
                       String scope) {
        return sequences.nextRequired(execution.getTenantId(), key,
                scope).formattedValue();
    }

    public String next(DelegatePlanItemInstance planItem, String key) {
        return next(planItem, key, null);
    }

    public String next(DelegatePlanItemInstance planItem, String key,
                       String scope) {
        return sequences.nextRequired(planItem.getTenantId(), key,
                scope).formattedValue();
    }
}

