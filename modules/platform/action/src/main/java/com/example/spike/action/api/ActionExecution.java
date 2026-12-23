package com.example.spike.action.api;

import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Execute one action model (step 6b B2 contract for the
 * businessApi executeAction operation). Consumer modules are
 * allowlisted in ArchitectureRatchetTest (action, businessapimodel).
 * Behaviour, error codes and payload shape are the action runtime's,
 * unchanged.
 */
public interface ActionExecution {

    Map<String, Object> execute(String tenant, String userId,
                                Set<String> groups, String key,
                                JsonNode body);
}
