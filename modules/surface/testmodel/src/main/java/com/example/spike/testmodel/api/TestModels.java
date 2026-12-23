package com.example.spike.testmodel.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Test-set read/run for Inspect (step 6b B2 contract). Consumer
 * modules are allowlisted in ArchitectureRatchetTest (testmodel,
 * inspect). Listing materialises the seed exactly as the definition
 * service did; running returns expected vs actual per assertion and
 * throws the versioned-model exception on a missing test set.
 */
public interface TestModels {

    List<TestModelView> list(String tenant);

    Map<String, Object> run(String tenant, String userId,
                            Set<String> groups, String key);

    record TestModelView(String key, String name, int version,
                         JsonNode content) {
    }
}
