package com.example.spike.work.application;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Sample seed gate (P0, design §3.5 / DL-P0-10).
 *
 * <p>{@code spike.sample.enabled}: explicit value wins; empty means
 * "dev profile only". Outside dev the sample runners are no-ops and
 * the three sample endpoints answer 404 {@code NOT_FOUND} as if the
 * route did not exist. {@code prod} + {@code enabled=true} is a
 * startup failure — sample definitions (fixed assignee, sample
 * variables) must never be deployable into a production tenant by a
 * plain Work user.
 */
@Component
public class SampleGate {

    private final boolean enabled;

    @Autowired
    public SampleGate(Environment environment) {
        boolean prod = environment.acceptsProfiles(Profiles.of("prod"));
        String configured = environment.getProperty("spike.sample.enabled");
        if (configured == null || configured.isBlank()) {
            this.enabled = devActive(environment);
        } else {
            this.enabled = Boolean.parseBoolean(configured.trim());
        }
        if (prod && this.enabled) {
            throw new IllegalStateException(
                    "spike.sample.enabled=true is not allowed in prod; "
                            + "sample seed must stay off in production");
        }
    }

    /** Test constructor with an explicit decision. */
    public SampleGate(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * Dev = {@code dev} profile active, or no explicit profile at all
     * (integrator sets {@code spring.profiles.default=dev}; any
     * explicit non-dev profile — prod, postgres — is not dev).
     */
    static boolean devActive(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("dev"))
                || environment.getActiveProfiles().length == 0;
    }
}
