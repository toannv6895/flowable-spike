package com.example.spike.dmn.api;

import com.example.spike.engineshared.api.ValidationProblem;

import tools.jackson.databind.JsonNode;

/**
 * DMN editor-content validation (step 7c2, contract freeze).
 * Home is {@code dmn.api}; step 7d moves this
 * contract to {@code dmn.api} unchanged. Consumer is design
 * (validation dispatch); the deploy guard stays internal to the
 * DMN runtime.
 *
 * <p>Content alone validates against the XML the server compiles
 * from it on save (blank XML is compiled inside this contract, so
 * validate and deployable agree before the first save). Problem
 * ids, severities, messages and order delegate verbatim to the DMN
 * validator.
 */
public interface DmnValidation {

    ValidationProblem.ValidationResult validate(String key,
                                                JsonNode content,
                                                String xml);
}
