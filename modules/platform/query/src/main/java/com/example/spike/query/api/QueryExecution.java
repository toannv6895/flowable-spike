package com.example.spike.query.api;

import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Query model execution for page datasources (step 6c, DL-6-9).
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (page only).
 */
public interface QueryExecution {

    Map<String, Object> execute(String tenant, String userId,
                                Set<String> groups, String key,
                                boolean workInstances, JsonNode body);
}
