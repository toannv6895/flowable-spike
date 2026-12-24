package com.example.spike.sla.shadow;

/**
 * Shadow differential (gated clock-core unification evidence):
 * property names, divergence categories and the shadow API base.
 * Strings live here, not inline in services (production structure).
 */
public final class ShadowConstants {

    /** Master switch. Only the literal {@code true} enables shadow. */
    public static final String PROP_ENABLED = "sla.shadow.enabled";
    /** Comma-separated tenant allowlist. Empty means no tenant. */
    public static final String PROP_TENANTS = "sla.shadow.tenants";

    public static final String API_BASE = "/api/sla/shadow";

    public static final String SOURCE_CLASSIC = "CLASSIC";
    public static final String SOURCE_ML = "ML";

    /** Both cores produce the identical due instant. */
    public static final String CAT_MATCH = "MATCH";
    /** Classic rounds remaining up by one second per suspend. */
    public static final String CAT_ROUNDING_1S = "ROUNDING_1S";
    /** Breached at pause start: both cores cap the shift at the
     *  pause start (slice A); residual divergence lands here. */
    public static final String CAT_BREACHED_FREEZE_VS_SHIFT =
            "BREACHED_FREEZE_VS_SHIFT";
    /** Pause entirely outside working time: ML shifts 0, classic +1s. */
    public static final String CAT_PAUSE_OUTSIDE_WORKING =
            "PAUSE_OUTSIDE_WORKING";
    /** Live due differs from the semantics of its own core: drift. */
    public static final String CAT_ACTUAL_MISMATCH = "ACTUAL_MISMATCH";
    /** Any other divergence; needs a named category before cutover. */
    public static final String CAT_OTHER = "OTHER";

    private ShadowConstants() {
    }
}
