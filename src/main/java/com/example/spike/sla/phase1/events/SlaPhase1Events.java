package com.example.spike.sla.phase1.events;

import java.time.Instant;
import java.util.List;

import com.example.spike.sla.phase1.domain.Phase1Constants;

/**
 * Internal event contract for SLA phase 1 (architect boundary: the
 * platform SLA module communicates by public contract + internal
 * events, never by reaching into core internals). Events are
 * in-process Spring application events today; the shape (tenant,
 * scope, version, occurredAt) is the outbox-ready contract for the
 * architect roadmap step "SLA event-driven".
 *
 * <p>Only {@link EscalationTemplateExpanded} is published by phase 1
 * (on the expand call). The remaining records are the frozen contract
 * the core/timer side will publish when it adopts the boundary;
 * consumers must tolerate unknown future subtypes.
 */
public final class SlaPhase1Events {

    private SlaPhase1Events() {
    }

    public sealed interface Event permits EscalationTemplateExpanded,
            SlaAtRiskDetected, SlaBreachedObserved, UrgencyRecomputed {
        String tenantId();

        Instant occurredAt();

        default int version() {
            return Phase1Constants.EVENT_VERSION;
        }
    }

    /** A repeating-escalation template was expanded to core steps. */
    public record EscalationTemplateExpanded(String tenantId,
                                             String templateKey,
                                             List<String> stepIds,
                                             String actor,
                                             Instant occurredAt)
            implements Event {
    }

    /** An active instance entered the at-risk window. */
    public record SlaAtRiskDetected(String tenantId, long instanceId,
                                    String scopeType, String scopeId,
                                    Instant dueAt, int urgency,
                                    Instant occurredAt) implements Event {
    }

    /** A reaction/completion breach was observed in audit. */
    public record SlaBreachedObserved(String tenantId, long instanceId,
                                      String scopeType, String scopeId,
                                      String dueKind, Instant occurredAt)
            implements Event {
    }

    /** Urgency for an instance changed materially. */
    public record UrgencyRecomputed(String tenantId, long instanceId,
                                    int previousUrgency, int urgency,
                                    Instant occurredAt) implements Event {
    }
}
