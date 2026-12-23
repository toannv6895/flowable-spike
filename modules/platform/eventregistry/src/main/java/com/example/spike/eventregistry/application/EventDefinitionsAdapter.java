package com.example.spike.eventregistry.application;

import com.example.spike.eventregistry.api.EventDefinitions;
import com.example.spike.eventregistry.domain.EventDefinition;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * EventDefinitions over the definition service; the JSON conversion uses a
 * plain mapper exactly as the app-package caller did before
 * (step 6c). No transaction annotation of its own.
 */
@Service
public class EventDefinitionsAdapter implements EventDefinitions {

    private final EventDefinitionService definitions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public EventDefinitionsAdapter(EventDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public Snapshot snapshot(String tenant, String key) {
        EventDefinition definition = definitions.getRequired(tenant, key, null);
        return new Snapshot(objectMapper.valueToTree(definition),
                definition.version());
    }

    @Override
    public DeployOutcome deploy(String tenant, JsonNode content) {
        EventDefinition deployed = definitions.deploy(tenant,
                objectMapper.convertValue(content, EventDefinition.class));
        return new DeployOutcome(deployed.version(),
                deployed.engineDeploymentId());
    }
}
