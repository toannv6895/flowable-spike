package com.example.spike.engineshared.api;

/**
 * Driven port (step 7c, cluster B): the CMMN reference checker asks
 * whether a security policy is defined in a tenant, without modeling
 * depending on the design module's repository. Only the owning
 * module (modeling) and the adapter module (design) may reference
 * this port; ArchitectureRatchetTest enforces the allowlist.
 *
 * <p>Contract (design step 7 §4.3): latest-version existence read,
 * tenant passed verbatim (the checker never normalised it), no
 * writes, exceptions propagate unchanged. A checker wired without
 * the port (structural/hand-built) keeps its pre-port verdict of
 * {@code true} in the checker itself, not in the adapter.
 */
public interface DesignSecurityPolicyPort {

    boolean exists(String tenantId, String key);
}
