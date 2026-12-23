package com.example.spike.eventregistry.application;

import com.example.spike.eventregistry.api.ChannelDefinitions;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ChannelDefinitions over the definition service; the JSON conversion uses a
 * plain mapper exactly as the app-package caller did before
 * (step 6c). No transaction annotation of its own.
 */
@Service
public class ChannelDefinitionsAdapter implements ChannelDefinitions {

    private final ChannelDefinitionService definitions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ChannelDefinitionsAdapter(ChannelDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public Snapshot snapshot(String tenant, String key) {
        ChannelDefinition definition = definitions.getRequired(tenant, key, null);
        return new Snapshot(objectMapper.valueToTree(definition),
                definition.version());
    }

    @Override
    public DeployOutcome deploy(String tenant, JsonNode content) {
        ChannelDefinition deployed = definitions.deploy(tenant,
                objectMapper.convertValue(content, ChannelDefinition.class));
        return new DeployOutcome(deployed.version(),
                deployed.engineDeploymentId());
    }
}
