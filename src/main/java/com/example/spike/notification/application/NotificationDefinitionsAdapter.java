package com.example.spike.notification.application;

import com.example.spike.notification.api.NotificationDefinitions;
import com.example.spike.notification.application.NotificationDefinitionService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * NotificationDefinitions over the definition service; no transaction annotation of
 * its own (the delegate's attributes apply, step 6c).
 */
@Service
public class NotificationDefinitionsAdapter implements NotificationDefinitions {

    private final NotificationDefinitionService definitions;

    public NotificationDefinitionsAdapter(NotificationDefinitionService definitions) {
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
