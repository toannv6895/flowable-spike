package com.example.spike.dataobject.domain;

import java.time.Instant;
import java.util.List;

import tools.jackson.databind.JsonNode;

/** Runtime view of a data object instance, internal or service-backed. */
public record DataObjectInstance(Long id, String definitionKey, String tenantId, String externalId,
                                 String businessKey, JsonNode data, int version,
                                 Instant createdAt, Instant updatedAt, String createdBy, String updatedBy,
                                 List<IdentityLink> identityLinks) {

    public record IdentityLink(String linkType, String targetType, String targetId, String createdBy, Instant createdAt) {
    }

    public record Page(List<DataObjectInstance> items, int page, int size, long total) {
    }
}
