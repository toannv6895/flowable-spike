package com.example.spike.content.api;

import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Template model read/generate plus app-package snapshot/deploy
 * (step 6b B4 contract). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (content, design, notification).
 * Behaviour, error codes and payload shape are the template
 * services', unchanged.
 */
public interface ContentTemplates {

    String TYPE_TEXT = "text";

    /** Template by key, or null when absent in the tenant. */
    TemplateRef findModel(String tenant, String key);

    /** Bytes of the variation selected for null country/language. */
    byte[] defaultVariationBytes(String tenant, String key);

    String renderText(String template,
                      Map<String, Object> variables);

    Map<String, Object> generate(GenerateCommand command);

    Map<String, Object> generateInlineText(
            String tenant, String template, String name,
            String scopeType, String scopeId,
            Map<String, Object> variables);

    ObjectNode modelSnapshot(String tenant, String key);

    int modelVersion(String tenant, String key);

    /** Deploys the snapshot content; returns the new version. */
    int deployModel(String tenant, String key, JsonNode content);

    record TemplateRef(String key, String templateType) {
    }

    record GenerateCommand(String tenant, String templateKey,
                           String outputFormat, String nameTemplate,
                           String country, String language,
                           String scopeType, String scopeId,
                           Map<String, Object> variables) {
    }
}
