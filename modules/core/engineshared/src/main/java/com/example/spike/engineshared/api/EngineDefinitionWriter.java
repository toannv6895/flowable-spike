package com.example.spike.engineshared.api;

import java.util.Optional;

import tools.jackson.databind.JsonNode;

/**
 * Write side of the engine-definition store (step 7b inbound closure,
 * contract freeze; read/write split per design M4). Only consumers
 * with a measured write need hold this contract (design app-package
 * deploy; decisionservice seed DMN in its own 7b cluster). Temporary
 * home is {@code engineshared.api} since the step 7d physical split.
 *
 * <p>Delegates verbatim to the definition store: version/lock
 * conflict semantics (409), validation errors, DMN content-to-XML
 * compilation on blank XML, and exception shape are exactly as
 * before. Seed materialisation stays internal and is not on this
 * contract.
 */
public interface EngineDefinitionWriter {

    /** Internal save (seed/package import): no version expectation. */
    EngineDefinition save(String tenantId, String type, String key,
                          String name, JsonNode content, String xml);

    /** User save with lock + expected-version overwrite protection. */
    EngineDefinition save(String tenantId, String user, String type,
                          String key, String name, JsonNode content,
                          String xml, Integer expectedVersion);

    String requireSupportedType(String type);

    EngineException notFound(String type, String key);

    /**
     * Driven port for compiling editor content to engine XML on
     * save when no XML is supplied (step 7d, design section 3.3):
     * the definition store owns the port, each standard that
     * compiles content registers a bean for its model type (dmn
     * today). Nested in the writer contract because it exists
     * only to serve the save path. Compilation is pure: empty
     * means the content holds nothing compilable and the save
     * fails exactly as before this port existed.
     */
    interface DefinitionContentCompilerPort {

        /** Model type this compiler serves (frozen type string). */
        String type();

        /** Generated XML, or empty when nothing compilable. */
        Optional<String> compileContent(String key, String name,
                                        JsonNode content);
    }
}
