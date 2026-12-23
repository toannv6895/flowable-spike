package com.example.spike.serviceregistry.api;

/**
 * Imports an OpenAPI 3 JSON document as a REST service definition.
 * The returned definition is not deployed yet; the caller assigns the
 * tenant and deploys it.
 */
public interface OpenApiImporter {

    ServiceDefinition importDefinition(String key, String openApiJson);
}
