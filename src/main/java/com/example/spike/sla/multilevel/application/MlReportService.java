package com.example.spike.sla.multilevel.application;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.api.MlViews;
import com.example.spike.sla.multilevel.domain.MlConstants;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import com.example.spike.sla.multilevel.persistence.MlPauseEntity;
import com.example.spike.sla.multilevel.persistence.MlPauseRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-level reporting with a separate roll-up (phase 2/3): parallel
 * runs of the same level are unioned by interval so overlapping
 * business/elapsed time is counted once; breach time is never summed
 * across levels. Anti-gaming counter-metrics (reopen rate, pause by
 * reason, customer-perceived elapsed without pause, nudge/supplement,
 * CSAT) and breach-credit data (month/level/consecutive months) are
 * reported alongside on-time rates. The software imposes no policy:
 * thresholds and credits are the customer's own.
 */
@Service
public class MlReportService {

    private final MlClockRepository clocks;
    private final MlPauseRepository pauses;
    private final MlClockService clockService;
    private final MlCalendarResolver calendars;

    public MlReportService(MlClockRepository clocks, MlPauseRepository pauses,
                           MlClockService clockService, MlCalendarResolver calendars) {
        this.clocks = clocks;
        this.pauses = pauses;
        this.clockService = clockService;
        this.calendars = calendars;
    }

    private record Interval(Instant from, Instant to) {
    }

    @Transactional(readOnly = true)
    public MlViews.ReportView report(String tenantId, String subjectId, Instant at) {
        Instant when = at == null ? Instant.now() : at;
        boolean noSubject = subjectId == null || subjectId.isBlank();
        List<MlClockEntity> scanned = noSubject
                ? clocks.findByTenantIdOrderByIdAsc(tenantId,
                        PageRequest.of(0, MlConstants.SCAN_CAP + 1))
                : clocks.findByTenantIdAndSubjectIdOrderByIdAsc(tenantId, subjectId);
        boolean scanTruncated = noSubject
                && scanned.size() > MlConstants.SCAN_CAP;
        List<MlClockEntity> all = scanTruncated
                ? scanned.subList(0, MlConstants.SCAN_CAP) : scanned;
        Map<Long, List<MlPauseEntity>> pausesByClock = new LinkedHashMap<>();
        if (!all.isEmpty()) {
            for (MlPauseEntity pause : pauses.findByTenantIdAndClockIdInOrderByIdAsc(
                    tenantId, all.stream().map(MlClockEntity::getId).toList())) {
                pausesByClock.computeIfAbsent(pause.getClockId(), k -> new ArrayList<>())
                        .add(pause);
            }
        }

        Map<String, List<MlClockEntity>> byLevel = new LinkedHashMap<>();
        for (MlClockEntity clock : all) {
            byLevel.computeIfAbsent(clock.getLevel(), k -> new ArrayList<>()).add(clock);
        }

        List<MlViews.LevelReport> levelReports = new ArrayList<>();
        for (Map.Entry<String, List<MlClockEntity>> entry : byLevel.entrySet()) {
            levelReports.add(levelReport(entry.getKey(), entry.getValue(),
                    pausesByClock, when));
        }

        // Roll-up (separate from per-level numbers).
        List<MlClockEntity> caseClocks = byLevel.getOrDefault(
                MlConstants.LEVEL_CASE, List.of());
        Double caseOnTimeRate = onTimeRate(caseClocks, when);

        Map<String, Long> stageBreachMinutes = new LinkedHashMap<>();
        for (MlClockEntity stage : byLevel.getOrDefault(MlConstants.LEVEL_STAGE, List.of())) {
            long breach = breachBusinessMinutes(stage, when);
            if (breach > 0) {
                stageBreachMinutes.merge(stage.getScopeKey(), breach, Long::sum);
            }
        }
        String worstStage = null;
        long worstStageMinutes = 0;
        for (Map.Entry<String, Long> entry : stageBreachMinutes.entrySet()) {
            if (entry.getValue() > worstStageMinutes) {
                worstStageMinutes = entry.getValue();
                worstStage = entry.getKey();
            }
        }

        // Denominator = clocks that ever closed (currently closed, or
        // reopened and running again). Reopened clocks are a subset,
        // so the rate can never exceed 1.
        long everClosed = all.stream()
                .filter(c -> MlConstants.CLOSED_STATES.contains(c.getState())
                        || c.getReopenCount() > 0).count();
        long reopenedClocks = all.stream().filter(c -> c.getReopenCount() > 0).count();
        Double reopenRate = everClosed == 0 ? null
                : (double) reopenedClocks / (double) everClosed;

        // Pause minutes by reason: propagated pauses are counted once
        // at their origin clock, and overlapping pauses of one subject
        // and reason are unioned instead of summed.
        Map<String, Long> pauseByReason = new TreeMap<>();
        Map<String, List<Interval>> pauseIntervals = new LinkedHashMap<>();
        Map<String, MlClockEntity> pauseRepresentative = new LinkedHashMap<>();
        for (MlClockEntity clock : all) {
            for (MlPauseEntity pause : pausesByClock.getOrDefault(clock.getId(), List.of())) {
                if (pause.getPropagatedFromClockId() != null) {
                    continue;
                }
                Instant end = pause.getEndedAt() == null ? when : pause.getEndedAt();
                String key = clock.getSubjectId() + "|" + pause.getReasonCode();
                pauseIntervals.computeIfAbsent(key, k -> new ArrayList<>())
                        .add(new Interval(pause.getStartedAt(), end));
                pauseRepresentative.putIfAbsent(key, clock);
            }
        }
        for (Map.Entry<String, List<Interval>> entry : pauseIntervals.entrySet()) {
            String reason = entry.getKey().substring(
                    entry.getKey().indexOf('|') + 1);
            MlClockEntity representative = pauseRepresentative.get(entry.getKey());
            long seconds = 0;
            for (Interval interval : union(entry.getValue())) {
                seconds += clockService.businessSeconds(
                        representative, interval.from(), interval.to());
            }
            pauseByReason.merge(reason, seconds / 60L, Long::sum);
        }

        long perceived = 0;
        for (List<Interval> union : unionBySubject(caseClocks, when).values()) {
            for (Interval interval : union) {
                perceived += Duration.between(interval.from(), interval.to()).getSeconds();
            }
        }

        int nudges = all.stream().mapToInt(MlClockEntity::getNudgeCount).sum();
        int supplements = all.stream().mapToInt(MlClockEntity::getSupplementCount).sum();
        List<Integer> csatScores = all.stream()
                .map(MlClockEntity::getCsatScore).filter(s -> s != null).toList();
        Double csatAverage = csatScores.isEmpty() ? null
                : csatScores.stream().mapToInt(Integer::intValue).average().orElse(0);

        // Breach credit data: breaches by deadline month and level, plus
        // the longest run of consecutive breach months (any level).
        Map<String, Integer> credit = new TreeMap<>();
        java.util.Set<YearMonth> breachMonths = new java.util.TreeSet<>();
        for (MlClockEntity clock : all) {
            if (isBreached(clock, when)) {
                YearMonth month = YearMonth.from(clock.getDeadlineAt()
                        .atZone(calendars.zone(clock.getTimezone())));
                credit.merge(month + "|" + clock.getLevel(), 1, Integer::sum);
                breachMonths.add(month);
            }
        }
        List<MlViews.BreachCredit> breachCredit = credit.entrySet().stream()
                .map(e -> {
                    String[] parts = e.getKey().split("\\|", 2);
                    return new MlViews.BreachCredit(parts[0], parts[1], e.getValue());
                })
                .toList();
        int maxStreak = 0;
        int streak = 0;
        YearMonth previous = null;
        for (YearMonth month : breachMonths) {
            streak = previous != null && month.equals(previous.plusMonths(1))
                    ? streak + 1 : 1;
            maxStreak = Math.max(maxStreak, streak);
            previous = month;
        }

        return new MlViews.ReportView(when, subjectId, levelReports, caseOnTimeRate,
                worstStage, worstStageMinutes, reopenRate, pauseByReason, perceived,
                nudges, supplements, csatAverage, csatScores.size(),
                breachCredit, maxStreak, scanTruncated);
    }

    private MlViews.LevelReport levelReport(String level, List<MlClockEntity> levelClocks,
                                            Map<Long, List<MlPauseEntity>> pausesByClock,
                                            Instant when) {
        int completedRuns = 0;
        int breachedRuns = 0;
        int regulatorBreachedRuns = 0;
        int reopenCount = 0;
        for (MlClockEntity clock : levelClocks) {
            if (MlConstants.STATE_COMPLETED.equals(clock.getState())) {
                completedRuns++;
            }
            if (isBreached(clock, when)) {
                breachedRuns++;
            }
            if (isRegulatorBreached(clock, when)) {
                regulatorBreachedRuns++;
            }
            reopenCount += clock.getReopenCount();
        }
        // Union intervals per subject (parallel runs counted once), then
        // measure business time on a representative clock calendar.
        long unionElapsed = 0;
        long unionBusiness = 0;
        long pauseBusiness = 0;
        Map<String, List<MlClockEntity>> bySubject = new LinkedHashMap<>();
        for (MlClockEntity clock : levelClocks) {
            bySubject.computeIfAbsent(clock.getSubjectId(), k -> new ArrayList<>()).add(clock);
        }
        for (List<MlClockEntity> subjectClocks : bySubject.values()) {
            MlClockEntity representative = subjectClocks.get(0);
            List<Interval> runUnion = union(subjectClocks.stream()
                    .map(c -> new Interval(c.getStartAt(), endOf(c, when))).toList());
            List<Interval> pauseUnion = union(subjectClocks.stream()
                    .flatMap(c -> pausesByClock.getOrDefault(c.getId(), List.of()).stream())
                    .map(p -> new Interval(p.getStartedAt(),
                            p.getEndedAt() == null ? when : p.getEndedAt()))
                    .toList());
            for (Interval interval : runUnion) {
                unionElapsed += Duration.between(interval.from(), interval.to()).getSeconds();
            }
            // Net business time: subtract each clock's own pauses from
            // its own run first, then union the net segments. A pause
            // on one parallel branch must not erase the other branch.
            List<Interval> netSegments = new ArrayList<>();
            for (MlClockEntity clock : subjectClocks) {
                netSegments.addAll(subtract(
                        new Interval(clock.getStartAt(), endOf(clock, when)),
                        pausesByClock.getOrDefault(clock.getId(), List.of())
                                .stream()
                                .map(pause -> new Interval(pause.getStartedAt(),
                                        pause.getEndedAt() == null
                                                ? when : pause.getEndedAt()))
                                .toList()));
            }
            for (Interval interval : union(netSegments)) {
                unionBusiness += clockService.businessSeconds(
                        representative, interval.from(), interval.to());
            }
            for (Interval interval : pauseUnion) {
                pauseBusiness += clockService.businessSeconds(
                        representative, interval.from(), interval.to());
            }
        }
        return new MlViews.LevelReport(level, levelClocks.size(), completedRuns,
                breachedRuns, regulatorBreachedRuns,
                onTimeRate(levelClocks, when), unionElapsed,
                unionBusiness, pauseBusiness, reopenCount);
    }

    private Map<String, List<Interval>> unionBySubject(List<MlClockEntity> subjectClocks,
                                                       Instant when) {
        Map<String, List<Interval>> result = new LinkedHashMap<>();
        Map<String, List<MlClockEntity>> bySubject = new LinkedHashMap<>();
        for (MlClockEntity clock : subjectClocks) {
            bySubject.computeIfAbsent(clock.getSubjectId(), k -> new ArrayList<>()).add(clock);
        }
        for (Map.Entry<String, List<MlClockEntity>> entry : bySubject.entrySet()) {
            result.put(entry.getKey(), union(entry.getValue().stream()
                    .map(c -> new Interval(c.getFirstStartAt(), endOf(c, when))).toList()));
        }
        return result;
    }

    /** Interval union: overlapping/touching intervals merge, counted once. */
    static List<Interval> union(List<Interval> intervals) {
        List<Interval> sorted = intervals.stream()
                .filter(i -> i.to().isAfter(i.from()))
                .sorted(Comparator.comparing(Interval::from))
                .toList();
        List<Interval> merged = new ArrayList<>();
        for (Interval interval : sorted) {
            if (!merged.isEmpty()
                    && !interval.from().isAfter(merged.get(merged.size() - 1).to())) {
                Interval last = merged.remove(merged.size() - 1);
                merged.add(new Interval(last.from(),
                        interval.to().isAfter(last.to()) ? interval.to() : last.to()));
            } else {
                merged.add(interval);
            }
        }
        return merged;
    }

    /** {@code base} minus every cut interval (clipped), as segments. */
    static List<Interval> subtract(Interval base, List<Interval> cuts) {
        List<Interval> segments = new ArrayList<>(List.of(base));
        for (Interval cut : cuts) {
            List<Interval> next = new ArrayList<>();
            for (Interval segment : segments) {
                if (!cut.to().isAfter(segment.from())
                        || !cut.from().isBefore(segment.to())) {
                    next.add(segment);
                    continue;
                }
                if (cut.from().isAfter(segment.from())) {
                    next.add(new Interval(segment.from(), cut.from()));
                }
                if (cut.to().isBefore(segment.to())) {
                    next.add(new Interval(cut.to(), segment.to()));
                }
            }
            segments = next;
        }
        return segments.stream().filter(i -> i.to().isAfter(i.from())).toList();
    }

    private Instant endOf(MlClockEntity clock, Instant when) {
        return clock.getClosedAt() == null ? when : clock.getClosedAt();
    }

    private boolean isBreached(MlClockEntity clock, Instant when) {
        // Paused clocks are frozen (deadline shifts on resume): not
        // breached, no breach credit. Cancelled after the deadline
        // still counts as breached so cancelling cannot erase it.
        return !MlConstants.STATE_PAUSED.equals(clock.getState())
                && endOf(clock, when).isAfter(clock.getDeadlineAt());
    }

    private boolean isRegulatorBreached(MlClockEntity clock, Instant when) {
        return clock.getRegulatorDeadlineAt() != null
                && endOf(clock, when).isAfter(clock.getRegulatorDeadlineAt());
    }

    private long breachBusinessMinutes(MlClockEntity clock, Instant when) {
        if (!isBreached(clock, when)) {
            return 0;
        }
        return clockService.businessSeconds(
                clock, clock.getDeadlineAt(), endOf(clock, when)) / 60L;
    }

    /**
     * On-time share of COMPLETED runs; null when nothing completed.
     * CANCELLED runs are excluded entirely — cancelling before the
     * deadline is not an on-time completion.
     */
    private Double onTimeRate(List<MlClockEntity> levelClocks, Instant when) {
        long completed = 0;
        long onTime = 0;
        for (MlClockEntity clock : levelClocks) {
            if (MlConstants.STATE_COMPLETED.equals(clock.getState())) {
                completed++;
                if (!clock.getClosedAt().isAfter(clock.getDeadlineAt())) {
                    onTime++;
                }
            }
        }
        return completed == 0 ? null : (double) onTime / (double) completed;
    }

    // ------------------------------------------------------------------
    // Design warnings (never blocking; hard validation lives in create)
    // ------------------------------------------------------------------

    public MlViews.DesignWarningsView designWarnings(MlRequests.DesignWarnings request) {
        Long caseDeadlineInput = request == null ? null
                : MlClockService.parseLong(request.caseDeadlineMinutes(),
                        "caseDeadlineMinutes");
        if (caseDeadlineInput == null || caseDeadlineInput <= 0
                || caseDeadlineInput > MlConstants.MAX_MINUTES) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "caseDeadlineMinutes must be between 1 and "
                            + MlConstants.MAX_MINUTES);
        }
        long caseDeadline = caseDeadlineInput;
        Long caseElapsedInput = MlClockService.parseLong(
                request.caseElapsedMinutes(), "caseElapsedMinutes");
        long caseElapsed = caseElapsedInput == null ? 0 : caseElapsedInput;
        if (caseElapsed < 0 || caseElapsed > MlConstants.MAX_MINUTES) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "caseElapsedMinutes must be between 0 and "
                            + MlConstants.MAX_MINUTES);
        }
        Integer initialUrgency = MlClockService.parseInt(
                request.initialUrgency(), "initialUrgency");
        if (initialUrgency != null && (initialUrgency < 0
                || initialUrgency > MlConstants.URGENCY_MAX)) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "initialUrgency must be between 0 and "
                            + MlConstants.URGENCY_MAX);
        }
        List<MlViews.WarningView> warnings = new ArrayList<>();
        List<MlRequests.StageDesign> stages = request.stages() == null
                ? List.of() : request.stages();
        if (stages.size() > 500) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "stages must contain at most 500 entries");
        }
        java.util.Set<String> stageKeys = new java.util.HashSet<>();
        long sequentialSum = 0;
        long sequentialElapsedBefore = 0;
        for (MlRequests.StageDesign stage : stages) {
            if (stage.key() == null || stage.key().isBlank()
                    || stage.key().length() > MlConstants.MAX_ID_LENGTH
                    || !stageKeys.add(stage.key())) {
                throw new SlaException(MlConstants.ERR_INVALID, 422,
                        "stage keys must be non-blank and unique");
            }
            Long stageDeadline = MlClockService.parseLong(
                    stage.deadlineMinutes(), "stage deadlineMinutes");
            if (stageDeadline == null || stageDeadline <= 0
                    || stageDeadline > MlConstants.MAX_MINUTES) {
                throw new SlaException(MlConstants.ERR_INVALID, 422,
                        "stage deadlineMinutes must be between 1 and "
                                + MlConstants.MAX_MINUTES + " for " + stage.key());
            }
            Long elapsedInput = MlClockService.parseLong(
                    stage.elapsedBeforeMinutes(), "elapsedBeforeMinutes");
            if (elapsedInput != null && (elapsedInput < 0
                    || elapsedInput > MlConstants.MAX_MINUTES)) {
                throw new SlaException(MlConstants.ERR_INVALID, 422,
                        "elapsedBeforeMinutes must be between 0 and "
                                + MlConstants.MAX_MINUTES + " for " + stage.key());
            }
            boolean sequential = !Boolean.FALSE.equals(stage.sequential());
            if (sequential) {
                sequentialSum += stageDeadline;
            }
            long elapsedBefore = elapsedInput != null
                    ? elapsedInput
                    : caseElapsed + (sequential ? sequentialElapsedBefore : 0);
            if (sequential) {
                sequentialElapsedBefore += stageDeadline;
            }
            long remaining = caseDeadline - elapsedBefore;
            if (stageDeadline > remaining) {
                warnings.add(new MlViews.WarningView(
                        MlConstants.WARN_STAGE_EXCEEDS_REMAINING, stage.key(),
                        "Stage deadline " + stageDeadline
                                + "m exceeds the remaining case budget " + remaining + "m"));
            }
        }
        if (sequentialSum > caseDeadline) {
            warnings.add(new MlViews.WarningView(
                    MlConstants.WARN_SEQ_STAGE_SUM_EXCEEDS_CASE, null,
                    "Sequential stage deadlines sum to " + sequentialSum
                            + "m, exceeding the case deadline " + caseDeadline + "m"));
        }
        List<MlRequests.StepDesign> steps = request.steps() == null
                ? List.of() : request.steps();
        if (steps.size() > 500) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "steps must contain at most 500 entries");
        }
        java.util.Set<String> stepKeys = new java.util.HashSet<>();
        for (MlRequests.StepDesign step : steps) {
            if (step.key() == null || step.key().isBlank()
                    || step.key().length() > MlConstants.MAX_ID_LENGTH
                    || !stepKeys.add(step.key())) {
                throw new SlaException(MlConstants.ERR_INVALID, 422,
                        "step keys must be non-blank and unique");
            }
            if (!Boolean.TRUE.equals(step.hasSla())) {
                warnings.add(new MlViews.WarningView(
                        MlConstants.WARN_STEP_WITHOUT_SLA, step.key(),
                        "Step has no SLA inside a case with a deadline commitment"));
            }
        }
        if (initialUrgency != null
                && initialUrgency >= MlConstants.URGENCY_HIGH_INITIAL) {
            warnings.add(new MlViews.WarningView(
                    MlConstants.WARN_HIGH_INITIAL_URGENCY, null,
                    "Initial urgency " + initialUrgency
                            + " saturates the 0-100 scale early"));
        }
        return new MlViews.DesignWarningsView(false, warnings);
    }
}
