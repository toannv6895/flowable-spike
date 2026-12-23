package com.example.spike.form.api;

import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/**
 * Datasource rows for page datatables (step 4 contract): data-object
 * items, master-data items, raw service-registry rows and the query
 * table. Errors keep the form exception type, error code and status
 * so page maps them exactly as before. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (page).
 */
public interface FormDatasources {

    Map<String, Object> dataObjectItems(String userId, String tenantId,
                                        Set<String> groups,
                                        String definitionKey,
                                        String labelField, String valueField,
                                        JsonNode parameters);

    Map<String, Object> masterDataItems(String tenantId, String collectionKey,
                                        String labelField, String valueField,
                                        JsonNode parameters);

    ArrayNode serviceRegistryRows(String userId, String tenantId,
                                  Set<String> groups, String serviceKey,
                                  String operationKey, JsonNode parameters);

    Map<String, Object> queryTable(String userId, String tenantId,
                                   Set<String> groups, JsonNode body);
}
