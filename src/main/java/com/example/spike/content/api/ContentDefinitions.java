package com.example.spike.content.api;

/**
 * Content-type (document definition) lookup for form upload: validates
 * that a definition id/key exists in the caller's tenant. Consumer
 * modules are allowlisted in ArchitectureRatchetTest (form).
 */
public interface ContentDefinitions {

    record DefinitionRef(String id, String key) {
    }

    /** Definition by id or a definitionNotFound error (deleted rejects). */
    DefinitionRef required(String tenant, String definitionId);

    /** Latest non-deleted definition for a key, or the same error. */
    DefinitionRef requiredByKey(String tenant, String key);
}
