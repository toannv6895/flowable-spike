package com.example.spike.engineshared.api;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Driven port (step 7c outbound inversion): definition
 * validation checks assignment/authority configuration without
 * depending on the platform assignment module. Only the owning
 * module (modeling) and the adapter module (assignment) may
 * reference this port; ArchitectureRatchetTest enforces the
 * allowlist. Home is {@code engineshared.api}; step 7d
 * moves this port to {@code engineshared.api} unchanged.
 *
 * <p>Problem order is behaviour and is preserved exactly:
 * assignment-target problems first, in scan/validate order
 * (unknown or malformed target = error
 * {@link #ASSIGNMENT_TARGET_INVALID}, known-but-empty queue =
 * warning {@link #ASSIGNMENT_TARGET_EMPTY}), then the model
 * scan warnings ({@link #AUTHORITY_CONFIG_INCOMPLETE}). The
 * The {@code JsonNode} content parameter is deliberate (DL7-12):
 * JsonNode is already the admitted contract type in this api, and
 * a JSON-string parameter would add a parse-failure mode and
 * fidelity risk in the adapter for no boundary gain; the
 * engineshared framework ceiling locks the exact count.
 * The problem-id strings are the frozen validation ids; a pin test
 * keeps them equal to the core problem-id table. Severity is
 * {@code error}|{@code warning} verbatim. The tenant is passed
 * verbatim (normalisation, where it happens today, stays inside
 * the adapter's service). Exceptions propagate unchanged.
 */
public interface AssignmentValidationPort {

    String ASSIGNMENT_TARGET_INVALID = "ASSIGNMENT_TARGET_INVALID";
    String ASSIGNMENT_TARGET_EMPTY = "ASSIGNMENT_TARGET_EMPTY";
    String AUTHORITY_CONFIG_INCOMPLETE = "AUTHORITY_CONFIG_INCOMPLETE";

    /** One problem: stable id, severity, message. */
    record Problem(String id, String severity, String message) {
    }

    /**
     * Assignment/authority problems of one definition's editor
     * content + XML, in the order described above.
     */
    List<Problem> validate(String tenantId, JsonNode content, String xml);
}
