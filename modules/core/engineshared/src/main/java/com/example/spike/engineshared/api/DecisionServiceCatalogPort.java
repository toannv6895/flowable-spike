package com.example.spike.engineshared.api;

import java.util.List;

/**
 * Driven port (step 7c, cluster A): packaged-decision lookup for
 * a referenced decision service, without core depending on the
 * decisionservice module. Two measured callers share one lookup
 * and keep their distinct historical semantics through the DTO:
 * <ul>
 *   <li>CMMN validate ({@code CmmnReferenceChecker}) passes the
 *       effective tenant (null/blank → {@code default}) and reads
 *       {@code exists} + {@code packaged}: seed unsaved → exists
 *       with the default packaged DMN; soft-deleted → not exists,
 *       packaged empty; broken stored content → exists, packaged
 *       empty (it fails at runtime too, reported as a service
 *       with no runnable decisions). Structural wiring (no port)
 *       stays in the caller: exists=true, packaged=null, so the
 *       packaged check is skipped rather than invented.</li>
 *   <li>The referenced-DMN ensurer passes the tenant verbatim and
 *       reads the packaged DMN keys plus {@code seedFallback}:
 *       when the seed service has no live stored version (absent
 *       or soft-deleted) the runtime seed materialisation would
 *       still evaluate {@link ReferenceCatalogPort#DECISION_SEED_DMN_KEY},
 *       so the ensurer ensures that DMN even though validate
 *       reports a soft-deleted seed as not existing. That
 *       asymmetry is pre-existing behaviour, preserved verbatim;
 *       broken content yields no keys.</li>
 * </ul>
 * The adapter must not normalise the tenant, must not write
 * (no seed materialisation on lookup), and exceptions propagate
 * unchanged. Cross-tenant keys read as missing.
 */
public interface DecisionServiceCatalogPort {

    /** One DMN decision a decision service packages. */
    record PackagedDecision(String decisionKey, String decisionId) {
    }

    /**
     * @param exists latest version live, or the seed before its
     *        first materialisation
     * @param packaged DMN decisions the service runs, in stored
     *        entry order, duplicates kept; empty when not exists
     *        or the stored content is unreadable
     * @param seedFallback the key is the seed service and it has
     *        no live stored version (absent or soft-deleted), so
     *        runtime materialisation would evaluate the seed DMN
     */
    record DecisionServiceReference(boolean exists,
                                    List<PackagedDecision> packaged,
                                    boolean seedFallback) {
    }

    DecisionServiceReference lookup(String tenantId, String key);
}
