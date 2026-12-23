package com.example.spike.eventregistry.api;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Test publish/send request from the management UI or API clients.
 * {@code componentRef} names the form/page button publishing the event
 * ({definitionKey, modelType: form|page, componentId}); the server binds
 * it to this channel/event and enforces the component's
 * permissionGroups. Absent (management publish) is denied when a
 * component protects this publish with groups the caller lacks.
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
