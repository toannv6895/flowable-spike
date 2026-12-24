package com.example.spike.sla.multilevel.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.audit.api.AuditDefaults;

import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.application.SlaPendingSignalService;
import com.example.spike.sla.application.SlaAccessControl;
import com.example.spike.sla.application.SlaClockConfig;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.domain.WorkingSchedule;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.api.MlViews;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import com.example.spike.sla.multilevel.persistence.MlEventEntity;
import com.example.spike.sla.multilevel.persistence.MlEventRepository;
import com.example.spike.sla.multilevel.persistence.MlNotificationEntity;
import com.example.spike.sla.multilevel.persistence.MlNotificationRepository;
import com.example.spike.sla.multilevel.persistence.MlOverrideEntity;
import com.example.spike.sla.multilevel.persistence.MlOverrideRepository;
import com.example.spike.sla.multilevel.persistence.MlPauseEntity;
import com.example.spike.sla.multilevel.persistence.MlPauseRepository;
import com.example.spike.sla.shadow.ClockCoreSemantics;
import com.example.spike.sla.shadow.ShadowConstants;
import com.example.spike.sla.shadow.ShadowDifferentialService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;

/**
 * Multilevel SLA clock lifecycle (phase 2 + phase 3 core).
 *
 * Invariants: every level runs an independent clock; re-entry opens a
 * new run; STEP overrides PROCESS escalations for the same task without
 * cancelling the process clock; pause uses a closed reason-code set,
 * propagates CASE -&gt; current STAGE only (tasks only when explicitly
 * chosen), never moves the regulator deadline; deadline extension
 * needs a different approver; close/reopen carries the old age over;
 * history is append-only (no update/delete API anywhere).
 * All reads/writes are tenant-scoped: a clock of another tenant is
 * indistinguishable from a missing one (404).
 *
 * <p>Anti-gaming hardening (QA1/QA2 fix round): business instants are
 * never future-dated, never before clock entry and monotonic per
 * clock; long/cumulative pauses need a real org-directory approver
 * who is neither the pause actor nor the resumer; urgency boosts
 * apply once per milestone; regulator milestones escalate even while
 * paused; every event also lands in unified audit and escalation
 * actions are executed post-commit (see MlEscalationActionListener).
 * Concurrency invariants are database-backed (@Version + unique
 * active-run / open-pause keys), conflicts surface as 409.
 */
@Service
public class MlClockService {

    private final MlClockRepository clocks;
    private final MlEventRepository events;
    private final MlPauseRepository pauses;
    private final MlOverrideRepository overrides;
    private final MlNotificationRepository notifications;
    private final BusinessCalendarEngine engine;
    private final MlCalendarResolver calendars;
    private final AuditTrail unifiedAudit;
    private final OrgDirectory orgDirectory;
    private final ApplicationEventPublisher eventPublisher;
    // Named wallClock, not clock: most methods hold a local
    // MlClockEntity named clock, which would shadow the field.
    private final Clock wallClock;
    private final ClockCoreSemantics semantics;
    // Shadow differential observer; null until Spring wires it,
    // and a no-op unless the fail-closed gate allows the tenant.
    private ShadowDifferentialService shadow;

    public MlClockService(MlClockRepository clocks, MlEventRepository events,
                          MlPauseRepository pauses, MlOverrideRepository overrides,
                          MlNotificationRepository notifications,
                          BusinessCalendarEngine engine, MlCalendarResolver calendars,
                          AuditTrail unifiedAudit,
                          OrgDirectory orgDirectory,
                          ApplicationEventPublisher eventPublisher,
                          @Qualifier(SlaClockConfig.BEAN_NAME) Clock wallClock) {
        this.clocks = clocks;
        this.events = events;
        this.pauses = pauses;
        this.overrides = overrides;
        this.notifications = notifications;
        this.engine = engine;
        this.calendars = calendars;
        this.unifiedAudit = unifiedAudit;
        this.orgDirectory = orgDirectory;
        this.eventPublisher = eventPublisher;
        this.wallClock = wallClock;
        this.semantics = new ClockCoreSemantics(engine);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setShadowDifferential(ShadowDifferentialService shadow) {
        this.shadow = shadow;
    }

    /**
     * The single "now" source for this service (S3): every default
     * occurredAt/at, created/updated stamp and the checkNotFuture
     * judgement read the injected SLA clock, never the static Instant.now
     * directly, so tests can fix time. Guarded by
     * SlaClockRatchetTest.
     */
    private Instant now() {
        return wallClock.instant();
    }

    // ------------------------------------------------------------------
    // Create / enter
    // ------------------------------------------------------------------

    @Transactional
    public MlViews.ClockView create(String tenantId, String actor,
                                    MlRequests.CreateClock request) {
        if (request == null) {
            throw invalid("Request body is required");
        }
        checkTenant(tenantId);
        String subjectId = requireText(request.subjectId(), "subjectId");
        checkLength(subjectId, MlConstants.MAX_ID_LENGTH, "subjectId");
        checkLength(request.parentSubjectId(), MlConstants.MAX_ID_LENGTH,
                "parentSubjectId");
        checkLength(request.rootSubjectId(), MlConstants.MAX_ID_LENGTH,
                "rootSubjectId");
        checkLength(request.taskId(), MlConstants.MAX_ID_LENGTH, "taskId");
        checkLength(request.recipient(), MlConstants.MAX_ID_LENGTH, "recipient");
        checkLength(request.calendarPreset(), MlConstants.MAX_SHORT_LENGTH,
                "calendarPreset");
        checkLength(request.timezone(), MlConstants.MAX_SHORT_LENGTH, "timezone");
        checkLength(request.holidayCalendarKey(), MlConstants.MAX_KEY_LENGTH,
                "holidayCalendarKey");
        String level = requireText(request.level(), "level");
        if (!MlConstants.LEVELS.contains(level)) {
            throw invalid("level must be one of " + MlConstants.LEVELS);
        }
        String scopeKey = request.scopeKey() == null || request.scopeKey().isBlank()
                ? level : request.scopeKey();
        checkLength(scopeKey, MlConstants.MAX_ID_LENGTH, "scopeKey");
        long deadlineMinutes = requireMinutes(request.deadlineMinutes(),
                "deadlineMinutes");
        Long goalMinutes = parseLong(request.goalMinutes(), "goalMinutes");
        if (goalMinutes != null) {
            requireMinutes(goalMinutes, "goalMinutes");
            if (goalMinutes >= deadlineMinutes) {
                throw invalid("goalMinutes must be less than deadlineMinutes");
            }
        }
        Long passedInterval = parseLong(request.passedIntervalMinutes(),
                "passedIntervalMinutes");
        Integer passedMax = parseInt(request.passedMaxRepeats(),
                "passedMaxRepeats");
        if ((passedInterval == null) != (passedMax == null)) {
            throw invalid("passedIntervalMinutes and passedMaxRepeats must be given together; "
                    + "unbounded Passed Deadline repeats are not allowed");
        }
        if (passedInterval != null) {
            requireMinutes(passedInterval, "passedIntervalMinutes");
            if (passedMax <= 0 || passedMax > MlConstants.PASSED_MAX_REPEATS_LIMIT) {
                throw invalid("passedMaxRepeats must be between 1 and "
                        + MlConstants.PASSED_MAX_REPEATS_LIMIT);
            }
        }
        Long regulatorMinutes = parseLong(request.regulatorDeadlineMinutes(),
                "regulatorDeadlineMinutes");
        if (regulatorMinutes != null) {
            requireMinutes(regulatorMinutes, "regulatorDeadlineMinutes");
        }
        Integer initialUrgencyInput = parseInt(request.initialUrgency(),
                "initialUrgency");
        int initialUrgency = initialUrgencyInput == null
                ? MlConstants.URGENCY_DEFAULT : initialUrgencyInput;
        if (initialUrgency < 0 || initialUrgency > MlConstants.URGENCY_MAX) {
            throw invalid("initialUrgency must be between 0 and " + MlConstants.URGENCY_MAX);
        }
        Long delayMinutes = parseLong(request.delayMinutes(), "delayMinutes");
        if (request.startAt() != null && delayMinutes != null) {
            throw invalid("Give either startAt or delayMinutes, not both");
        }
        if (delayMinutes != null && (delayMinutes < 0
                || delayMinutes > MlConstants.MAX_MINUTES)) {
            throw invalid("delayMinutes must be between 0 and "
                    + MlConstants.MAX_MINUTES);
        }
        String anchor = request.anchor() == null || request.anchor().isBlank()
                ? MlConstants.ANCHOR_SELF : request.anchor();
        if (!MlConstants.ANCHORS.contains(anchor)) {
            throw invalid("anchor must be one of " + MlConstants.ANCHORS);
        }
        String preset = calendars.effectivePreset(request.calendarPreset());
        WorkingSchedule schedule = calendars.schedule(preset);
        ZoneId zone = calendars.zone(request.timezone());
        HolidayCalendar holidays = calendars.holidays(tenantId, request.holidayCalendarKey());

        Instant occurredAt = request.occurredAt() == null ? now() : request.occurredAt();
        checkNotFuture(occurredAt, "occurredAt");
        Instant enteredAt = request.startAt() != null ? request.startAt()
                : delayMinutes != null
                        ? occurredAt.plus(Duration.ofMinutes(delayMinutes))
                        : occurredAt;

        String anchorSubjectId = subjectId;
        Instant anchorStart = enteredAt;
        if (MlConstants.ANCHOR_PARENT.equals(anchor)) {
            anchorSubjectId = requireText(request.parentSubjectId(),
                    "parentSubjectId is required for anchor PARENT");
            anchorStart = anchorClockStart(tenantId, anchorSubjectId);
        } else if (MlConstants.ANCHOR_ROOT.equals(anchor)) {
            anchorSubjectId = requireText(request.rootSubjectId(),
                    "rootSubjectId is required for anchor ROOT");
            anchorStart = anchorClockStart(tenantId, anchorSubjectId);
        }

        List<MlClockEntity> runs = clocks
                .findByTenantIdAndSubjectIdAndLevelAndScopeKeyOrderByRunNumberDesc(
                        tenantId, subjectId, level, scopeKey);
        for (MlClockEntity run : runs) {
            if (MlConstants.ACTIVE_STATES.contains(run.getState())) {
                throw new SlaException(MlConstants.ERR_STATE, 409,
                        "An active " + level + " clock already exists for scope " + scopeKey
                                + " (run " + run.getRunNumber() + "); exit it before re-entry");
            }
        }
        int runNumber = runs.isEmpty() ? 1 : runs.get(0).getRunNumber() + 1;

        MlClockEntity clock = new MlClockEntity();
        clock.setTenantId(tenantId);
        clock.setSubjectId(subjectId);
        clock.setParentSubjectId(request.parentSubjectId());
        clock.setRootSubjectId(request.rootSubjectId());
        clock.setLevel(level);
        clock.setScopeKey(scopeKey);
        clock.setTaskId(request.taskId());
        clock.setRunNumber(runNumber);
        clock.setState(MlConstants.STATE_RUNNING);
        clock.setAnchorType(anchor);
        clock.setAnchorSubjectId(anchorSubjectId);
        clock.setStartAt(anchorStart);
        clock.setEnteredAt(enteredAt);
        clock.setFirstStartAt(anchorStart);
        clock.setGoalMinutes(goalMinutes);
        clock.setDeadlineMinutes(deadlineMinutes);
        clock.setPassedIntervalMinutes(passedInterval);
        clock.setPassedMaxRepeats(passedMax);
        clock.setGoalAt(goalMinutes == null ? null
                : addMinutes(anchorStart, goalMinutes, zone, schedule, holidays));
        clock.setDeadlineAt(addMinutes(anchorStart, deadlineMinutes, zone, schedule, holidays));
        clock.setRegulatorDeadlineAt(regulatorMinutes == null ? null
                : addMinutes(anchorStart, regulatorMinutes,
                        zone, schedule, holidays));
        clock.setCalendarPreset(preset);
        clock.setTimezone(request.timezone() == null || request.timezone().isBlank()
                ? SlaDefaults.DEFAULT_TIMEZONE : request.timezone());
        clock.setHolidayCalendarKey(request.holidayCalendarKey());
        clock.setInitialUrgency(initialUrgency);
        clock.setUrgency(initialUrgency);
        clock.setRecipient(request.recipient());
        clock.setCreatedBy(actor);
        // One instant for the whole create: created and updated
        // stamps must agree exactly, not differ by the gap between
        // two now() calls.
        Instant createdAt = now();
        clock.setCreatedAt(createdAt);
        clock.setUpdatedAt(createdAt);
        clock.setActiveKey(activeKey(tenantId, subjectId, level, scopeKey));
        // Flush so a concurrent create of the same active scope fails
        // here as a constraint violation (mapped to 409), not at commit.
        clocks.saveAndFlush(clock);
        record(clock, MlConstants.EVENT_CREATED, actor, null, null,
                "run=" + runNumber + " anchor=" + anchor, occurredAt);
        applyStepProcessOverride(tenantId, actor, clock, occurredAt);
        return view(clock, occurredAt);
    }

    private Instant anchorClockStart(String tenantId, String anchorSubjectId) {
        return clocks.findFirstByTenantIdAndSubjectIdAndLevelOrderByRunNumberDesc(
                        tenantId, anchorSubjectId, MlConstants.LEVEL_CASE)
                .map(MlClockEntity::getFirstStartAt)
                .orElseThrow(() -> new SlaException(MlConstants.ERR_ANCHOR_NOT_FOUND, 422,
                        "No CASE clock found for anchor subject " + anchorSubjectId));
    }

    /**
     * STEP overrides PROCESS for the same task; the process clock
     * keeps running. AG-1 wiring: a PROCESS clock opened by the
     * BPMN process scope has no taskId (the step task does not
     * exist yet at process start), so it matches a STEP clock of
     * the same subject with taskId unset as well as the exact-task
     * match the manual API creates.
     */
    private void applyStepProcessOverride(String tenantId, String actor,
                                          MlClockEntity clock, Instant at) {
        if (MlConstants.LEVEL_STEP.equals(clock.getLevel())) {
            if (clock.getTaskId() == null || clock.getTaskId().isBlank()) {
                return;
            }
            for (MlClockEntity process : processClocksOf(tenantId, clock)) {
                if (!process.isOverridden()) {
                    process.setOverridden(true);
                    touch(process);
                    clocks.saveAndFlush(process);
                    record(process, MlConstants.EVENT_OVERRIDDEN, actor, null, null,
                            "overriddenByStepClock=" + clock.getId(), at);
                }
            }
        } else if (MlConstants.LEVEL_PROCESS.equals(clock.getLevel())) {
            boolean stepActive = clocks
                    .findByTenantIdAndSubjectIdAndLevelInAndStateInOrderByIdAsc(
                            tenantId, clock.getSubjectId(),
                            List.of(MlConstants.LEVEL_STEP),
                            MlConstants.ACTIVE_STATES)
                    .stream().anyMatch(step -> clock.getTaskId() == null
                            || clock.getTaskId().isBlank()
                            || clock.getTaskId().equals(step.getTaskId()));
            if (stepActive) {
                clock.setOverridden(true);
                clocks.saveAndFlush(clock);
                record(clock, MlConstants.EVENT_OVERRIDDEN, actor, null, null,
                        "stepClockAlreadyActiveForTask", at);
            }
        }
    }

    /** Active PROCESS clocks a STEP clock overrides (see above). */
    private List<MlClockEntity> processClocksOf(String tenantId,
                                                MlClockEntity step) {
        return clocks
                .findByTenantIdAndSubjectIdAndLevelInAndStateInOrderByIdAsc(
                        tenantId, step.getSubjectId(),
                        List.of(MlConstants.LEVEL_PROCESS),
                        MlConstants.ACTIVE_STATES)
                .stream()
                .filter(process -> process.getTaskId() == null
                        || process.getTaskId().isBlank()
                        || process.getTaskId().equals(step.getTaskId()))
                .toList();
    }

    private void clearStepProcessOverride(String tenantId, String actor,
                                          MlClockEntity step, Instant at) {
        if (!MlConstants.LEVEL_STEP.equals(step.getLevel())
                || step.getTaskId() == null || step.getTaskId().isBlank()) {
            return;
        }
        boolean otherStepActive = clocks
                .findByTenantIdAndSubjectIdAndTaskIdAndLevelAndStateInOrderByIdAsc(
                        tenantId, step.getSubjectId(), step.getTaskId(),
                        MlConstants.LEVEL_STEP, MlConstants.ACTIVE_STATES)
                .stream().anyMatch(other -> !other.getId().equals(step.getId()));
        if (otherStepActive) {
            return;
        }
        // Another STEP clock of the subject may still override a
        // task-less PROCESS clock even when this step closes.
        boolean otherSubjectStepActive = clocks
                .findByTenantIdAndSubjectIdAndLevelInAndStateInOrderByIdAsc(
                        tenantId, step.getSubjectId(),
                        List.of(MlConstants.LEVEL_STEP),
                        MlConstants.ACTIVE_STATES)
                .stream().anyMatch(other -> !other.getId().equals(step.getId()));
        for (MlClockEntity process : processClocksOf(tenantId, step)) {
            if (otherSubjectStepActive
                    && (process.getTaskId() == null
                            || process.getTaskId().isBlank())) {
                continue;
            }
            if (process.isOverridden()) {
                process.setOverridden(false);
                touch(process);
                clocks.saveAndFlush(process);
                record(process, MlConstants.EVENT_OVERRIDE_CLEARED, actor, null, null,
                        "stepClockClosed=" + step.getId(), at);
            }
        }
    }

    // ------------------------------------------------------------------
    // Read
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public MlViews.ClockView get(String tenantId, Long id, Instant at) {
        return view(requireClock(tenantId, id), at == null ? now() : at);
    }

    @Transactional(readOnly = true)
    public List<MlViews.ClockView> list(String tenantId, String subjectId, Instant at) {
        return listPage(tenantId, subjectId, at).clocks();
    }

    /**
     * Clock list with AG-3 scale guards: a tenant-wide (no-subject)
     * read is DB-capped (fetch cap+1, {@code scanTruncated} exact);
     * pauses and pending overrides for the whole page load in two
     * batch queries, never per clock (the old view-per-clock path
     * cost 2N+1 pause queries). Subject-scoped reads stay uncapped.
     */
    @Transactional(readOnly = true)
    public MlViews.ClockListView listPage(String tenantId, String subjectId,
                                          Instant at) {
        Instant when = at == null ? now() : at;
        boolean noSubject = subjectId == null || subjectId.isBlank();
        List<MlClockEntity> scanned = noSubject
                ? clocks.findByTenantIdOrderByIdAsc(tenantId,
                        PageRequest.of(0, MlConstants.SCAN_CAP + 1))
                : clocks.findByTenantIdAndSubjectIdOrderByIdAsc(tenantId, subjectId);
        boolean scanTruncated = noSubject
                && scanned.size() > MlConstants.SCAN_CAP;
        List<MlClockEntity> found = scanTruncated
                ? scanned.subList(0, MlConstants.SCAN_CAP) : scanned;
        if (found.isEmpty()) {
            return new MlViews.ClockListView(List.of(), scanTruncated);
        }
        List<Long> clockIds = found.stream().map(MlClockEntity::getId).toList();
        Map<Long, List<MlPauseEntity>> pausesByClock = new LinkedHashMap<>();
        for (MlPauseEntity pause : pauses
                .findByTenantIdAndClockIdInOrderByIdAsc(tenantId, clockIds)) {
            pausesByClock.computeIfAbsent(pause.getClockId(),
                    k -> new ArrayList<>()).add(pause);
        }
        Map<Long, MlViews.OverrideView> pendingByClock = new LinkedHashMap<>();
        for (MlOverrideEntity override : overrides
                .findByTenantIdAndClockIdInAndStateOrderByIdAsc(
                        tenantId, clockIds, MlConstants.OVERRIDE_PENDING)) {
            pendingByClock.putIfAbsent(override.getClockId(),
                    overrideView(override));
        }
        return new MlViews.ClockListView(found.stream()
                .map(clock -> view(clock, when,
                        pausesByClock.getOrDefault(clock.getId(), List.of()),
                        pendingByClock.get(clock.getId())))
                .toList(), scanTruncated);
    }

    @Transactional(readOnly = true)
    public List<MlViews.EventView> history(String tenantId, Long id) {
        requireClock(tenantId, id);
        return events.findByTenantIdAndClockIdOrderByIdAsc(tenantId, id).stream()
                .map(e -> new MlViews.EventView(e.getId(), e.getClockId(), e.getEventType(),
                        e.getActor(), e.getReasonCode(), e.getNote(), e.getDetail(),
                        e.getOccurredAt(), e.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MlViews.PauseView> pauses(String tenantId, Long id) {
        requireClock(tenantId, id);
        return pauses.findByTenantIdAndClockIdOrderByIdAsc(tenantId, id).stream()
                .map(MlClockService::pauseView).toList();
    }

    @Transactional(readOnly = true)
    public List<MlViews.OverrideView> overrides(String tenantId, Long id) {
        requireClock(tenantId, id);
        return overrides.findByTenantIdAndClockIdOrderByIdAsc(tenantId, id).stream()
                .map(MlClockService::overrideView).toList();
    }

    // ------------------------------------------------------------------
    // Pause / resume
    // ------------------------------------------------------------------

    @Transactional
    public MlViews.ClockView pause(String tenantId, String actor, Long id,
                                   MlRequests.Pause request) {
        return pauseInternal(tenantId, actor, id, request, false);
    }

    /**
     * Pause entry for the classic-suspend sync (facade): identical
     * validation to {@link #pause} except the reason may be
     * {@link MlConstants#PAUSE_REASON_CLASSIC_SUSPEND} when the
     * classic caller supplied no reason code. The long-pause approver
     * rule, state checks and CASE propagation are unchanged, so the
     * classic path cannot bypass multilevel anti-gaming rules.
     */
    MlViews.ClockView pauseFromClassicSuspend(String tenantId, String actor,
                                              Long id,
                                              MlRequests.Pause request) {
        return pauseInternal(tenantId, actor, id, request, true);
    }

    private MlViews.ClockView pauseInternal(String tenantId, String actor,
                                            Long id,
                                            MlRequests.Pause request,
                                            boolean classicOrigin) {
        MlClockEntity clock = requireClock(tenantId, id);
        String reasonCode = request == null ? null : request.reasonCode();
        boolean reasonOk = reasonCode != null
                && (MlConstants.PAUSE_REASONS.contains(reasonCode)
                || (classicOrigin && MlConstants.PAUSE_REASON_CLASSIC_SUSPEND.equals(reasonCode)));
        if (!reasonOk) {
            throw invalid("reasonCode must be one of the closed set "
                    + MlConstants.PAUSE_REASONS);
        }
        requireText(request.note(), "note is required for pause audit");
        checkLength(request.note(), MlConstants.MAX_NOTE_LENGTH, "note");
        checkLength(request.approverId(), MlConstants.MAX_ID_LENGTH, "approverId");
        if (!MlConstants.STATE_RUNNING.equals(clock.getState())) {
            throw stateError("Only a RUNNING clock can be paused (state=" + clock.getState() + ")");
        }
        checkVersion(clock, request.expectedVersion());
        Instant at = request.occurredAt() == null ? now() : request.occurredAt();
        checkBusinessInstant(clock, at, "pause");
        Long planned = parseLong(request.plannedBusinessMinutes(),
                "plannedBusinessMinutes");
        if (planned != null && (planned < 0
                || planned > MlConstants.MAX_MINUTES)) {
            throw invalid("plannedBusinessMinutes must be between 0 and "
                    + MlConstants.MAX_MINUTES);
        }
        // Long pause = this pause planned beyond 24 business hours OR
        // cumulative pause (previous pauses + planned) beyond 24h:
        // splitting one long wait into short pauses does not evade
        // the approver rule.
        long cumulativeMinutes = cumulativePauseBusinessSeconds(clock, at) / 60L
                + (planned == null ? 0 : planned);
        if ((planned != null
                && planned > MlConstants.LONG_PAUSE_BUSINESS_MINUTES)
                || cumulativeMinutes > MlConstants.LONG_PAUSE_BUSINESS_MINUTES) {
            requireApprover(tenantId, actor, null, request.approverId(),
                    "A pause beyond 24 business hours (planned or cumulative) "
                            + "needs an approver");
        } else if (request.approverId() != null
                && !request.approverId().isBlank()) {
            requireApprover(tenantId, actor, null, request.approverId(),
                    "A named pause approver must be a real approver");
        }
        startPause(clock, actor, request, null, at);
        record(clock, MlConstants.EVENT_PAUSED, actor, request.reasonCode(),
                request.note(), null, at);
        if (MlConstants.LEVEL_CASE.equals(clock.getLevel())) {
            List<String> targets = new ArrayList<>(List.of(MlConstants.LEVEL_STAGE));
            if (Boolean.TRUE.equals(request.includeTasks())) {
                targets.add(MlConstants.LEVEL_STEP);
                targets.add(MlConstants.LEVEL_TASK);
            }
            for (MlClockEntity target : clocks
                    .findByTenantIdAndSubjectIdAndLevelInAndStateInOrderByIdAsc(
                            tenantId, clock.getSubjectId(), targets,
                            List.of(MlConstants.STATE_RUNNING))) {
                startPause(target, actor, request, clock.getId(), at);
                record(target, MlConstants.EVENT_PAUSE_PROPAGATED, actor,
                        request.reasonCode(), request.note(),
                        "propagatedFromCaseClock=" + clock.getId(), at);
            }
        }
        return view(clock, at);
    }

    private void startPause(MlClockEntity clock, String actor, MlRequests.Pause request,
                            Long propagatedFrom, Instant at) {
        MlPauseEntity pause = new MlPauseEntity();
        pause.setTenantId(clock.getTenantId());
        pause.setClockId(clock.getId());
        pause.setReasonCode(request.reasonCode());
        pause.setNote(request.note());
        pause.setActor(actor);
        pause.setApproverId(request.approverId());
        pause.setPropagatedFromClockId(propagatedFrom);
        pause.setStartedAt(at);
        pause.setOpenClockKey(clock.getId());
        pauses.saveAndFlush(pause);
        clock.setState(MlConstants.STATE_PAUSED);
        touch(clock);
        clocks.saveAndFlush(clock);
    }

    @Transactional
    public MlViews.ClockView resume(String tenantId, String actor, Long id,
                                    MlRequests.Resume request) {
        MlClockEntity clock = requireClock(tenantId, id);
        Instant at = request == null || request.occurredAt() == null
                ? now() : request.occurredAt();
        checkNotFuture(at, "occurredAt");
        if (request != null) {
            checkVersion(clock, request.expectedVersion());
            checkLength(request.approverId(), MlConstants.MAX_ID_LENGTH,
                    "approverId");
            checkLength(request.note(), MlConstants.MAX_NOTE_LENGTH, "note");
        }
        MlPauseEntity open = openPause(tenantId, clock);
        if (open.getPropagatedFromClockId() != null) {
            throw stateError("This pause was propagated from CASE clock "
                    + open.getPropagatedFromClockId() + "; resume that clock instead");
        }
        String approver = request == null ? null : request.approverId();
        resumeOne(clock, open, actor, approver, at);
        for (MlPauseEntity propagated : pauses
                .findByTenantIdAndPropagatedFromClockIdAndEndedAtIsNullOrderByIdAsc(
                        tenantId, clock.getId())) {
            MlClockEntity target = requireClock(tenantId, propagated.getClockId());
            resumeOne(target, propagated, actor, approver, at);
        }
        return view(clock, at);
    }

    private void resumeOne(MlClockEntity clock, MlPauseEntity pause, String actor,
                           String approverId, Instant at) {
        if (!MlConstants.STATE_PAUSED.equals(clock.getState())) {
            throw stateError("Only a PAUSED clock can be resumed (state=" + clock.getState() + ")");
        }
        if (at.isBefore(pause.getStartedAt())) {
            throw invalid("Resume instant is before the pause start");
        }
        WorkingSchedule schedule = calendars.schedule(clock.getCalendarPreset());
        ZoneId zone = calendars.zone(clock.getTimezone());
        HolidayCalendar holidays = calendars.holidays(
                clock.getTenantId(), clock.getHolidayCalendarKey());
        long pauseBusinessSeconds = engine.workingSecondsBetween(
                pause.getStartedAt(), at, zone, schedule, holidays);
        String effectiveApprover = pause.getApproverId() != null
                ? pause.getApproverId() : approverId;
        // Cumulative across all pauses of this clock (anti split-pause):
        // previous ended pauses plus this one.
        long cumulativeSeconds = pauseBusinessSeconds;
        for (MlPauseEntity other : pauses
                .findByTenantIdAndClockIdOrderByIdAsc(
                        clock.getTenantId(), clock.getId())) {
            if (other.getEndedAt() != null
                    && !other.getId().equals(pause.getId())) {
                cumulativeSeconds += businessSeconds(clock,
                        other.getStartedAt(), other.getEndedAt());
            }
        }
        if (cumulativeSeconds > MlConstants.LONG_PAUSE_BUSINESS_MINUTES * 60L) {
            requireApprover(clock.getTenantId(), pause.getActor(), actor,
                    effectiveApprover,
                    "A pause longer than 24 business hours (single or "
                            + "cumulative) needs an approver");
            pause.setApproverId(effectiveApprover);
        } else if (effectiveApprover != null && !effectiveApprover.isBlank()) {
            requireApprover(clock.getTenantId(), pause.getActor(), actor,
                    effectiveApprover,
                    "A named pause approver must be a real approver");
        }
        // Internal milestones shift by the business pause; the regulator
        // deadline deliberately never moves. A milestone already
        // passed when the pause started shifts at most up to the
        // pause start (shared MlConstants rule with the classic
        // resume, slice A): the freeze preserves the overdue amount,
        // a long pause after the deadline must not erase the breach.
        // Semantics live in ClockCoreSemantics so the shadow
        // differential runs identical code.
        Instant deadlineBefore = clock.getDeadlineAt();
        clock.setGoalAt(semantics.mlShiftDue(clock.getGoalAt(),
                pause.getStartedAt(), pauseBusinessSeconds, zone,
                schedule, holidays));
        clock.setDeadlineAt(semantics.mlShiftDue(deadlineBefore,
                pause.getStartedAt(), pauseBusinessSeconds, zone,
                schedule, holidays));
        pause.setEndedAt(at);
        pause.setOpenClockKey(null);
        pauses.saveAndFlush(pause);
        clock.setState(MlConstants.STATE_RUNNING);
        touch(clock);
        clocks.saveAndFlush(clock);
        record(clock, MlConstants.EVENT_RESUMED, actor, pause.getReasonCode(), null,
                "pauseBusinessSeconds=" + pauseBusinessSeconds, at);
        if (shadow != null) {
            shadow.observeResume(clock.getTenantId(),
                    ShadowConstants.SOURCE_ML, pause.getStartedAt(), at,
                    deadlineBefore,
                    deadlineBefore != null
                            && !deadlineBefore.isAfter(pause.getStartedAt()),
                    clock.getDeadlineAt(), zone, schedule, holidays);
        }
    }

    /**
     * Approver must be a real, active org-directory user of the
     * tenant (not a self-declared string), different from the pause
     * actor and from the resumer: nobody approves their own pause.
     * A tenant with no org user for the id fails closed (422).
     */
    private void requireApprover(String tenantId, String pauseActor,
                                 String resumer, String approverId,
                                 String message) {
        if (approverId == null || approverId.isBlank()) {
            throw invalid(message + " (approverId is required)");
        }
        // Same canonical-principal SoD as override decide (F-5-12
        // family): naming yourself as approver in another case or
        // spelling variant is still self-approval. The org-directory
        // lookup below stays exact-match, fail-closed.
        if (SlaAccessControl.samePrincipal(approverId, pauseActor)
                || SlaAccessControl.samePrincipal(approverId, resumer)) {
            throw new SlaException(MlConstants.ERR_SELF_APPROVE, 403,
                    message + " and the approver must differ from the "
                            + "pause actor and the resumer");
        }
        // listUsers (not getUser): a thrown not-found inside this
        // transaction would mark it rollback-only even when caught.
        boolean knownActive = orgDirectory.listUsers(tenantId).stream()
                .anyMatch(user -> approverId.equals(user.userId())
                        && user.active());
        if (!knownActive) {
            throw invalid(message + " (approverId " + approverId
                    + " is not an active user of this tenant)");
        }
    }

    /** Business seconds of all ended pauses of the clock up to {@code at}. */
    private long cumulativePauseBusinessSeconds(MlClockEntity clock, Instant at) {
        long total = 0;
        for (MlPauseEntity pause : pauses.findByTenantIdAndClockIdOrderByIdAsc(
                clock.getTenantId(), clock.getId())) {
            if (pause.getEndedAt() != null) {
                total += businessSeconds(clock, pause.getStartedAt(),
                        pause.getEndedAt());
            }
        }
        return total;
    }

    private MlPauseEntity openPause(String tenantId, MlClockEntity clock) {
        return pauses.findFirstByTenantIdAndClockIdAndEndedAtIsNullOrderByIdDesc(
                        tenantId, clock.getId())
                .orElseThrow(() -> stateError("Clock " + clock.getId() + " is not paused"));
    }

    // ------------------------------------------------------------------
    // Close / reopen (age carries over; history is never rewritten)
    // ------------------------------------------------------------------

    @Transactional
    public MlViews.ClockView close(String tenantId, String actor, Long id,
                                   MlRequests.Lifecycle request) {
        MlClockEntity clock = requireClock(tenantId, id);
        Instant at = request == null || request.occurredAt() == null
                ? now() : request.occurredAt();
        if (request != null) {
            checkVersion(clock, request.expectedVersion());
            checkLength(request.note(), MlConstants.MAX_NOTE_LENGTH, "note");
        }
        // No backdating before entry / before the last recorded event:
        // a close after the deadline stays breached, and history
        // cannot be rewritten to erase a breach or reset the age.
        checkBusinessInstant(clock, at, "close");
        if (MlConstants.STATE_PAUSED.equals(clock.getState())) {
            throw stateError("Resume the clock before closing it");
        }
        if (!MlConstants.STATE_RUNNING.equals(clock.getState())) {
            throw stateError("Only a RUNNING clock can be closed (state=" + clock.getState() + ")");
        }
        String outcome = request == null || request.outcome() == null
                ? MlConstants.STATE_COMPLETED : request.outcome();
        if (!MlConstants.CLOSED_STATES.contains(outcome)) {
            throw invalid("outcome must be COMPLETED or CANCELLED");
        }
        clock.setState(outcome);
        clock.setClosedAt(at);
        clock.setActiveKey(null);
        touch(clock);
        clocks.saveAndFlush(clock);
        record(clock, MlConstants.EVENT_CLOSED, actor, null,
                request == null ? null : request.note(),
                "outcome=" + outcome + " breached=" + at.isAfter(clock.getDeadlineAt()), at);
        clearStepProcessOverride(tenantId, actor, clock, at);
        return view(clock, at);
    }

    @Transactional
    public MlViews.ClockView reopen(String tenantId, String actor, Long id,
                                    MlRequests.Lifecycle request) {
        MlClockEntity clock = requireClock(tenantId, id);
        Instant at = request == null || request.occurredAt() == null
                ? now() : request.occurredAt();
        if (request != null) {
            checkVersion(clock, request.expectedVersion());
            checkLength(request.note(), MlConstants.MAX_NOTE_LENGTH, "note");
        }
        checkNotFuture(at, "occurredAt");
        if (clock.getClosedAt() != null && at.isBefore(clock.getClosedAt())) {
            throw invalid("reopen occurredAt is before the close instant");
        }
        if (!MlConstants.CLOSED_STATES.contains(clock.getState())) {
            throw stateError("Only a closed clock can be reopened (state=" + clock.getState() + ")");
        }
        long segmentNet = netBusinessSeconds(clock, clock.getStartAt(), clock.getClosedAt());
        clock.setCarriedBusinessSeconds(clock.getCarriedBusinessSeconds() + segmentNet);
        clock.setReopenCount(clock.getReopenCount() + 1);
        clock.setStartAt(at);
        clock.setEnteredAt(at);
        clock.setClosedAt(null);
        clock.setState(MlConstants.STATE_RUNNING);
        clock.setActiveKey(activeKey(tenantId, clock.getSubjectId(),
                clock.getLevel(), clock.getScopeKey()));
        WorkingSchedule schedule = calendars.schedule(clock.getCalendarPreset());
        ZoneId zone = calendars.zone(clock.getTimezone());
        HolidayCalendar holidays = calendars.holidays(
                tenantId, clock.getHolidayCalendarKey());
        long deadlineBudgetSeconds = (clock.getDeadlineMinutes()
                + clock.getOverrideExtensionBusinessMinutes()) * 60L;
        long remaining = deadlineBudgetSeconds - clock.getCarriedBusinessSeconds();
        clock.setDeadlineAt(remaining <= 0 ? at
                : engine.addWorkingTime(at, Duration.ofSeconds(remaining),
                        zone, schedule, holidays));
        if (clock.getGoalMinutes() != null) {
            long goalRemaining = clock.getGoalMinutes() * 60L
                    - clock.getCarriedBusinessSeconds();
            clock.setGoalAt(goalRemaining <= 0 ? at
                    : engine.addWorkingTime(at, Duration.ofSeconds(goalRemaining),
                            zone, schedule, holidays));
        }
        // Regulator deadline is not recomputed: it never moves.
        touch(clock);
        clocks.saveAndFlush(clock);
        record(clock, MlConstants.EVENT_REOPENED, actor, null,
                request == null ? null : request.note(),
                "reopenCount=" + clock.getReopenCount()
                        + " carriedBusinessSeconds=" + clock.getCarriedBusinessSeconds(), at);
        applyStepProcessOverride(tenantId, actor, clock, at);
        return view(clock, at);
    }

    // ------------------------------------------------------------------
    // Escalation evaluation with notification dedupe
    // ------------------------------------------------------------------

    @Transactional
    public MlViews.EvaluateView evaluate(String tenantId, String actor, Long id,
                                         MlRequests.Evaluate request) {
        MlClockEntity clock = requireClock(tenantId, id);
        Instant at = request == null || request.at() == null ? now() : request.at();
        // No future-dated evaluation: milestones escalate when they
        // are actually crossed, not when a caller claims they will be.
        checkNotFuture(at, "at");
        if (MlConstants.CLOSED_STATES.contains(clock.getState())) {
            throw stateError("A closed clock does not escalate");
        }
        Integer windowInput = request == null ? null
                : parseInt(request.windowMinutes(), "windowMinutes");
        int windowMinutes = windowInput == null
                ? MlConstants.DEFAULT_DEDUPE_WINDOW_MINUTES : windowInput;
        if (windowMinutes < MlConstants.MIN_DEDUPE_WINDOW_MINUTES
                || windowMinutes > MlConstants.MAX_DEDUPE_WINDOW_MINUTES) {
            throw invalid("windowMinutes must be between "
                    + MlConstants.MIN_DEDUPE_WINDOW_MINUTES + " and "
                    + MlConstants.MAX_DEDUPE_WINDOW_MINUTES
                    + " (the dedupe window has a server floor)");
        }
        List<String> recipients = recipientsOf(clock, actor, request);

        boolean paused = MlConstants.STATE_PAUSED.equals(clock.getState());
        List<Milestone> crossed = new ArrayList<>();
        // The regulator deadline never moves and escalates even while
        // paused or overridden: it is a commitment to the regulator,
        // not to the internal clock.
        if (clock.getRegulatorDeadlineAt() != null
                && !at.isBefore(clock.getRegulatorDeadlineAt())) {
            crossed.add(new Milestone(MlConstants.MILESTONE_REGULATOR,
                    MlConstants.URGENCY_REGULATOR_BOOST));
        }
        if (!paused && !clock.isOverridden()) {
            if (clock.getGoalAt() != null && !at.isBefore(clock.getGoalAt())) {
                crossed.add(new Milestone(MlConstants.MILESTONE_GOAL,
                        MlConstants.URGENCY_GOAL_BOOST));
            }
            if (!at.isBefore(clock.getDeadlineAt())) {
                crossed.add(new Milestone(MlConstants.MILESTONE_DEADLINE,
                        MlConstants.URGENCY_DEADLINE_BOOST));
            }
            List<Instant> passedAts = passedDeadlineAts(clock);
            for (int i = 0; i < passedAts.size(); i++) {
                if (!at.isBefore(passedAts.get(i))) {
                    crossed.add(new Milestone(
                            MlConstants.MILESTONE_PASSED_PREFIX + (i + 1),
                            MlConstants.URGENCY_PASSED_BOOST));
                }
            }
        }
        if (crossed.isEmpty() && (paused || clock.isOverridden())) {
            return suppressed(clock,
                    paused ? "PAUSED" : "OVERRIDDEN_BY_STEP");
        }

        String windowKey = "w" + (at.getEpochSecond() / (windowMinutes * 60L));
        List<MlViews.EscalationAction> actions = new ArrayList<>();
        int created = 0;
        int deduped = 0;
        Set<String> boosted = boostedMilestones(clock);
        boolean urgencyChanged = false;
        for (Milestone milestone : crossed) {
            String action = actionFor(clock.getLevel(), milestone.name());
            for (String recipient : recipients) {
                boolean exists = notifications
                        .existsByTenantIdAndSubjectIdAndLevelAndScopeKeyAndMilestoneAndRecipientAndWindowKey(
                                tenantId, clock.getSubjectId(), clock.getLevel(),
                                clock.getScopeKey(), milestone.name(), recipient,
                                windowKey);
                if (exists) {
                    deduped++;
                } else {
                    notifications.saveAndFlush(new MlNotificationEntity(
                            tenantId, clock.getSubjectId(), clock.getLevel(),
                            clock.getScopeKey(), milestone.name(), recipient,
                            windowKey, clock.getId(), action));
                    created++;
                    // Executed after commit by MlEscalationActionListener
                    // (notification module / assignment event + audit).
                    // S6/F-5-4: SlaPendingSignalService records the
                    // pending intent in this same transaction
                    // (BEFORE_COMMIT) keyed by the dedupe tuple, so a
                    // lost after-commit execution is replayed by the
                    // sweeper instead of vanishing inside the dedupe
                    // window.
                    eventPublisher.publishEvent(
                            new MlEscalationEvents.EscalationActionRequested(
                                    tenantId, clock.getId(), clock.getSubjectId(),
                                    clock.getLevel(), clock.getScopeKey(),
                                    clock.getTaskId(), milestone.name(), action,
                                    recipient, at, windowKey,
                                    SlaPendingSignalService.escalationDedupeKey(
                                            tenantId, clock.getSubjectId(),
                                            clock.getLevel(), clock.getScopeKey(),
                                            milestone.name(), recipient,
                                            windowKey)));
                }
                actions.add(new MlViews.EscalationAction(
                        milestone.name(), action, recipient, exists));
            }
            // Urgency boost applies once per milestone, ever: a new
            // reminder window may re-notify but never re-boost.
            if (boosted.add(milestone.name())) {
                clock.setUrgency(Math.min(MlConstants.URGENCY_MAX,
                        clock.getUrgency() + milestone.urgencyBoost()));
                urgencyChanged = true;
                actions.add(new MlViews.EscalationAction(milestone.name(),
                        MlConstants.ACTION_URGENCY_BOOST, null, false));
            }
        }
        if (created > 0 || urgencyChanged) {
            clock.setBoostedMilestones(String.join(",", boosted));
            touch(clock);
            clocks.saveAndFlush(clock);
            record(clock, MlConstants.EVENT_ESCALATED, actor, null, null,
                    "milestones=" + crossed.stream().map(Milestone::name).toList()
                            + " notificationsCreated=" + created
                            + " deduped=" + deduped + " urgency=" + clock.getUrgency(), at);
        }
        return new MlViews.EvaluateView(clock.getId(), false, null,
                crossed.stream().map(Milestone::name).toList(), actions,
                created, deduped, clock.getUrgency());
    }

    private List<String> recipientsOf(MlClockEntity clock, String actor,
                                      MlRequests.Evaluate request) {
        List<String> raw = request == null || request.recipients() == null
                || request.recipients().isEmpty()
                ? List.of(clock.getRecipient() == null ? actor : clock.getRecipient())
                : request.recipients();
        Set<String> distinct = new LinkedHashSet<>();
        for (String recipient : raw) {
            if (recipient == null || recipient.isBlank()) {
                throw invalid("recipients must not contain blank entries");
            }
            checkLength(recipient, MlConstants.MAX_ID_LENGTH, "recipient");
            distinct.add(recipient);
        }
        if (distinct.size() > MlConstants.MAX_RECIPIENTS) {
            throw invalid("recipients must contain at most "
                    + MlConstants.MAX_RECIPIENTS + " entries");
        }
        return List.copyOf(distinct);
    }

    private Set<String> boostedMilestones(MlClockEntity clock) {
        Set<String> boosted = new LinkedHashSet<>();
        if (clock.getBoostedMilestones() != null
                && !clock.getBoostedMilestones().isBlank()) {
            for (String name : clock.getBoostedMilestones().split(",")) {
                boosted.add(name.trim());
            }
        }
        return boosted;
    }

    private record Milestone(String name, int urgencyBoost) {
    }

    private MlViews.EvaluateView suppressed(MlClockEntity clock, String reason) {
        return new MlViews.EvaluateView(clock.getId(), true, reason,
                List.of(), List.of(), 0, 0, clock.getUrgency());
    }

    /** Role split: CASE/STAGE/PROCESS notify+urgency; STEP/TASK reassign/resolve. */
    private String actionFor(String level, String milestone) {
        if (MlConstants.NOTIFY_ONLY_LEVELS.contains(level)
                || MlConstants.MILESTONE_GOAL.equals(milestone)
                || MlConstants.MILESTONE_REGULATOR.equals(milestone)) {
            return MlConstants.ACTION_NOTIFY;
        }
        return MlConstants.MILESTONE_DEADLINE.equals(milestone)
                ? MlConstants.ACTION_REASSIGN : MlConstants.ACTION_RESOLVE;
    }

    // ------------------------------------------------------------------
    // Deadline override / extension with approval
    // ------------------------------------------------------------------

    @Transactional
    public MlViews.OverrideView requestOverride(String tenantId, String actor, Long id,
                                                MlRequests.OverrideRequest request) {
        MlClockEntity clock = requireClock(tenantId, id);
        if (request == null) {
            throw invalid("Request body is required");
        }
        long extension = requireMinutes(request.extensionBusinessMinutes(),
                "extensionBusinessMinutes");
        if (extension > MlConstants.MAX_EXTENSION_BUSINESS_MINUTES) {
            throw invalid("extensionBusinessMinutes must be at most "
                    + MlConstants.MAX_EXTENSION_BUSINESS_MINUTES + " minutes");
        }
        requireText(request.reason(), "reason is required for a deadline override");
        checkLength(request.reason(), MlConstants.MAX_NOTE_LENGTH, "reason");
        if (!MlConstants.ACTIVE_STATES.contains(clock.getState())) {
            throw stateError("Only an active clock can request a deadline override");
        }
        requireVersion(clock, request.expectedVersion());
        // One pending override per clock (F-5-12): a second pending
        // request would carry a preview computed against a deadline
        // the first approval is about to move, and approving both in
        // sequence would stack extensions nobody previewed. The
        // pending_clock_key unique constraint is the race-proof half
        // of this check; losing that race surfaces as 409 too.
        if (overrides.existsByTenantIdAndClockIdAndState(
                tenantId, clock.getId(), MlConstants.OVERRIDE_PENDING)) {
            throw new SlaException(MlConstants.ERR_CONFLICT, 409,
                    "Clock already has a pending deadline override; "
                            + "decide it before requesting another");
        }
        Instant at = request.occurredAt() == null ? now() : request.occurredAt();
        checkNotFuture(at, "occurredAt");
        WorkingSchedule schedule = calendars.schedule(clock.getCalendarPreset());
        ZoneId zone = calendars.zone(clock.getTimezone());
        HolidayCalendar holidays = calendars.holidays(tenantId, clock.getHolidayCalendarKey());
        MlOverrideEntity override = new MlOverrideEntity();
        override.setTenantId(tenantId);
        override.setClockId(clock.getId());
        override.setState(MlConstants.OVERRIDE_PENDING);
        override.setPendingClockKey(clock.getId());
        override.setExtensionBusinessMinutes(extension);
        override.setReason(request.reason());
        override.setRequestedBy(actor);
        override.setPreviewOldDeadlineAt(clock.getDeadlineAt());
        override.setPreviewNewDeadlineAt(engine.addWorkingTime(clock.getDeadlineAt(),
                Duration.ofMinutes(extension), zone, schedule, holidays));
        overrides.saveAndFlush(override);
        record(clock, MlConstants.EVENT_OVERRIDE_REQUESTED, actor, null, request.reason(),
                "overrideId=" + override.getId() + " extensionBusinessMinutes=" + extension
                        + " previewNewDeadlineAt=" + override.getPreviewNewDeadlineAt(), at);
        return overrideView(override);
    }

    @Transactional
    public MlViews.OverrideView decideOverride(String tenantId, String actor,
                                               Long overrideId, boolean approve,
                                               MlRequests.Decide request) {
        MlOverrideEntity override = overrides.findByIdAndTenantId(overrideId, tenantId)
                .orElseThrow(() -> new SlaException(MlConstants.ERR_NOT_FOUND, 404,
                        "Override not found"));
        MlClockEntity clock = requireClock(tenantId, override.getClockId());
        if (!MlConstants.OVERRIDE_PENDING.equals(override.getState())) {
            throw stateError("Override is already " + override.getState());
        }
        if (approve && !MlConstants.ACTIVE_STATES.contains(clock.getState())) {
            // Approving after close would rewrite on-time/breach history.
            throw stateError("Cannot approve a deadline override on a closed "
                    + "clock (state=" + clock.getState() + ")");
        }
        // Separation of duties on canonical principals (F-5-12):
        // a case/whitespace/Unicode variant of the requester, or a
        // missing actor deciding a system request, is still the
        // requester. Applies to reject as well as approve, as before.
        if (SlaAccessControl.samePrincipal(actor,
                override.getRequestedBy())) {
            throw new SlaException(MlConstants.ERR_SELF_APPROVE, 403,
                    "The approver must differ from the requester");
        }
        Instant at = request == null || request.occurredAt() == null
                ? now() : request.occurredAt();
        checkNotFuture(at, "occurredAt");
        requireVersion(clock,
                request == null ? null : request.expectedVersion());
        if (request != null) {
            checkLength(request.note(), MlConstants.MAX_NOTE_LENGTH, "note");
        }
        override.setState(approve
                ? MlConstants.OVERRIDE_APPROVED : MlConstants.OVERRIDE_REJECTED);
        // Release the one-pending slot; the @Version on the override
        // makes a concurrent second decide lose with 409 instead of
        // overwriting this decision.
        override.setPendingClockKey(null);
        override.setDecidedBy(actor);
        override.setDecidedAt(at);
        overrides.saveAndFlush(override);
        if (approve) {
            WorkingSchedule schedule = calendars.schedule(clock.getCalendarPreset());
            ZoneId zone = calendars.zone(clock.getTimezone());
            HolidayCalendar holidays = calendars.holidays(
                    tenantId, clock.getHolidayCalendarKey());
            Instant before = clock.getDeadlineAt();
            clock.setDeadlineAt(engine.addWorkingTime(before,
                    Duration.ofMinutes(override.getExtensionBusinessMinutes()),
                    zone, schedule, holidays));
            clock.setOverrideExtensionBusinessMinutes(
                    clock.getOverrideExtensionBusinessMinutes()
                            + override.getExtensionBusinessMinutes());
            touch(clock);
            clocks.saveAndFlush(clock);
            record(clock, MlConstants.EVENT_OVERRIDE_APPROVED, actor, null,
                    request == null ? null : request.note(),
                    "overrideId=" + override.getId() + " deadlineAt " + before
                            + " -> " + clock.getDeadlineAt(), at);
        } else {
            record(clock, MlConstants.EVENT_OVERRIDE_REJECTED, actor, null,
                    request == null ? null : request.note(),
                    "overrideId=" + override.getId(), at);
        }
        return overrideView(override);
    }

    /**
     * Preview milestones under a (possibly changed) holiday calendar.
     * Read-only: running clocks are never recalculated silently; applying
     * a change goes through the override approval flow.
     */
    @Transactional(readOnly = true)
    public MlViews.RecalcPreviewView recalcPreview(String tenantId, Long id,
                                                   MlRequests.RecalcPreview request) {
        MlClockEntity clock = requireClock(tenantId, id);
        checkLength(request == null ? null : request.calendarPreset(),
                MlConstants.MAX_SHORT_LENGTH, "calendarPreset");
        checkLength(request == null ? null : request.timezone(),
                MlConstants.MAX_SHORT_LENGTH, "timezone");
        checkLength(request == null ? null : request.holidayCalendarKey(),
                MlConstants.MAX_KEY_LENGTH, "holidayCalendarKey");
        String preset = request == null || request.calendarPreset() == null
                ? clock.getCalendarPreset() : calendars.effectivePreset(request.calendarPreset());
        String timezone = request == null || request.timezone() == null
                ? clock.getTimezone() : request.timezone();
        String holidayKey = request == null || request.holidayCalendarKey() == null
                ? clock.getHolidayCalendarKey() : request.holidayCalendarKey();
        WorkingSchedule schedule = calendars.schedule(preset);
        ZoneId zone = calendars.zone(timezone);
        HolidayCalendar holidays = calendars.holidays(tenantId, holidayKey);
        // Preview on the accumulated age: budget (incl. approved
        // override extensions) minus carried age, with ended pauses
        // of this segment excluded under the preview calendar. With
        // the unchanged calendar the preview equals the current
        // deadline exactly, pause/override/reopen included. An open
        // pause is excluded (it shifts the deadline only on resume).
        long deadlineBudgetSeconds = (clock.getDeadlineMinutes()
                + clock.getOverrideExtensionBusinessMinutes()) * 60L;
        Instant previewDeadline = previewMilestone(clock, deadlineBudgetSeconds,
                zone, schedule, holidays);
        Instant previewGoal = clock.getGoalMinutes() == null ? null
                : previewMilestone(clock, clock.getGoalMinutes() * 60L,
                        zone, schedule, holidays);
        return new MlViews.RecalcPreviewView(clock.getId(), clock.getGoalAt(),
                clock.getDeadlineAt(), previewGoal, previewDeadline,
                preset, timezone, holidayKey);
    }

    /**
     * Milestone instant under the given calendar, mirroring how the
     * stored milestone was built: segment start plus the budget left
     * after carried age, shifted by every ended pause of this
     * segment. Resume shifts the stored milestone by the full pause
     * unconditionally, so the pause shift must survive even when
     * carried age already exceeds the budget (remaining clamped at
     * zero, R-1) or the pause fell after the milestone; clamping
     * remaining must not drop it. Pauses of earlier segments are
     * clipped away at the segment start (their age is already in
     * carriedBusinessSeconds).
     */
    private Instant previewMilestone(MlClockEntity clock, long budgetSeconds,
                                     ZoneId zone, WorkingSchedule schedule,
                                     HolidayCalendar holidays) {
        long remaining = Math.max(0L,
                budgetSeconds - clock.getCarriedBusinessSeconds());
        long pauseSeconds = 0;
        for (MlPauseEntity pause : pauses
                .findByTenantIdAndClockIdOrderByIdAsc(
                        clock.getTenantId(), clock.getId())) {
            if (pause.getEndedAt() == null) {
                continue;
            }
            Instant clipFrom = pause.getStartedAt().isAfter(clock.getStartAt())
                    ? pause.getStartedAt() : clock.getStartAt();
            if (pause.getEndedAt().isAfter(clipFrom)) {
                pauseSeconds += engine.workingSecondsBetween(clipFrom,
                        pause.getEndedAt(), zone, schedule, holidays);
            }
        }
        long totalSeconds = remaining + pauseSeconds;
        // Zero must stay exactly at the segment start: addWorkingTime
        // would normalise a boundary start to the next interval.
        return totalSeconds == 0 ? clock.getStartAt()
                : engine.addWorkingTime(clock.getStartAt(),
                        Duration.ofSeconds(totalSeconds),
                        zone, schedule, holidays);
    }

    // ------------------------------------------------------------------
    // Customer signals: nudge / supplement / CSAT
    // ------------------------------------------------------------------

    @Transactional
    public MlViews.ClockView nudge(String tenantId, String actor, Long id,
                                   MlRequests.Nudge request) {
        MlClockEntity clock = requireClock(tenantId, id);
        String kind = request == null ? null : request.kind();
        if (kind == null || !MlConstants.NUDGE_KINDS.contains(kind)) {
            throw invalid("kind must be one of " + MlConstants.NUDGE_KINDS);
        }
        if (!MlConstants.ACTIVE_STATES.contains(clock.getState())) {
            throw stateError("Nudge/supplement applies to an active clock");
        }
        checkVersion(clock, request.expectedVersion());
        checkLength(request.note(), MlConstants.MAX_NOTE_LENGTH, "note");
        int current = MlConstants.NUDGE.equals(kind)
                ? clock.getNudgeCount() : clock.getSupplementCount();
        if (current >= MlConstants.MAX_CUSTOMER_SIGNALS) {
            throw stateError(kind + " limit of "
                    + MlConstants.MAX_CUSTOMER_SIGNALS
                    + " per clock reached");
        }
        Instant at = request.occurredAt() == null ? now() : request.occurredAt();
        checkBusinessInstant(clock, at, "nudge");
        if (MlConstants.NUDGE.equals(kind)) {
            clock.setNudgeCount(clock.getNudgeCount() + 1);
        } else {
            clock.setSupplementCount(clock.getSupplementCount() + 1);
        }
        touch(clock);
        clocks.saveAndFlush(clock);
        record(clock, MlConstants.NUDGE.equals(kind)
                        ? MlConstants.EVENT_NUDGE : MlConstants.EVENT_SUPPLEMENT,
                actor, null, request.note(), null, at);
        return view(clock, at);
    }

    @Transactional
    public MlViews.ClockView csat(String tenantId, String actor, Long id,
                                  MlRequests.Csat request) {
        MlClockEntity clock = requireClock(tenantId, id);
        Integer score = request == null ? null
                : parseInt(request.score(), "score");
        if (score == null || score < 1 || score > 5) {
            throw invalid("score must be between 1 and 5");
        }
        checkLength(request.comment(), MlConstants.MAX_NOTE_LENGTH, "comment");
        if (!MlConstants.CLOSED_STATES.contains(clock.getState())) {
            throw stateError("CSAT is recorded after the clock closes");
        }
        // No silent overwrite: re-recording requires the current version.
        if (clock.getCsatScore() != null && request.expectedVersion() == null) {
            throw new SlaException(MlConstants.ERR_CONFLICT, 409,
                    "CSAT already recorded; pass expectedVersion="
                            + clock.getVersion() + " to replace it");
        }
        checkVersion(clock, request.expectedVersion());
        Instant at = request.occurredAt() == null ? now() : request.occurredAt();
        checkNotFuture(at, "occurredAt");
        if (clock.getClosedAt() != null && at.isBefore(clock.getClosedAt())) {
            throw invalid("CSAT occurredAt is before the close instant");
        }
        clock.setCsatScore(score);
        clock.setCsatComment(request.comment());
        touch(clock);
        clocks.saveAndFlush(clock);
        record(clock, MlConstants.EVENT_CSAT, actor, null, request.comment(),
                "score=" + score, at);
        return view(clock, at);
    }

    // ------------------------------------------------------------------
    // Views and helpers (package-visible for the report service)
    // ------------------------------------------------------------------

    MlViews.ClockView view(MlClockEntity clock, Instant at) {
        List<MlPauseEntity> clockPauses = pauses
                .findByTenantIdAndClockIdOrderByIdAsc(clock.getTenantId(), clock.getId());
        MlViews.OverrideView pending = overrides
                .findByTenantIdAndClockIdInAndStateOrderByIdAsc(
                        clock.getTenantId(), List.of(clock.getId()),
                        MlConstants.OVERRIDE_PENDING)
                .stream().findFirst().map(MlClockService::overrideView)
                .orElse(null);
        return view(clock, at, clockPauses, pending);
    }

    /** View from prefetched pauses/pending override (list batch path). */
    MlViews.ClockView view(MlClockEntity clock, Instant at,
                           List<MlPauseEntity> clockPauses,
                           MlViews.OverrideView pendingOverride) {
        Instant end = clock.getClosedAt() == null ? at : clock.getClosedAt();
        long pauseBusinessTotal = 0;
        long pauseElapsedTotal = 0;
        for (MlPauseEntity pause : clockPauses) {
            Instant pauseEnd = pause.getEndedAt() == null ? end : pause.getEndedAt();
            if (pauseEnd.isAfter(pause.getStartedAt())) {
                pauseBusinessTotal += businessSeconds(clock, pause.getStartedAt(), pauseEnd);
                pauseElapsedTotal += Duration.between(pause.getStartedAt(), pauseEnd)
                        .getSeconds();
            }
        }
        long segmentNet = netBusinessSeconds(clock, clock.getStartAt(), end,
                clockPauses);
        long businessElapsed = clock.getCarriedBusinessSeconds() + segmentNet;
        long perceived = Math.max(0,
                Duration.between(clock.getFirstStartAt(), end).getSeconds());
        long elapsed = Math.max(0, perceived - pauseElapsedTotal);
        return new MlViews.ClockView(
                clock.getId(), clock.getTenantId(), clock.getSubjectId(),
                clock.getParentSubjectId(), clock.getRootSubjectId(), clock.getLevel(),
                clock.getScopeKey(), clock.getTaskId(), clock.getRunNumber(),
                clock.getState(), clock.getAnchorType(), clock.getAnchorSubjectId(),
                clock.getStartAt(), clock.getEnteredAt(), clock.getFirstStartAt(),
                clock.getGoalMinutes(), clock.getDeadlineMinutes(),
                clock.getPassedIntervalMinutes(), clock.getPassedMaxRepeats(),
                clock.getGoalAt(), clock.getDeadlineAt(), passedDeadlineAts(clock),
                clock.getRegulatorDeadlineAt(), clock.getCalendarPreset(),
                clock.getTimezone(), clock.getHolidayCalendarKey(),
                clock.getInitialUrgency(), clock.getUrgency(), clock.getRecipient(),
                clock.isOverridden(), clock.getReopenCount(),
                clock.getCarriedBusinessSeconds(), clock.getNudgeCount(),
                clock.getSupplementCount(), clock.getCsatScore(), clock.getClosedAt(),
                clock.getVersion(), businessElapsed, elapsed, perceived,
                pauseBusinessTotal,
                // A paused clock is frozen: its deadline shifts on
                // resume, so it is not breached (and earns no credit)
                // -- unless the deadline had already passed when the
                // pause started, in which case the breach stands
                // during the pause too (shared policy, slice A).
                end.isAfter(clock.getDeadlineAt())
                        && (!MlConstants.STATE_PAUSED.equals(clock.getState())
                        || breachedBeforePause(clock, clockPauses)),
                clock.getRegulatorDeadlineAt() != null
                        && end.isAfter(clock.getRegulatorDeadlineAt()),
                pendingOverride);
    }

    /** True when the open pause started at/after the deadline. */
    private boolean breachedBeforePause(MlClockEntity clock,
                                       List<MlPauseEntity> clockPauses) {
        return clockPauses.stream()
                .filter(pause -> pause.getEndedAt() == null)
                .anyMatch(pause -> MlConstants.passedBeforePause(
                        clock.getDeadlineAt(), pause.getStartedAt()));
    }


    List<Instant> passedDeadlineAts(MlClockEntity clock) {
        if (clock.getPassedIntervalMinutes() == null || clock.getPassedMaxRepeats() == null) {
            return List.of();
        }
        WorkingSchedule schedule = calendars.schedule(clock.getCalendarPreset());
        ZoneId zone = calendars.zone(clock.getTimezone());
        HolidayCalendar holidays = calendars.holidays(
                clock.getTenantId(), clock.getHolidayCalendarKey());
        List<Instant> result = new ArrayList<>();
        for (int i = 1; i <= clock.getPassedMaxRepeats(); i++) {
            result.add(engine.addWorkingTime(clock.getDeadlineAt(),
                    Duration.ofMinutes(clock.getPassedIntervalMinutes() * i),
                    zone, schedule, holidays));
        }
        return result;
    }

    /** Business seconds of [from,to] on the clock's calendar. */
    long businessSeconds(MlClockEntity clock, Instant from, Instant to) {
        if (!to.isAfter(from)) {
            return 0;
        }
        return engine.workingSecondsBetween(from, to, calendars.zone(clock.getTimezone()),
                calendars.schedule(clock.getCalendarPreset()),
                calendars.holidays(clock.getTenantId(), clock.getHolidayCalendarKey()));
    }

    /** Business seconds of [from,to] excluding pause intervals inside it. */
    long netBusinessSeconds(MlClockEntity clock, Instant from, Instant to) {
        return netBusinessSeconds(clock, from, to, pauses
                .findByTenantIdAndClockIdOrderByIdAsc(
                        clock.getTenantId(), clock.getId()));
    }

    /** Same, over prefetched pauses (no extra query on list paths). */
    long netBusinessSeconds(MlClockEntity clock, Instant from, Instant to,
                            List<MlPauseEntity> clockPauses) {
        if (from == null || to == null || !to.isAfter(from)) {
            return 0;
        }
        long gross = businessSeconds(clock, from, to);
        long paused = 0;
        for (MlPauseEntity pause : clockPauses) {
            Instant pauseEnd = pause.getEndedAt() == null ? to : pause.getEndedAt();
            Instant clipFrom = pause.getStartedAt().isAfter(from) ? pause.getStartedAt() : from;
            Instant clipTo = pauseEnd.isBefore(to) ? pauseEnd : to;
            if (clipTo.isAfter(clipFrom)) {
                paused += businessSeconds(clock, clipFrom, clipTo);
            }
        }
        return Math.max(0, gross - paused);
    }

    MlClockEntity requireClock(String tenantId, Long id) {
        if (id == null) {
            throw new SlaException(MlConstants.ERR_NOT_FOUND, 404, "Clock not found");
        }
        return clocks.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new SlaException(MlConstants.ERR_NOT_FOUND, 404,
                        "Clock not found"));
    }

    private Instant addMinutes(Instant start, long minutes, ZoneId zone,
                               WorkingSchedule schedule, HolidayCalendar holidays) {
        return engine.addWorkingTime(start, Duration.ofMinutes(minutes),
                zone, schedule, holidays);
    }

    private void record(MlClockEntity clock, String eventType, String actor,
                        String reasonCode, String note, String detail, Instant at) {
        events.save(new MlEventEntity(clock.getTenantId(), clock.getId(), clock.getSubjectId(),
                eventType, actor, reasonCode, note, detail, at));
        // Mirror into unified audit/outbox (AG-1) so Hub/Audit and the
        // Quickwit projection see multilevel events next to core SLA.
        // The mirror joins this transaction (AuditTrail contract);
        // the append-only ml event above remains the source of truth.
        unifiedAudit.recordInCallerTransaction(AuditTrail.AuditEvent.user(
                clock.getTenantId(), AuditMirror.CATEGORY_SLA,
                "sla.multilevel." + eventType.toLowerCase(Locale.ROOT),
                actor, "slaMlClock", String.valueOf(clock.getId()),
                MlConstants.EVENT_ESCALATED.equals(eventType)
                        ? AuditDefaults.FAILURE : AuditDefaults.SUCCESS,
                "subject=" + clock.getSubjectId() + " level=" + clock.getLevel()
                        + " scope=" + clock.getScopeKey()
                        + (reasonCode == null ? "" : " reason=" + reasonCode)
                        + (detail == null ? "" : " " + detail)
                        + " occurredAt=" + at)
                .withCorrelationId("case:" + clock.getSubjectId()));
    }

    private void touch(MlClockEntity clock) {
        // Version is the JPA @Version optimistic lock, incremented by
        // Hibernate on flush; never bumped by hand.
        clock.setUpdatedAt(now());
    }

    /**
     * Override create/decide (S1b): expectedVersion is mandatory —
     * a missing/blank value is 422 ERR_INVALID, a stale one stays
     * the 409 version conflict from {@link #checkVersion}. Other
     * lifecycle actions keep the optional check.
     */
    private void requireVersion(MlClockEntity clock, String expectedVersion) {
        if (expectedVersion == null || expectedVersion.isBlank()) {
            throw invalid("expectedVersion is required for a deadline "
                    + "override; pass the clock's current version ("
                    + clock.getVersion() + ")");
        }
        checkVersion(clock, expectedVersion);
    }

    private void checkVersion(MlClockEntity clock, String expectedVersion) {
        Long expected = parseLong(expectedVersion, "expectedVersion");
        if (expected != null && expected != clock.getVersion()) {
            throw new SlaException(MlConstants.ERR_CONFLICT, 409,
                    "Version conflict: expected " + expected
                            + " but clock is at version " + clock.getVersion());
        }
    }

    static String activeKey(String tenantId, String subjectId, String level,
                            String scopeKey) {
        return tenantId + "|" + subjectId + "|" + level + "|" + scopeKey;
    }

    private void checkTenant(String tenantId) {
        checkLength(tenantId, MlConstants.MAX_TENANT_LENGTH, "tenantId");
    }

    private void checkLength(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw invalid(field + " must be at most " + max + " characters");
        }
    }

    private void checkNotFuture(Instant at, String field) {
        if (at != null && at.isAfter(now()
                .plus(Duration.ofMinutes(MlConstants.FUTURE_SKEW_MINUTES)))) {
            throw invalid(field + " must not be in the future");
        }
    }

    /**
     * Business instant floor: not future-dated, not before the clock
     * entered, and not before the last recorded event (monotonic
     * history — backdating cannot erase a breach or reset age).
     */
    private void checkBusinessInstant(MlClockEntity clock, Instant at,
                                      String action) {
        checkNotFuture(at, "occurredAt");
        if (at.isBefore(clock.getEnteredAt())) {
            throw invalid(action + " occurredAt is before the clock start");
        }
        events.findFirstByTenantIdAndClockIdOrderByOccurredAtDescIdDesc(
                        clock.getTenantId(), clock.getId())
                .ifPresent(last -> {
                    if (at.isBefore(last.getOccurredAt())) {
                        throw invalid(action + " occurredAt is before the "
                                + "last recorded event (" + last.getEventType()
                                + " at " + last.getOccurredAt() + ")");
                    }
                });
    }

    /** Strict integral parse: "1.5", "1e3", "abc" are 422, never truncated. */
    static Long parseLong(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (!trimmed.matches("-?\\d+")) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    field + " must be a whole number");
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    field + " is out of range");
        }
    }

    static Integer parseInt(String value, String field) {
        Long parsed = parseLong(value, field);
        if (parsed == null) {
            return null;
        }
        if (parsed < Integer.MIN_VALUE || parsed > Integer.MAX_VALUE) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    field + " is out of range");
        }
        return parsed.intValue();
    }

    static MlViews.PauseView pauseView(MlPauseEntity pause) {
        return new MlViews.PauseView(pause.getId(), pause.getClockId(), pause.getReasonCode(),
                pause.getNote(), pause.getActor(), pause.getApproverId(),
                pause.getPropagatedFromClockId(), pause.getStartedAt(), pause.getEndedAt());
    }

    static MlViews.OverrideView overrideView(MlOverrideEntity override) {
        return new MlViews.OverrideView(override.getId(), override.getClockId(),
                override.getState(), override.getExtensionBusinessMinutes(),
                override.getReason(), override.getRequestedBy(), override.getDecidedBy(),
                override.getPreviewOldDeadlineAt(), override.getPreviewNewDeadlineAt(),
                override.getDecidedAt(), override.getCreatedAt());
    }

    private String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw invalid(field + " is required");
        }
        return value;
    }

    private long requireMinutes(String value, String field) {
        return requireMinutes(parseLong(value, field), field);
    }

    private long requireMinutes(Long value, String field) {
        if (value == null || value <= 0 || value > MlConstants.MAX_MINUTES) {
            throw invalid(field + " must be between 1 and "
                    + MlConstants.MAX_MINUTES + " minutes");
        }
        return value;
    }

    private SlaException invalid(String message) {
        return new SlaException(MlConstants.ERR_INVALID, 422, message);
    }

    private SlaException stateError(String message) {
        return new SlaException(MlConstants.ERR_STATE, 409, message);
    }
}
