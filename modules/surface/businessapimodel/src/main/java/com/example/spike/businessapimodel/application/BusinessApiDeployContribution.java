package com.example.spike.businessapimodel.application;

import com.example.spike.design.api.VersionedModelDeployContribution;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Deploy contribution of the businessApi model type (step 6b B2):
 * delegates snapshot/version/deploy to the definition service
 * verbatim.
 */
@Component
public class BusinessApiDeployContribution
        implements VersionedModelDeployContribution {

    private final BusinessApiDefinitionService definitions;

    public BusinessApiDeployContribution(
            BusinessApiDefinitionService definitions) {
        this.definitions = definitions;
    }

    @Override
    public String type() {
        return "businessApi";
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
