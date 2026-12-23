package com.example.spike.decisionservice.application;

import java.util.List;

import com.example.spike.engineshared.api.DecisionEnsurancePort;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link DecisionEnsurancePort} (step
 * 7c, cluster A): a decisionservice file that references the
 * port. Pure delegation to
 * {@link DecisionServiceExecutionService#ensurePackagedDeployedTracked}
 * — tracked DMN promotion, own-creation rollback on failure and
 * every exception exactly as the CMMN runtime saw them before
 * the port. No catch, no tenant normalisation, no transaction
 * annotation of its own.
 */
@Component
public class DecisionEnsuranceAdapter
        implements DecisionEnsurancePort {

    private final DecisionServiceExecutionService executionService;

    public DecisionEnsuranceAdapter(
            DecisionServiceExecutionService executionService) {
        this.executionService = executionService;
    }

    @Override
    public List<String> ensurePackagedDeployedTracked(
            String tenantId, String serviceKey) {
        return executionService.ensurePackagedDeployedTracked(
                tenantId, serviceKey);
    }
}
