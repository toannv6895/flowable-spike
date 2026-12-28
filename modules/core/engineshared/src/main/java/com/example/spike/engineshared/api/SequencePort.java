package com.example.spike.engineshared.api;

/**
 * Driven port (step 7c, cluster B): CMMN case start checks and
 * allocates the modeled case sequence without modeling depending on
 * the design module. Only the owning module (modeling) and the
 * adapter module (design) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist.
 *
 * <p>Contract (design step 7 §4.3, extended with the measured
 * allocation need): both operations fail closed when the sequence
 * has no definition. The adapter translates the design module's
 * exception to {@link EngineException} with error code, HTTP
 * status and message byte-identical, so no design type leaks into
 * core and the HTTP error shape is unchanged. Tenant is passed
 * verbatim; normalisation stays inside the design module exactly as
 * before. No other exception is caught or substituted.
 */
public interface SequencePort {

    /** Fail-closed definition check without allocating a value. */
    void requireDefined(String tenantId, String key);

    /** Allocates the next value and returns it formatted. */
    String nextFormattedValue(String tenantId, String key);

    /** Allocates in a generic scope (branch, document type, ...). */
    default String nextFormattedValue(String tenantId, String key,
                                      String scope) {
        return nextFormattedValue(tenantId, key);
    }
}
