package com.example.spike.engineshared.api;

/**
 * Driven port (step 7c, cluster B): modeling's authoring validators
 * ask whether a form/page definition exists in a tenant, without
 * depending on the form/page modules (core must not depend on
 * platform). Only the owning module (modeling) and the adapter
 * modules (form, page) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist. Each adapter bean
 * serves exactly one {@link Kind} and is injected by qualifier
 * ({@code formReferenceCatalog} / {@code pageReferenceCatalog}), so a
 * missing adapter fails startup instead of silently resolving.
 *
 * <p>Contract (design step 7 §4.1 — the seed asymmetry is behaviour
 * and must not be normalised away):
 * <ul>
 *   <li>Form, {@link SeedPolicy#COUNT_AS_EXISTING} (BPMN validate):
 *       a plain latest-version repository read; never writes. Unlike
 *       the SLA seed, an unmaterialised form seed does <em>not</em>
 *       count as existing here — BPMN validate warns on it, exactly
 *       as before the port.</li>
 *   <li>Form, {@link SeedPolicy#MATERIALISE} (Spring-wired CMMN
 *       validate): for the seed key only, materialise the seed first
 *       ({@code ensureSeed}, insert-only) and only then read. A CMMN
 *       validate through this policy is therefore not a pure read.</li>
 *   <li>Form/page, {@link SeedPolicy#STORED_ONLY} (hand-built CMMN
 *       checker, page existence): stored rows only; never writes.</li>
 *   <li>The tenant is passed through verbatim (raw tenant, no
 *       effective-tenant normalisation), as both validators did
 *       before the port. Seed materialisation maps a blank/null
 *       tenant to the default tenant inside the form module while
 *       the repository read uses the tenant exactly as given; both
 *       halves of that asymmetry are pre-existing behaviour.</li>
 *   <li>Exceptions propagate unchanged; the adapter must not catch
 *       and must not substitute a fail-open/fail-closed verdict.</li>
 *   <li>The tenant must come from the caller's authenticated
 *       context, never from a request payload: MATERIALISE is a
 *       write capability scoped to whatever tenant is passed.</li>
 * </ul>
 *
 * <p>Notification/decisionService kinds (step 7c, cluster A;
 * qualifiers {@code notificationReferenceCatalog} /
 * {@code decisionServiceReferenceCatalog}): both validators pass
 * {@link SeedPolicy#COUNT_AS_EXISTING} with the raw tenant and
 * never write. The latest version must exist and not be
 * soft-deleted; the notification seed counts as existing while
 * no version exists (it materialises unconditionally on first
 * runtime use) but not after soft-delete; the decision seed
 * counts only where the tenant carries its DMN, which the caller
 * reports through the {@code seedDmnPresent} overload below
 * ({@code null} = no definition directory, seed exempt as
 * before the port). A null tenant/key reads as resolvable
 * (structural validation only). Cross-tenant keys read as
 * missing.
 */
public interface ReferenceCatalogPort {

    /**
     * DMN key the decision-service seed evaluates. The caller
     * needs it to compute {@code seedDmnPresent} from its own
     * definition directory without importing the decisionservice
     * module; pinned equal to the decisionservice seed constant
     * by test (step 7c cluster A).
     */
    String DECISION_SEED_DMN_KEY = "loanDecision";

    /** Which reference kind an adapter bean serves. */
    enum Kind {
        FORM,
        PAGE,
        NOTIFICATION,
        DECISION_SERVICE
    }

    /** How the lazily-materialised seed definition counts. */
    enum SeedPolicy {
        /** Read-only check; never writes (BPMN validate). */
        COUNT_AS_EXISTING,
        /** Materialise the seed first, then read (CMMN validate). */
        MATERIALISE,
        /** Stored rows only; never writes (hand-built wiring). */
        STORED_ONLY
    }

    boolean resolvable(String tenantId, String key, Kind kind,
                       SeedPolicy seedPolicy);

    /**
     * As {@link #resolvable(String, String, Kind, SeedPolicy)},
     * with the decision-seed DMN presence the caller read from
     * its own definition directory. Only
     * {@link Kind#DECISION_SERVICE} reads it; other kinds ignore
     * it and callers pass {@code null}.
     */
    default boolean resolvable(String tenantId, String key, Kind kind,
                               SeedPolicy seedPolicy,
                               Boolean seedDmnPresent) {
        return resolvable(tenantId, key, kind, seedPolicy);
    }
}
