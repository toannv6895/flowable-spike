package com.example.spike.engineshared.api;

/**
 * Driven port (step 5): modeling's authoring validators ask whether an
 * SLA definition exists in a tenant, without depending on the sla
 * module (core must not depend on platform). Only the owning module
 * (modeling) and the adapter module (sla) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist. Recognition of the
 * {@code sla:reference} syntax is not part of this port: it is the
 * pure, bean-free {@link SlaReferenceSyntax} rule, so structural-only
 * validation (no port wired) still recognises references.
 *
 * <p>Contract (adversarial M2 — the seed asymmetry is deliberate and
 * must not be normalised away):
 * <ul>
 *   <li>{@link SeedPolicy#COUNT_AS_EXISTING} never writes to the
 *       database, in any case. The seed key counts as existing even
 *       before it is materialised; any other key is a plain
 *       repository read. This is the BPMN validator's behaviour.</li>
 *   <li>{@link SeedPolicy#MATERIALISE} may write to the database:
 *       for the seed key only, it materialises the seed first
 *       (insert-only, in its own REQUIRES_NEW transaction, no audit
 *       row) and only then reads the repository. A CMMN validate
 *       through this policy is therefore not a pure read. This is
 *       the production CMMN checker's behaviour.</li>
 *   <li>{@link SeedPolicy#STORED_ONLY} never writes and never counts
 *       an unmaterialised seed as existing: the seed key exists only
 *       if a row is already stored. This preserves the hand-built
 *       CMMN checker wiring (no seed service) exactly.</li>
 *   <li>The tenant is passed through verbatim: the adapter must not
 *       normalise it. (Seed materialisation itself maps a blank/null
 *       tenant to the default tenant inside the sla module, while
 *       the repository read uses the tenant exactly as given; both
 *       halves of that asymmetry are pre-existing behaviour.)</li>
 *   <li>Exceptions propagate unchanged. The adapter must not catch,
 *       and must not fail open or fail closed with a substituted
 *       true/false: a database error or a seed-insert race surfaces
 *       to the validate caller exactly as before step 5.</li>
 *   <li>The tenant must come from the caller's authenticated
 *       context, never from a request payload: MATERIALISE is a
 *       write capability scoped to whatever tenant is passed.</li>
 * </ul>
 */
public interface SlaReferencePort {

    /** How the lazily-materialised seed definition counts. */
    enum SeedPolicy {
        /** Seed counts as existing; never writes (BPMN validate). */
        COUNT_AS_EXISTING,
        /** Materialise the seed first, then read (CMMN validate). */
        MATERIALISE,
        /** Stored rows only; never writes (hand-built CMMN wiring). */
        STORED_ONLY
    }

    boolean definitionExists(String tenantId, String key,
                             SeedPolicy seedPolicy);
}
