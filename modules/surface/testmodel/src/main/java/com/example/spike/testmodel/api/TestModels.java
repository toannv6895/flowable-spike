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

    /**
     * Save a test model materialised/imported by Inspect recording
     * [docs record-test; own-decision contract]. Existing key with
     * overwrite=false is a 409 conflict, never a silent overwrite;
     * overwrite=true creates a new version (history retained).
     * Content is validated exactly like Design authoring.
     */
    TestModelView save(String tenant, String key, JsonNode content,
                       boolean overwrite);

    record TestModelView(String key, String name, int version,
                         JsonNode content) {
    }
}
