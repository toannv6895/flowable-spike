package com.example.spike.form.api;

import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Form definition read/deploy (step 4 contract, widened step 6b
 * B4): work sample seeding, app-package publish, reference-scan
 * rows and test-set submission validation. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (work, design, testmodel)
 * because deploy bypasses the controller access-forms gate.
 */
public interface FormDefinitions {

    JsonNode getRequired(String tenantId, String key, Integer version);

    JsonNode deploy(String tenantId, JsonNode content);

    /** App-package publish: explicit overwrite, no expectedVersion. */
    JsonNode deployForKeyInternal(String tenantId, String key,
                                  JsonNode content, String actor);

    /** All definition rows of the tenant, key/version order. */
    List<DefinitionRow> rows(String tenantId);

    /** Submission validation with the form runtime's semantics. */
    SubmissionResult validateSubmission(JsonNode definition,
                                        String outcome,
                                        JsonNode variables);

    record DefinitionRow(String key, int version,
                         String definitionJson) {
    }

    record SubmissionResult(String outcome, ObjectNode variables,
                            int problemCount) {
    }
}
