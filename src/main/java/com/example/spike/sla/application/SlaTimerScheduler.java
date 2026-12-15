package com.example.spike.sla.application;

import java.time.Instant;
import java.util.Set;

/**
 * Schedules SLA timers (escalation, breach marking, suspend auto-resume).
 * Implementations must be persistent across restarts and must not fire a
 * timer twice. stepId is set only for ESCALATION timers.
 */
public interface SlaTimerScheduler {

    void schedule(Long slaInstanceId, String kind, String stepId, Instant fireAt);

    void cancel(Long slaInstanceId, Set<String> kinds);

    void cancelAll(Long slaInstanceId);
}
