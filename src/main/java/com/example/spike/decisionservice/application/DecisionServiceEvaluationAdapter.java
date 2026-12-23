package com.example.spike.decisionservice.application;

import java.util.Map;

import com.example.spike.decisionservice.api.DecisionServiceEvaluation;
import org.springframework.stereotype.Service;

/**
 * {@link DecisionServiceEvaluation} over
 * {@link DecisionServiceExecutionService} (step 7c2). Pure
 * delegation; only the outputs view crosses the contract.
 */
@Service
public class DecisionServiceEvaluationAdapter
        implements DecisionServiceEvaluation {

    private final DecisionServiceExecutionService execution;

    public DecisionServiceEvaluationAdapter(
            DecisionServiceExecutionService execution) {
        this.execution = execution;
    }

    @Override
    public Map<String, Object> evaluateOutputs(
            String tenant, String key, Map<String, Object> variables) {
        return execution.evaluate(tenant, key, variables).outputs();
    }
}
