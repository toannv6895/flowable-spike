package com.example.spike.sla.multilevel.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Multilevel SLA response views. */
public final class MlViews {

    private MlViews() {
    }

    public record ClockView(
            Long id, String tenantId, String subjectId, String parentSubjectId,
            String rootSubjectId, String level, String scopeKey, String taskId,
            int runNumber, String state, String anchorType, String anchorSubjectId,
            Instant startAt, Instant enteredAt, Instant firstStartAt,
            Long goalMinutes, long deadlineMinutes, Long passedIntervalMinutes,
            Integer passedMaxRepeats, Instant goalAt, Instant deadlineAt,
            List<Instant> passedDeadlineAts, Instant regulatorDeadlineAt,
            String calendarPreset, String timezone, String holidayCalendarKey,
            int initialUrgency, int urgency, String recipient, boolean overridden,
            int reopenCount, long carriedBusinessSeconds,
            int nudgeCount, int supplementCount, Integer csatScore,
            Instant closedAt, long version,
            long businessElapsedSeconds, long elapsedSeconds,
            long customerPerceivedElapsedSeconds, long pauseBusinessSeconds,
            boolean breached, boolean regulatorBreached,
            OverrideView pendingOverride) {
    }

    /** Clock list page: {@code scanTruncated} is true when the
     *  tenant-wide (no-subject) DB scan cap cut the result (AG-3);
     *  each clock already carries its pending override, so clients
     *  need no per-clock override request. */
    public record ClockListView(List<ClockView> clocks,
                                boolean scanTruncated) {
    }

    public record EventView(Long id, Long clockId, String eventType, String actor,
                            String reasonCode, String note, String detail,
                            Instant occurredAt, Instant createdAt) {
    }

    public record PauseView(Long id, Long clockId, String reasonCode, String note,
                            String actor, String approverId,
                            Long propagatedFromClockId,
                            Instant startedAt, Instant endedAt) {
    }

    public record OverrideView(Long id, Long clockId, String state,
                               long extensionBusinessMinutes, String reason,
                               String requestedBy, String decidedBy,
                               Instant previewOldDeadlineAt,
                               Instant previewNewDeadlineAt,
                               Instant decidedAt, Instant createdAt) {
    }

    public record EscalationAction(String milestone, String action,
                                   String recipient, boolean deduped) {
    }

    public record EvaluateView(Long clockId, boolean suppressed,
                               String suppressionReason,
                               List<String> milestonesCrossed,
                               List<EscalationAction> actions,
                               int notificationsCreated, int notificationsDeduped,
                               int urgency) {
    }

    public record RecalcPreviewView(Long clockId, Instant currentGoalAt,
                                    Instant currentDeadlineAt,
                                    Instant previewGoalAt, Instant previewDeadlineAt,
                                    String calendarPreset, String timezone,
                                    String holidayCalendarKey) {
    }

    public record WarningView(String code, String scopeKey, String message) {
    }

    public record DesignWarningsView(boolean blocking, List<WarningView> warnings) {
    }

    public record LevelReport(String level, int runs, int completedRuns,
                              int breachedRuns, int regulatorBreachedRuns,
                              Double onTimeRate,
                              long unionElapsedSeconds, long unionBusinessSeconds,
                              long pauseBusinessSeconds, int reopenCount) {
    }

    public record BreachCredit(String month, String level, int breaches) {
    }

    /**
     * Per-level report plus a separate roll-up. Breach time is never
     * summed across levels into one number; parallel runs of the same
     * level are unioned so overlapping time is counted once.
     */
    public record ReportView(
            Instant at, String subjectId, List<LevelReport> levels,
            Double caseOnTimeRate, String worstStageScopeKey,
            long worstStageBreachBusinessMinutes,
            Double reopenRate, Map<String, Long> pauseBusinessMinutesByReason,
            long customerPerceivedElapsedSeconds,
            int nudgeCount, int supplementCount,
            Double csatAverage, int csatCount,
            List<BreachCredit> breachCredit,
            int maxConsecutiveBreachMonths,
            boolean scanTruncated) {
    }
}
