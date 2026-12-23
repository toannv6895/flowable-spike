package com.example.spike.cmmn.api;

import com.example.spike.engineshared.api.ValidationProblem;

import tools.jackson.databind.JsonNode;

/**
 * CMMN editor-content validation (step 7c2, contract freeze).
 * Home is {@code cmmn.api}; step 7d moves this
 * contract to {@code cmmn.api} unchanged. Consumer is design
 * (validation dispatch); the deploy guard stays internal to the
 * CMMN runtime.
 *
 * <p>Problem ids, severities, messages and order delegate verbatim
 * to the CMMN validator, including its seed-reference policy (CMMN
 * validate materialises the form/SLA seeds when Spring-wired).
 */
public interface CmmnValidation {

    ValidationProblem.ValidationResult validate(String tenantId,
                                                String key,
                                                JsonNode content,
                                                String xml);
}
