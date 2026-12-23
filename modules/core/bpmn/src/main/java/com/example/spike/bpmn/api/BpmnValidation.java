package com.example.spike.bpmn.api;

import com.example.spike.engineshared.api.ValidationProblem;

import tools.jackson.databind.JsonNode;

/**
 * BPMN editor-content validation (step 7c2, contract freeze).
 * Home is {@code bpmn.api}; step 7d moves this
 * contract to {@code bpmn.api} unchanged. Consumer is design
 * (validation dispatch); the deploy guard stays internal to the
 * BPMN runtime.
 *
 * <p>Problem ids, severities, messages and order delegate verbatim
 * to the BPMN validator, including its seed-reference policy (BPMN
 * validate writes nothing to the database).
 */
public interface BpmnValidation {

    ValidationProblem.ValidationResult validate(String tenantId,
                                                String key,
                                                JsonNode content,
                                                String xml);
}
