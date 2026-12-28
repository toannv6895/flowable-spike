package com.example.spike.search.application;

import java.util.List;

import com.example.spike.search.api.VariableExtractorDefinitions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * VariableExtractorDefinitions over the definition service; no
 * transaction annotation of its own (the delegate's attributes
 * apply, step 6c pattern). Package deploys suppress the per-model
 * reindex; see the port javadoc.
 */
@Service
public class VariableExtractorDefinitionsAdapter
        implements VariableExtractorDefinitions {

    private final VariableExtractorDefinitionService definitions;

    public VariableExtractorDefinitionsAdapter(
            VariableExtractorDefinitionService definitions) {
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
    public int deployModel(String tenant, String key,
                           JsonNode content) {
        return definitions.deployModelSuppressed(tenant, key, content)
                .version();
    }

    @Override
    public void flushPendingReindex(String tenant) {
        definitions.flushPendingReindex(tenant);
    }

    @Override
    public List<DefinitionRow> rows(String tenant) {
        return definitions.rows(tenant);
    }
}
