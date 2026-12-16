package com.example.spike.modeling.application;

import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.springframework.stereotype.Component;

/**
 * Counts completed iterations of a compiled standard-loop activity
 * (see {@link StandardLoopCompiler}): an {@code end} execution
 * listener incrementing {@code __loop_<activityId>_count} on the
 * process instance, which the loop-back gateway compares against
 * {@code loopMaximum}.
 */
@Component(StandardLoopCounter.BEAN_NAME)
public class StandardLoopCounter implements ExecutionListener {

    public static final String BEAN_NAME = "standardLoopCounter";

    public static String counterVariable(String activityId) {
        return "__loop_" + activityId.replaceAll("[^A-Za-z0-9_]", "_") + "_count";
    }

    @Override
    public void notify(DelegateExecution execution) {
        String variable = counterVariable(execution.getCurrentActivityId());
        Object current = execution.getVariable(variable);
        int count = current instanceof Number number ? number.intValue() : 0;
        execution.setVariable(variable, count + 1);
    }
}
