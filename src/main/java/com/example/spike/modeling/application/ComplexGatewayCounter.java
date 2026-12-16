package com.example.spike.modeling.application;

import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.springframework.stereotype.Component;

/**
 * Counts token arrivals at a compiled complex gateway (see
 * {@link ComplexGatewayCompiler}): a {@code start} execution listener
 * on the merge gateway incrementing
 * {@code __complex_<gatewayId>_arrivals} on the process instance,
 * which the activation-condition gateway compares against the modeled
 * token count. The counter is cumulative for the process instance, so
 * a loop re-entering the gateway keeps counting (documented partial:
 * activation conditions are evaluated against total arrivals, not a
 * per-round count).
 */
@Component(ComplexGatewayCounter.BEAN_NAME)
public class ComplexGatewayCounter implements ExecutionListener {

    public static final String BEAN_NAME = "complexGatewayCounter";
    static final String MERGE_SUFFIX = "_complexMerge";

    public static String counterVariable(String gatewayId) {
        return "__complex_" + gatewayId.replaceAll("[^A-Za-z0-9_]", "_")
                + "_arrivals";
    }

    @Override
    public void notify(DelegateExecution execution) {
        String activityId = execution.getCurrentActivityId();
        String gatewayId = activityId != null
                && activityId.endsWith(MERGE_SUFFIX)
                        ? activityId.substring(0,
                                activityId.length() - MERGE_SUFFIX.length())
                        : activityId;
        String variable = counterVariable(gatewayId);
        Object current = execution.getVariable(variable);
        int count = current instanceof Number number ? number.intValue() : 0;
        execution.setVariable(variable, count + 1);
    }
}
