package com.example.spike.action.application;

import com.example.spike.action.api.ActionDefinitions;
import com.example.spike.action.application.ActionDefinitionService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * ActionDefinitions over the definition service; no transaction annotation of
 * its own (the delegate's attributes apply, step 6c).
 */
@Service
public class ActionDefinitionsAdapter implements ActionDefinitions {

    private final ActionDefinitionService definitions;

    public ActionDefinitionsAdapter(ActionDefinitionService definitions) {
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
