package com.example.spike.engineshared.application;

import com.example.spike.decisionservice.application.DecisionEnsuranceAdapter;
import com.example.spike.decisionservice.application.DecisionServiceCatalogAdapter;
import com.example.spike.decisionservice.application.DecisionServiceReferenceCatalogAdapter;
import com.example.spike.decisionservice.application.DecisionServiceExecutionService;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.history.application.HistoryLevelConfigService;
import com.example.spike.history.application.HistoryLevelPortAdapter;
import com.example.spike.engineshared.api.DecisionEnsurancePort;
import com.example.spike.engineshared.api.DecisionServiceCatalogPort;
import com.example.spike.engineshared.api.HistoryLevelPort;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.notification.application.NotificationReferenceCatalogAdapter;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;

/**
 * Step 7c cluster A test rewiring: wrap the mock repositories /
 * services the hand-built validator, checker, ensurer and
 * runtime constructors used to take in the real port adapters,
 * so stubbing and semantics stay byte-for-byte what they were
 * before the ports. Null stays null — structural wiring keeps
 * its exact pre-port verdicts.
 */
public final class Step7cDevAFakes {

    private Step7cDevAFakes() {
    }

    public static ReferenceCatalogPort decisionCatalog(
            DecisionServiceDefinitionRepository repository) {
        return repository == null ? null
                : new DecisionServiceReferenceCatalogAdapter(
                        repository);
    }

    public static ReferenceCatalogPort notificationCatalog(
            NotificationDefinitionRepository repository) {
        return repository == null ? null
                : new NotificationReferenceCatalogAdapter(repository);
    }

    public static DecisionServiceCatalogPort decisionServiceCatalog(
            DecisionServiceDefinitionRepository repository) {
        return repository == null ? null
                : new DecisionServiceCatalogAdapter(repository);
    }

    public static DecisionEnsurancePort decisionEnsurance(
            DecisionServiceExecutionService executionService) {
        return executionService == null ? null
                : new DecisionEnsuranceAdapter(executionService);
    }

    public static HistoryLevelPort historyLevels(
            HistoryLevelConfigService historyLevels) {
        return historyLevels == null ? null
                : new HistoryLevelPortAdapter(historyLevels);
    }
}
