package com.example.spike.dashboard.application;

import com.example.spike.dashboard.api.DashboardComponentDefinitions;
import com.example.spike.dashboard.component.application.DashboardComponentDefinitionService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * DashboardComponentDefinitions over the definition service; no transaction annotation of
 * its own (the delegate's attributes apply, step 6c).
 */
@Service
public class DashboardComponentDefinitionsAdapter implements DashboardComponentDefinitions {

    private final DashboardComponentDefinitionService definitions;

    public DashboardComponentDefinitionsAdapter(DashboardComponentDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public ObjectNode modelSnapshot(String tenant, String key) {
        return definitions.modelSnapshot(tenant, key);
    }

    @Override
    public int modelVersion(String tenant, String key) {
        return definitions.modelVersion(tenant, key);
    }

    @Override
    public int deployModel(String tenant, String key, JsonNode content) {
        return definitions.deployModel(tenant, key, content).version();
    }
}
