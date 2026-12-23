package com.example.spike.query.application;

import com.example.spike.query.api.QueryDefinitions;
import com.example.spike.query.application.QueryDefinitionService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * QueryDefinitions over the definition service; no transaction annotation of
 * its own (the delegate's attributes apply, step 6c).
 */
@Service
public class QueryDefinitionsAdapter implements QueryDefinitions {

    private final QueryDefinitionService definitions;

    public QueryDefinitionsAdapter(QueryDefinitionService definitions) {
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
