package com.example.spike.eventregistry.api;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Test publish/send request from the management UI or API clients.
 * {@code componentRef} is optional: a form/page button publishing an event
 * names itself ({definitionKey, modelType: form|page, componentId}) so the
 * server can enforce the component's permissionGroups; absent means the
 * historical behaviour (no component check).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PublishRequest(String channelKey, String eventKey,
                             Map<String, Object> payload, String dedupKey,
                             ComponentRef componentRef) {

    /** Button component that triggered the publish (permission check). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ComponentRef(String definitionKey, String modelType,
                               String componentId) {
    }
}
