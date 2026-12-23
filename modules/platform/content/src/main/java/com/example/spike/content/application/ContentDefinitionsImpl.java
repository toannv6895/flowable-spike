package com.example.spike.content.application;

import com.example.spike.content.api.ContentDefinitions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionEntity;
import org.springframework.stereotype.Service;

/**
 * {@link ContentDefinitions} over the definition service; no
 * transaction annotation of its own (the delegate's attributes apply).
 */
@Service
public class ContentDefinitionsImpl implements ContentDefinitions {

    private final ContentDefinitionService definitionService;

    public ContentDefinitionsImpl(ContentDefinitionService definitionService) {
        this.definitionService = definitionService;
    }

    @Override
    public DefinitionRef required(String tenant, String definitionId) {
        return toRef(definitionService.required(tenant, definitionId));
    }

    @Override
    public DefinitionRef requiredByKey(String tenant, String key) {
        return toRef(definitionService.requiredByKey(tenant, key));
    }

    @Override
    public ObjectNode modelSnapshot(String tenant, String key) {
        return definitionService.modelSnapshot(tenant, key);
    }

    @Override
    public int modelVersion(String tenant, String key) {
        return definitionService.modelVersion(tenant, key);
    }

    @Override
    public int deployModel(String tenant, String key,
                           JsonNode content) {
        return definitionService.deployModel(tenant, key, content)
                .version();
    }

    private DefinitionRef toRef(ContentDefinitionEntity definition) {
        return new DefinitionRef(definition.getId(),
                definition.getDefinitionKey());
    }
}
