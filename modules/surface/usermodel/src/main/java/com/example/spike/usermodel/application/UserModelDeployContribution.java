package com.example.spike.usermodel.application;

import com.example.spike.design.api.VersionedModelDeployContribution;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Deploy contribution of the user model type (step 6b B2):
 * delegates snapshot/version/deploy to the definition service
 * verbatim.
 */
@Component
public class UserModelDeployContribution
        implements VersionedModelDeployContribution {

    private final UserModelDefinitionService definitions;

    public UserModelDeployContribution(
            UserModelDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public String type() {
        return "user";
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
