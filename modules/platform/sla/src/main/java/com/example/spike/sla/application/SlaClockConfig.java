package com.example.spike.sla.application;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The SLA module's wall clock (S3 fake-clock slice, design §6).
 *
 * <p>Production behaviour is unchanged: the bean is
 * {@link Clock#systemUTC()}. Services that need "now" inject this
 * bean (qualified by {@link #BEAN_NAME}, so another module defining
 * its own {@code Clock} bean later cannot make the injection
 * ambiguous) instead of calling the static {@code Instant.now} directly, so
 * tests can wire a fixed/mutable clock and exercise goal/deadline
 * boundaries deterministically without sleeping or threading an
 * {@code occurredAt} through every call.
 *
 * <p>This is deliberately module-owned, not a kernel bean: each
 * module owns its clock until at least three modules share one
 * (design §6). There is intentionally no endpoint or property to
 * set a fake clock in production — a settable system clock is an
 * attack surface (backdate a breach, dodge escalation), not a test
 * feature; fake clocks exist only in test wiring.
 *
 * <p>{@code SlaClockRatchetTest} guards the migration: the migrated
 * hot-path services must stay at zero direct the static {@code Instant.now}
 * (and friends), the module-wide count may only shrink, and
 * {@code Clock.system*} may appear only here.
 */
@Configuration
public class SlaClockConfig {

    /** Qualifier name of the SLA module's {@link Clock} bean. */
    public static final String BEAN_NAME = "slaClock";

    @Bean(BEAN_NAME)
    public Clock slaClock() {
        return Clock.systemUTC();
    }
}
