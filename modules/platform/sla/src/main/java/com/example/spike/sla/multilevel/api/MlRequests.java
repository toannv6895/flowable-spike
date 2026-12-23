package com.example.spike.sla.multilevel.api;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Multilevel SLA request payloads. {@code occurredAt}/{@code at} let a
 * caller state the business instant an action refers to (backfill and
 * deterministic verification); the audit history records both the
 * business instant and the wall-clock creation time, so backdating is
 * visible, never silent. When omitted, the server clock is used.
 * Business instants must not be future-dated (beyond a small skew),
 * must not precede the clock entry, and must be monotonic per clock.
 *
 * <p>Numeric fields are declared as {@link String} on purpose: JSON
 * numbers coerce to their literal text, so a fractional value such as
 * {@code 1.5} reaches the service as {@code "1.5"} and is rejected
 * with 422 by strict parsing instead of being silently truncated to
 * {@code 1} by numeric coercion. Integral JSON numbers keep working
 * unchanged for existing clients.
 */
public final class MlRequests {

    private MlRequests() {
    }

    /**
     * Enter a level/scope: opens a new run. Start is either the default
     * (occurredAt/now), a business property datetime ({@code startAt}),
     * or a timed delay ({@code delayMinutes} after occurredAt/now).
     * Anchor PARENT/ROOT measures milestones from the parent/root CASE
     * clock start instead of this run's own entry.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateClock(
            String subjectId,
            String parentSubjectId,
            String rootSubjectId,
            String level,
            String scopeKey,
            String taskId,
            String anchor,
            String goalMinutes,
            String deadlineMinutes,
            String passedIntervalMinutes,
            String passedMaxRepeats,
            String regulatorDeadlineMinutes,
            String calendarPreset,
            String timezone,
            String holidayCalendarKey,
            String initialUrgency,
            String recipient,
            Instant startAt,
            String delayMinutes,
            Instant occurredAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Lifecycle(Instant occurredAt, String expectedVersion,
                            String outcome, String note) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pause(String reasonCode, String note, Instant occurredAt,
                        String expectedVersion, Boolean includeTasks,
                        String plannedBusinessMinutes, String approverId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Resume(Instant occurredAt, String expectedVersion,
                         String approverId, String note) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Evaluate(Instant at, List<String> recipients,
                           String windowMinutes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OverrideRequest(String extensionBusinessMinutes, String reason,
                                  String expectedVersion, Instant occurredAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Decide(String expectedVersion, Instant occurredAt, String note) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Nudge(String kind, Instant occurredAt, String note,
                        String expectedVersion) {
    }

    /** CSAT is a data field + API for the customer to wire [own decision].
     *  Re-recording over an existing score requires expectedVersion. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Csat(String score, String comment, Instant occurredAt,
                       String expectedVersion) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecalcPreview(String holidayCalendarKey, String calendarPreset,
                                String timezone) {
    }

    /** Design-time shape for non-blocking warnings. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DesignWarnings(String caseDeadlineMinutes, String caseElapsedMinutes,
                                 String initialUrgency,
                                 List<StageDesign> stages, List<StepDesign> steps) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StageDesign(String key, String deadlineMinutes, Boolean sequential,
                              String elapsedBeforeMinutes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StepDesign(String key, Boolean hasSla) {
    }
}
