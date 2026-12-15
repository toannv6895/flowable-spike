package com.example.spike.eventregistry.api;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Test publish/send request from the management UI or API clients. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PublishRequest(String channelKey, String eventKey,
                             Map<String, Object> payload, String dedupKey) {
}
