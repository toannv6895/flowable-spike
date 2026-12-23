package com.example.spike.history.application;

import com.example.spike.history.api.HistoryConstants;
import com.example.spike.engineshared.api.HistoryLevelPort;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link HistoryLevelPort} (step 7c,
 * cluster A): the one history file that references the port.
 * Pure delegation to
 * {@link HistoryLevelConfigService#applyToXml} with the model
 * kind mapped to the history module's own kind string —
 * effective-tenant normalisation, stored-config lookup and the
 * XML transform exactly as the BPMN/CMMN runtimes saw them
 * before the port. No catch, no transaction annotation of its
 * own.
 */
@Component
public class HistoryLevelPortAdapter implements HistoryLevelPort {

    private final HistoryLevelConfigService historyLevels;

    public HistoryLevelPortAdapter(
            HistoryLevelConfigService historyLevels) {
        this.historyLevels = historyLevels;
    }

    @Override
    public String applyToXml(String tenantId, ModelKind kind,
                             String key, String xml) {
        return historyLevels.applyToXml(tenantId,
                kind == ModelKind.BPMN
                        ? HistoryConstants.KIND_BPMN
                        : HistoryConstants.KIND_CMMN,
                key, xml);
    }
}
