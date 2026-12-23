package com.example.spike.dataobject.api;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Public contract of the data object module for instance runtime:
 * internal CRUD/search/lookup with dictionary validation,
 * service-backed delegation, and reference links. Tenant and
 * allowed-groups checks use the caller context, as before. The audit
 * trail is exposed separately through {@link DataObjectAuditTrail}.
 */
public interface DataObjectInstanceService {

    DataObjectInstance create(String definitionKey, JsonNode data);

    DataObjectInstance get(String definitionKey, Long id);

    DataObjectInstance lookup(String definitionKey, String externalId);

    DataObjectInstance.Page search(String definitionKey, String query,
                                   Map<String, String> filters, int page, int size);

    /**
     * Every instance of a definition in the caller's tenant, oldest
     * first, for server-side filtering/sorting callers that need the
     * full set rather than one search page. Same definition existence,
     * allowedGroups and service-backed delegation as {@link #search};
     * the caller is responsible for bounding what it returns to clients.
     */
    List<DataObjectInstance> listAll(String definitionKey);

    DataObjectInstance update(String definitionKey, Long id, JsonNode data);

    void delete(String definitionKey, Long id);

    DataObjectInstance.IdentityLink addLink(Long instanceId, String linkType,
                                            String targetType, String targetId);

    List<DataObjectInstance.IdentityLink> links(Long instanceId);
}
