package com.example.spike.decisionservice.application;

import com.example.spike.decisionservice.api.DecisionDefinitions;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * DecisionDefinitions over the definition service; no transaction
 * annotation of its own (the delegate's attributes apply, step 6c).
 */
@Service
public class DecisionDefinitionsAdapter implements DecisionDefinitions {

    private final DecisionServiceDefinitionService definitions;

    public DecisionDefinitionsAdapter(
            DecisionServiceDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public ObjectNode modelSnapshot(String tenant, String key) {
        return definitions.modelSnapshot(tenant, key);
    }

    @Override
    public int deploySnapshot(String tenant, String key,
                              JsonNode content) {
        return definitions.deploySnapshot(tenant, key, content)
                .version();
    }
}
