package com.example.spike.datadictionary.api;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Public contract of the data dictionary module: deploy with
 * versioning, resolve, list, delete, and value validation against a
 * dictionary type. Other modules depend on this interface and the
 * published types in this package only.
 */
public interface DataDictionaryService {

    DataDictionaryDefinition deploy(DataDictionaryDefinition definition);

    DataDictionaryDefinition getRequired(String tenantId, String key);

    DataDictionaryDefinition getRequired(String tenantId, String key, Integer version);

    List<DataDictionaryDefinition> list(String tenantId);

    void delete(String tenantId, String key);

    List<String> validateValue(String tenantId, String dictionaryKey,
                               String typeName, JsonNode value);

    void validateValueOrThrow(String tenantId, String dictionaryKey,
                              String typeName, JsonNode value);
}
