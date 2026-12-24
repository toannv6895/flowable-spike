package com.example.spike.sla.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.sla.domain.ActionTypes;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.CalendarTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.domain.SlaTypes;
import com.example.spike.sla.domain.SuspendLimitTypes;
import com.example.spike.sla.shadow.ClockCoreSemantics;
import com.example.spike.sla.shadow.ShadowConstants;
import com.example.spike.sla.shadow.ShadowDifferentialService;
import com.example.spike.sla.domain.TimerKinds;
import com.example.spike.sla.domain.WorkingSchedule;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.application.MlClockLifecycleFacade;
import com.example.spike.sla.api.MlConstants;
import tools.jackson.databind.JsonNode;
import org.flowable.engine.TaskService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * SLA runtime lifecycle (SLA-02/SLA-04/SLA-09): create instance on scope
 * creation, reaction, assignment steps, escalation/breach timers,
 * suspend/resume, completion. Definition version is snapshotted at creation.
 */
@Service
public class SlaRuntimeService {

    private static final Logger log =
            LoggerFactory.getLogger(SlaRuntimeService.class);

    /** Scope type for a CMMN stage plan item (level STAGE clock). */
    public static final String SCOPE_STAGE = MlConstants.LEVEL_STAGE;

    private final SlaDefinitionService definitionService;
    private final HolidayCalendarService holidayCalendarService;
    private final BusinessCalendarEngine calendarEngine;
    private final SlaActionExecutor actionExecutor;
    private final SlaExpressionEvaluator expressions;
    private final SlaTimerScheduler timerScheduler;
    private final SlaInstanceRepository instanceRepository;
    private final SlaAuditWriter auditWriter;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final List<SlaBusinessCalendar> customCalendars;
    private final MlClockLifecycleFacade clockFacade;
    private final String defaultTimezone;
    // Named wallClock for symmetry with MlClockService, where a
    // local MlClockEntity named clock would shadow a clock field.
    private final Clock wallClock;
    /**
     * Classic-half completion transaction (S5): REQUIRES_NEW so the
     * classic completion commits independently of the multilevel
     * exit that follows it — an ML exit failure must neither roll
     * the classic completion back nor be swallowed; it propagates
     * to the pending-signal caller, which retries the ML half.
     */
    private final TransactionTemplate classicCompletionTx;
    private final ClockCoreSemantics semantics;
    // Shadow differential observer; null until Spring wires it,
    // and a no-op unless the fail-closed gate allows the tenant.
    private ShadowDifferentialService shadow;

    public SlaRuntimeService(SlaDefinitionService definitionService,
                             HolidayCalendarService holidayCalendarService,
                             BusinessCalendarEngine calendarEngine,
                             SlaActionExecutor actionExecutor,
                             SlaExpressionEvaluator expressions,
                             SlaTimerScheduler timerScheduler,
                             SlaInstanceRepository instanceRepository,
                             SlaAuditWriter auditWriter,
                             TaskService taskService,
                             CmmnTaskService cmmnTaskService,
                             List<SlaBusinessCalendar> customCalendars,
                             MlClockLifecycleFacade clockFacade,
                             @Value("${sla.default-timezone:" + SlaDefaults.DEFAULT_TIMEZONE + "}")
                             String defaultTimezone,
                             @Qualifier(SlaClockConfig.BEAN_NAME) Clock wallClock,
                             PlatformTransactionManager transactionManager) {
        this.definitionService = definitionService;
        this.holidayCalendarService = holidayCalendarService;
        this.calendarEngine = calendarEngine;
        this.actionExecutor = actionExecutor;
        this.expressions = expressions;
        this.timerScheduler = timerScheduler;
        this.instanceRepository = instanceRepository;
        this.auditWriter = auditWriter;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.customCalendars = customCalendars == null ? List.of() : customCalendars;
        this.clockFacade = clockFacade;
        this.defaultTimezone = defaultTimezone;
        this.wallClock = wallClock;
        this.classicCompletionTx = new TransactionTemplate(transactionManager);
        this.classicCompletionTx.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.semantics = new ClockCoreSemantics(calendarEngine);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setShadowDifferential(ShadowDifferentialService shadow) {
        this.shadow = shadow;
    }

    /**
     * The single "now" source for this service (S3): claim/reaction/
     * completion stamps and suspend/resume instants read the
     * injected SLA clock, never the static Instant.now directly, so tests
     * can fix time. Guarded by SlaClockRatchetTest.
     */
    private Instant now() {
        return wallClock.instant();
    }

    /**
     * Scope a new SLA instance binds to. {@code clockLevel} /
     * {@code clockSubjectId} / {@code clockScopeKey} name the
     * multilevel clock opened for this scope (AG-1): subject is the
     * case id for CASE/STAGE/TASK clocks (what the case panel
     * reads) and the process instance id for PROCESS/STEP clocks;
     * scopeKey is stable per scope definition for STAGE (re-entry
     * opens the next run) and per scope instance otherwise. Null
     * coordinates are derived from the scope fields.
     */
    public record ScopeBinding(String tenantId, String scopeType, String scopeId, String taskId,
                               String processInstanceId, String caseInstanceId, String initialAssignee,
                               Instant createdAt, String clockLevel, String clockSubjectId,
                               String clockScopeKey) {

        public ScopeBinding(String tenantId, String scopeType, String scopeId, String taskId,
                            String processInstanceId, String caseInstanceId,
                            String initialAssignee, Instant createdAt) {
            this(tenantId, scopeType, scopeId, taskId, processInstanceId,
                    caseInstanceId, initialAssignee, createdAt, null, null, null);
        }
    }

    /** Multilevel clock coordinates for one runtime scope. */
    record ClockCoordinates(String level, String subjectId, String scopeKey) {
    }

    @Transactional
    public SlaInstanceEntity createInstance(String definitionKey, Integer versionPin, ScopeBinding binding) {
        String tenant = binding.tenantId() == null || binding.tenantId().isBlank()
                ? SlaDefaults.DEFAULT_TENANT : binding.tenantId();
        // Producer retry (engine event redelivery / command retry):
        // the same scope + definition already has a live instance,
        // return it instead of duplicating instance, timers and the
        // multilevel clock. A completed instance does not block a
        // genuine re-entry, which arrives under a new scope id.
        SlaInstanceEntity existing = instanceRepository
                .findFirstByScopeTypeAndScopeIdOrderByIdDesc(
                        binding.scopeType(), binding.scopeId())
                .filter(i -> tenant.equals(i.getTenantId())
                        && definitionKey != null
                        && definitionKey.equals(i.getDefinitionKey())
                        && !InstanceStates.COMPLETED.equals(i.getState()))
                .orElse(null);
        if (existing != null) {
            return existing;
        }
        SlaDefinition definition = definitionService.getRequired(tenant, definitionKey, versionPin);
        Instant createdAt = binding.createdAt() == null ? now() : binding.createdAt();

        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(tenant);
        instance.setDefinitionKey(definition.key());
        instance.setDefinitionVersion(definition.version());
        instance.setDefinitionSnapshot(definitionService.toJson(definition));
        instance.setScopeType(binding.scopeType());
        instance.setScopeId(binding.scopeId());
        instance.setTaskId(binding.taskId());
        instance.setProcessInstanceId(binding.processInstanceId());
        instance.setCaseInstanceId(binding.caseInstanceId());
        instance.setState(InstanceStates.ACTIVE);
        instance.setTimezone(timezoneOf(definition).getId());
        instance.setCreatedAt(createdAt);
        instance.setInitialAssignee(binding.initialAssignee());
        instance.setLastAssignee(binding.initialAssignee());

        Map<String, Object> context = actionExecutor.context(instance, binding.initialAssignee());
        WorkingSchedule schedule = scheduleOf(definition);
        HolidayCalendar holidays = holidayCalendarService.find(tenant, definition.holidayCalendarKey());
        ZoneId zone = timezoneOf(definition);

        if (SlaTypes.tracksCompletion(definition.effectiveSlaType())) {
            Duration amount = dueDuration(definition.completionDueDateValue(),
                    definition.completionDueDateExpression(), definition.completionDueDateTimeUnit(),
                    schedule, context);
            instance.setCompletionDue(calendarEngine.addWorkingTime(createdAt, amount, zone, schedule, holidays));
        }
        if (ScopeTypes.TASK.equals(binding.scopeType())
                && SlaTypes.tracksReaction(definition.effectiveSlaType())) {
            Duration amount = dueDuration(definition.inProgressStartDueDateValue(),
                    definition.inProgressStartDueDateExpression(),
                    definition.inProgressStartDueDateTimeUnit(), schedule, context);
            instance.setReactionDue(calendarEngine.addWorkingTime(createdAt, amount, zone, schedule, holidays));
        }
        instance = instanceRepository.save(instance);
        audit(instance, AuditEventTypes.CREATED, binding.initialAssignee(),
                definition.key() + " v" + definition.version());

        if (instance.getTaskId() != null && instance.getCompletionDue() != null) {
            setTaskDueDate(instance, instance.getCompletionDue());
        }
        for (SlaDefinition.Step step : definition.safeInitialization()) {
            actionExecutor.executeStep(instance, step, AuditEventTypes.INITIALIZATION_STEP,
                    binding.initialAssignee());
        }
        scheduleTimers(instance, definition);
        enterMultilevelClock(instance, definition, binding, schedule, holidays, zone);
        return instance;
    }

    /** Assignment event: runs assignment steps, handles claim-starts-reaction. */
    @Transactional
    public void onAssignment(String taskId, String assignee) {
        SlaInstanceEntity instance = instanceRepository.findFirstByTaskIdOrderByIdDesc(taskId).orElse(null);
        if (instance == null || InstanceStates.COMPLETED.equals(instance.getState())) {
            return;
        }
        SlaDefinition definition = definitionService.fromJson(instance.getDefinitionSnapshot());
        boolean initial = !instance.isInitialAssignmentConsumed()
                && assignee != null && assignee.equals(instance.getInitialAssignee());
        instance.setInitialAssignmentConsumed(true);
        instance.setLastAssignee(assignee);
        if (assignee != null && instance.getClaimedBy() == null) {
            instance.setClaimedBy(assignee);
            instance.setClaimedAt(now());
            audit(instance, AuditEventTypes.CLAIMED, assignee, null);
            if (definition.claimStartsReaction() && instance.getReactionActual() == null
                    && instance.getReactionDue() != null) {
                applyReaction(instance, assignee);
            }
        }
        instanceRepository.save(instance);
        if (!initial && !InstanceStates.SUSPENDED.equals(instance.getState())) {
            for (SlaDefinition.Step step : definition.safeAssignment()) {
                actionExecutor.executeStep(instance, step, AuditEventTypes.ASSIGNMENT_STEP, assignee);
            }
        }
    }

    public void onScopeCompleted(String scopeType, String scopeId, String actor) {
        onScopeCompleted(scopeType, scopeId, actor, null, null, null, null);
    }

    /**
     * Scope ended. The clock coordinates are explicit for STAGE
     * scopes (the stage definition id is not stored on the classic
     * instance); other scopes derive them from the instance.
     *
     * <p>Idempotent per half (S5, design §4.3.4) — the pending-signal
     * sweeper replays this handler at-least-once, so each half must
     * be safe to re-run and neither half may short-circuit the
     * other:
     * <ol>
     *   <li>Classic half, in its own REQUIRES_NEW transaction
     *       (callers run in an afterCommit callback, where REQUIRED
     *       would join the dying transaction and the completion
     *       save would never commit — W3-SLA-3). An already
     *       COMPLETED instance is left untouched; completion steps
     *       therefore run at most once per committed classic
     *       completion. A step failure rolls the classic half back
     *       and propagates; replay re-runs the steps (external step
     *       effects are at-least-once, stated in design §8).</li>
     *   <li>Multilevel exit, after the classic half has committed,
     *       in the facade's own transaction. Closing an
     *       already-closed clock is a no-op. A failure propagates
     *       (audited first) instead of being swallowed, so the
     *       pending signal stays PENDING and the sweeper retries
     *       the ML half — previously the COMPLETED early-return
     *       meant a failed ML exit was never retried and the clock
     *       stayed ACTIVE forever (F-5-2).</li>
     * </ol>
     * The pending signal is DONE only when this method returns
     * normally, i.e. both halves are complete.
     */
    public void onScopeCompleted(String scopeType, String scopeId, String actor,
                                 String clockLevel, String clockSubjectId,
                                 String clockScopeKey, String clockOutcome) {
        ClassicCompletion classic = classicCompletionTx.execute(status ->
                completeClassicHalf(scopeType, scopeId, actor));
        exitMultilevelClock(classic.instance(), scopeType, scopeId, actor,
                clockLevel, clockSubjectId, clockScopeKey, clockOutcome,
                classic.completedAt());
    }

    /** Result of the classic half: instance (null when none) + the
     *  completion instant the multilevel exit must agree with. */
    private record ClassicCompletion(SlaInstanceEntity instance,
                                     Instant completedAt) {
    }

    private ClassicCompletion completeClassicHalf(String scopeType,
                                                  String scopeId,
                                                  String actor) {
        SlaInstanceEntity instance = ScopeTypes.TASK.equals(scopeType)
                ? instanceRepository.findFirstByTaskIdOrderByIdDesc(scopeId).orElse(null)
                : instanceRepository.findFirstByScopeTypeAndScopeIdOrderByIdDesc(scopeType, scopeId).orElse(null);
        if (instance == null) {
            // No classic instance (definition tracked neither
            // reaction nor completion, or already cleaned up): the
            // clock coordinates, when the producer knows them, are
            // still closed by the ML half so no clock outlives its
            // scope.
            return new ClassicCompletion(null, now());
        }
        if (InstanceStates.COMPLETED.equals(instance.getState())) {
            // Classic half already done (replay after a crash or an
            // ML-exit failure): do not re-run steps or re-stamp, but
            // still let the ML half run at the original completion
            // instant.
            Instant completedAt = instance.getCompletionActual() != null
                    ? instance.getCompletionActual() : now();
            return new ClassicCompletion(instance, completedAt);
        }
        SlaDefinition definition = definitionService.fromJson(instance.getDefinitionSnapshot());
        for (SlaDefinition.Step step : definition.safeCompletion()) {
            actionExecutor.executeStep(instance, step, AuditEventTypes.COMPLETION_STEP, actor);
        }
        timerScheduler.cancelAll(instance.getId());
        instance.setState(InstanceStates.COMPLETED);
        // One instant for the whole completion: the classic
        // completionActual and the multilevel exit occurredAt are
        // the same event and must agree exactly.
        Instant completedAt = now();
        instance.setCompletionActual(completedAt);
        instance.setCompletionActor(actor);
        instanceRepository.save(instance);
        audit(instance, AuditEventTypes.COMPLETED, actor, null);
        return new ClassicCompletion(instance, completedAt);
    }

    @Transactional
    public SlaInstanceEntity startProgress(Long instanceId, String tenantId, String actor) {
        SlaInstanceEntity instance = getRequired(instanceId, tenantId);
        if (instance.getReactionDue() == null) {
            throw new SlaException(ErrorCodes.INSTANCE_STATE_INVALID, 409,
                    "SLA instance has no reaction time configured");
        }
        if (instance.getReactionActual() != null) {
            return instance;
        }
        applyReaction(instance, actor);
        instanceRepository.save(instance);
        return instance;
    }

    private void applyReaction(SlaInstanceEntity instance, String actor) {
        instance.setReactionActual(now());
        instance.setReactionActor(actor);
        timerScheduler.cancel(instance.getId(), Set.of(TimerKinds.REACTION_BREACH));
        cancelEscalationTimers(instance, SlaTypes.IN_PROGRESS_START);
        audit(instance, AuditEventTypes.REACTION, actor, null);
    }

    /**
     * Classic suspend input. {@code reason} is the free-text audit
     * reason existing clients send; {@code reasonCode} optionally
     * carries the shared closed pause reason (MlConstants) and is
     * validated when present. {@code note}/{@code approverId}/
     * {@code plannedBusinessMinutes} are forwarded to the paired
     * multilevel pause so its long-pause approver rule applies to the
     * classic path too.
     */
    public record SuspendCommand(String reason, String reasonCode,
                                 String note, String approverId,
                                 String plannedBusinessMinutes) {
    }

    @Transactional
    public SlaInstanceEntity suspend(Long instanceId, String tenantId,
                                     String actor,
                                     Set<String> actorGroups,
                                     String reason) {
        return suspend(instanceId, tenantId, actor, actorGroups,
                new SuspendCommand(reason, null, null, null, null));
    }

    @Transactional
    public SlaInstanceEntity suspend(Long instanceId, String tenantId,
                                     String actor,
                                     Set<String> actorGroups,
                                     SuspendCommand command) {
        return suspendInternal(getRequired(instanceId, tenantId), actor,
                actorGroups, command, true);
    }

    private SlaInstanceEntity suspendInternal(SlaInstanceEntity instance,
                                              String actor,
                                              Set<String> actorGroups,
                                              SuspendCommand command,
                                              boolean syncMultilevel) {
        SuspendCommand cmd = command == null
                ? new SuspendCommand(null, null, null, null, null)
                : command;
        if (cmd.reasonCode() != null && !cmd.reasonCode().isBlank()
                && !MlConstants.PAUSE_REASONS.contains(cmd.reasonCode())) {
            throw new SlaException(MlConstants.ERR_INVALID, 422,
                    "reasonCode must be one of the closed set "
                            + MlConstants.PAUSE_REASONS);
        }
        SlaDefinition definition = definitionService.fromJson(
                instance.getDefinitionSnapshot());
        if (!definition.suspendAllowedEffective()) {
            throw new SlaException(ErrorCodes.SUSPEND_NOT_ALLOWED, 409,
                    "Suspend is not allowed for SLA " + definition.key());
        }
        if (InstanceStates.COMPLETED.equals(instance.getState())
                || InstanceStates.SUSPENDED.equals(instance.getState())) {
            throw new SlaException(ErrorCodes.INSTANCE_STATE_INVALID, 409,
                    "SLA instance cannot be suspended in state "
                            + instance.getState());
        }
        requireSuspendRole(instance, definition, actor, actorGroups);

        Instant now = now();
        WorkingSchedule schedule = scheduleOf(definition);
        HolidayCalendar holidays = holidayCalendarService.find(
                instance.getTenantId(), definition.holidayCalendarKey());
        ZoneId zone = ZoneId.of(instance.getTimezone());
        if (instance.getReactionDue() != null
                && instance.getReactionActual() == null) {
            instance.setRemainingReactionSeconds(remainingSeconds(now,
                    instance.getReactionDue(), zone, schedule, holidays));
        }
        if (instance.getCompletionDue() != null) {
            instance.setRemainingCompletionSeconds(remainingSeconds(now,
                    instance.getCompletionDue(), zone, schedule, holidays));
        }
        timerScheduler.cancelAll(instance.getId());
        instance.setState(InstanceStates.SUSPENDED);
        instance.setSuspendedAt(now);
        instance.setSuspendCount(instance.getSuspendCount() + 1);
        instanceRepository.save(instance);
        audit(instance, AuditEventTypes.SUSPENDED, actor,
                suspendAuditDetail(cmd));

        Instant autoResumeAt = suspendLimitInstant(instance, definition,
                now);
        if (autoResumeAt != null) {
            timerScheduler.schedule(instance.getId(),
                    TimerKinds.AUTO_RESUME, null, autoResumeAt);
        }
        if (syncMultilevel) {
            // Same transaction: if the multilevel pause is rejected
            // (e.g. planned long pause without approver) the classic
            // suspend rolls back too -- the pair never diverges
            // silently. No paired clock / already paused is a
            // converged no-op recorded in the sync audit.
            ClockCoordinates coordinates = coordinatesOf(null, instance);
            String result = clockFacade.pauseScope(instance.getTenantId(),
                    actor, coordinates.level(), coordinates.subjectId(),
                    coordinates.scopeKey(),
                    new MlRequests.Pause(
                            cmd.reasonCode() == null
                                    || cmd.reasonCode().isBlank()
                                    ? MlConstants.PAUSE_REASON_CLASSIC_SUSPEND
                                    : cmd.reasonCode(),
                            pauseNote(cmd), now, null, null,
                            cmd.plannedBusinessMinutes(),
                            cmd.approverId()));
            audit(instance, AuditEventTypes.CLOCK_SYNC, actor,
                    "multilevelPause=" + result + " level="
                            + coordinates.level() + " subject="
                            + coordinates.subjectId());
        }
        return instance;
    }

    private String suspendAuditDetail(SuspendCommand cmd) {
        StringBuilder detail = new StringBuilder();
        if (cmd.reasonCode() != null && !cmd.reasonCode().isBlank()) {
            detail.append("reasonCode=").append(cmd.reasonCode());
        }
        if (cmd.reason() != null && !cmd.reason().isBlank()) {
            if (!detail.isEmpty()) {
                detail.append(' ');
            }
            detail.append(cmd.reason());
        }
        return detail.isEmpty() ? null : detail.toString();
    }

    private String pauseNote(SuspendCommand cmd) {
        if (cmd.note() != null && !cmd.note().isBlank()) {
            return cmd.note();
        }
        if (cmd.reason() != null && !cmd.reason().isBlank()) {
            return cmd.reason();
        }
        return "classic suspend";
    }

    @Transactional
    public SlaInstanceEntity resume(Long instanceId, String tenantId,
                                    String actor) {
        return resume(instanceId, tenantId, actor, null);
    }

    @Transactional
    public SlaInstanceEntity resume(Long instanceId, String tenantId,
                                    String actor, String approverId) {
        return resumeInternal(getRequired(instanceId, tenantId), actor,
                false, approverId, true);
    }

    private SlaInstanceEntity resumeInternal(SlaInstanceEntity instance,
                                             String actor,
                                             boolean automatic) {
        return resumeInternal(instance, actor, automatic, null, true);
    }

    private SlaInstanceEntity resumeInternal(SlaInstanceEntity instance,
                                             String actor,
                                             boolean automatic,
                                             String approverId,
                                             boolean syncMultilevel) {
        if (!InstanceStates.SUSPENDED.equals(instance.getState())) {
            if (automatic) {
                return instance;
            }
            throw new SlaException(ErrorCodes.INSTANCE_STATE_INVALID, 409,
                    "SLA instance is not suspended");
        }
        SlaDefinition definition = definitionService.fromJson(
                instance.getDefinitionSnapshot());
        Instant now = now();
        WorkingSchedule schedule = scheduleOf(definition);
        HolidayCalendar holidays = holidayCalendarService.find(
                instance.getTenantId(), definition.holidayCalendarKey());
        ZoneId zone = ZoneId.of(instance.getTimezone());

        if (instance.getSuspendedAt() != null) {
            instance.setSuspendedTotalSeconds(
                    instance.getSuspendedTotalSeconds() + Math.max(0,
                            Duration.between(instance.getSuspendedAt(), now)
                                    .getSeconds()));
        }
        Instant suspendedAt = instance.getSuspendedAt();
        Instant completionDueBefore = instance.getCompletionDue();
        instance.setReactionDue(shiftDue(now,
                instance.getRemainingReactionSeconds(),
                instance.isReactionBreached(), instance.getReactionDue(),
                zone, schedule, holidays));
        instance.setCompletionDue(shiftDue(now,
                instance.getRemainingCompletionSeconds(),
                instance.isCompletionBreached(),
                instance.getCompletionDue(), zone, schedule, holidays));
        instance.setRemainingReactionSeconds(null);
        instance.setRemainingCompletionSeconds(null);
        instance.setSuspendedAt(null);
        instance.setState(InstanceStates.ACTIVE);
        instanceRepository.save(instance);
        if (instance.getTaskId() != null
                && instance.getCompletionDue() != null) {
            setTaskDueDate(instance, instance.getCompletionDue());
        }
        audit(instance, automatic ? AuditEventTypes.AUTO_RESUMED
                : AuditEventTypes.RESUMED, actor, null);
        scheduleTimers(instance, definition);
        if (syncMultilevel) {
            ClockCoordinates coordinates = coordinatesOf(null, instance);
            if (automatic) {
                // Auto-resume is definition policy, not a human
                // decision: a multilevel resume that still needs a
                // long-pause approver must not roll the classic
                // auto-resume back into a timer retry loop. It runs
                // in its own transaction; failure is audited and the
                // clock stays paused for a human resume with approver.
                try {
                    String result = clockFacade.resumeScopeSeparate(
                            instance.getTenantId(),
                            actor == null
                                    ? SlaDefaults.SYSTEM_ACTOR : actor,
                            coordinates.level(), coordinates.subjectId(),
                            coordinates.scopeKey(), approverId, null, now);
                    audit(instance, AuditEventTypes.CLOCK_SYNC, actor,
                            "multilevelResume=" + result);
                } catch (RuntimeException e) {
                    audit(instance, AuditEventTypes.ACTION_FAILED, actor,
                            "multilevel auto-resume sync failed: "
                                    + e.getMessage());
                }
            } else {
                // Manual resume is atomic with the multilevel resume:
                // a long pause without approver fails both halves.
                String result = clockFacade.resumeScope(
                        instance.getTenantId(), actor, coordinates.level(),
                        coordinates.subjectId(), coordinates.scopeKey(),
                        approverId, null, now);
                audit(instance, AuditEventTypes.CLOCK_SYNC, actor,
                        "multilevelResume=" + result);
            }
        }
        if (shadow != null && suspendedAt != null) {
            shadow.observeResume(instance.getTenantId(),
                    ShadowConstants.SOURCE_CLASSIC, suspendedAt, now,
                    completionDueBefore, instance.isCompletionBreached(),
                    instance.getCompletionDue(), zone, schedule, holidays);
        }
        return instance;
    }

    // ------------------------------------------------------------------
    // Paired-instance operations called by MlClockLifecycleFacade when
    // the multilevel side drives (pause/resume/extension). They join
    // the facade transaction. A classic gate that forbids suspend
    // (definition or role) does not fail the multilevel operation:
    // the divergence is then by definition/policy and is audited on
    // the classic instance instead of being silent.
    // ------------------------------------------------------------------

    @Transactional
    public String suspendPairedClock(String tenantId, String actor,
                                     Set<String> actorGroups,
                                     String level, String subjectId,
                                     String scopeKey, String taskId,
                                     MlRequests.Pause request) {
        SlaInstanceEntity instance = findPairedInstance(tenantId, level,
                subjectId, taskId);
        if (instance == null) {
            return "NO_INSTANCE";
        }
        if (InstanceStates.SUSPENDED.equals(instance.getState())) {
            return "ALREADY_SUSPENDED";
        }
        if (InstanceStates.COMPLETED.equals(instance.getState())) {
            return "INSTANCE_COMPLETED";
        }
        try {
            suspendInternal(instance, actor, actorGroups,
                    new SuspendCommand(request == null ? null
                            : request.note(),
                            request == null ? null : request.reasonCode(),
                            request == null ? null : request.note(),
                            request == null ? null : request.approverId(),
                            request == null ? null
                                    : request.plannedBusinessMinutes()),
                    false);
            return "SUSPENDED";
        } catch (SlaException e) {
            audit(instance, AuditEventTypes.CLOCK_SYNC, actor,
                    "classicSuspendSkipped=" + e.getMessage());
            return "SKIPPED";
        }
    }

    @Transactional
    public String resumePairedClock(String tenantId, String actor,
                                    String level, String subjectId,
                                    String scopeKey, String taskId,
                                    String approverId) {
        SlaInstanceEntity instance = findPairedInstance(tenantId, level,
                subjectId, taskId);
        if (instance == null) {
            return "NO_INSTANCE";
        }
        if (!InstanceStates.SUSPENDED.equals(instance.getState())) {
            return "NOT_SUSPENDED";
        }
        resumeInternal(instance, actor, false, approverId, false);
        return "RESUMED";
    }

    /**
     * Apply an approved multilevel extension to the paired classic
     * completion due (same business amount, classic calendar).
     * Suspended instances grow their remaining time instead; recorded
     * breach history is kept.
     */
    @Transactional
    public String extendPairedClock(String tenantId, String actor,
                                    String level, String subjectId,
                                    String scopeKey, String taskId,
                                    long extensionBusinessMinutes) {
        SlaInstanceEntity instance = findPairedInstance(tenantId, level,
                subjectId, taskId);
        if (instance == null) {
            return "NO_INSTANCE";
        }
        if (InstanceStates.COMPLETED.equals(instance.getState())) {
            audit(instance, AuditEventTypes.CLOCK_SYNC, actor,
                    "classicExtensionSkipped=instance completed");
            return "INSTANCE_COMPLETED";
        }
        if (instance.getCompletionDue() == null
                && instance.getRemainingCompletionSeconds() == null) {
            return "NO_COMPLETION_DUE";
        }
        if (InstanceStates.SUSPENDED.equals(instance.getState())) {
            if (instance.getRemainingCompletionSeconds() != null) {
                instance.setRemainingCompletionSeconds(
                        instance.getRemainingCompletionSeconds()
                                + extensionBusinessMinutes * 60L);
            }
            instanceRepository.save(instance);
        } else {
            SlaDefinition definition = definitionService.fromJson(
                    instance.getDefinitionSnapshot());
            WorkingSchedule schedule = scheduleOf(definition);
            HolidayCalendar holidays = holidayCalendarService.find(
                    instance.getTenantId(),
                    definition.holidayCalendarKey());
            Instant before = instance.getCompletionDue();
            instance.setCompletionDue(calendarEngine.addWorkingTime(
                    before, Duration.ofMinutes(extensionBusinessMinutes),
                    ZoneId.of(instance.getTimezone()), schedule, holidays));
            instanceRepository.save(instance);
            timerScheduler.cancelAll(instance.getId());
            scheduleTimers(instance, definition);
            if (instance.getTaskId() != null) {
                setTaskDueDate(instance, instance.getCompletionDue());
            }
            audit(instance, AuditEventTypes.EXTENSION_APPLIED, actor,
                    "extensionBusinessMinutes="
                            + extensionBusinessMinutes + " completionDue "
                            + before + " -> "
                            + instance.getCompletionDue());
            return "EXTENDED";
        }
        audit(instance, AuditEventTypes.EXTENSION_APPLIED, actor,
                "extensionBusinessMinutes=" + extensionBusinessMinutes
                        + " applied to remaining suspended time");
        return "EXTENDED_SUSPENDED";
    }

    /**
     * Inverse of {@link #coordinatesOf}: the classic instance paired
     * with a multilevel clock, or null when there is none (standalone
     * clock) or the pairing is ambiguous. STAGE clocks carry the
     * stage definition id as scopeKey while the classic instance
     * carries the stage instance id, so STAGE pairing falls back to
     * the single non-completed stage instance of the case; several
     * parallel stages are ambiguous and sync is skipped (audited by
     * the caller) until pairing coordinates are stored on the
     * instance.
     */
    private SlaInstanceEntity findPairedInstance(String tenantId,
                                                 String level,
                                                 String subjectId,
                                                 String taskId) {
        SlaInstanceEntity instance = switch (level == null ? "" : level) {
            case MlConstants.LEVEL_CASE -> instanceRepository
                    .findFirstByScopeTypeAndScopeIdOrderByIdDesc(
                            ScopeTypes.CASE, subjectId).orElse(null);
            case MlConstants.LEVEL_PROCESS -> instanceRepository
                    .findFirstByScopeTypeAndScopeIdOrderByIdDesc(
                            ScopeTypes.BPMN, subjectId).orElse(null);
            case MlConstants.LEVEL_STEP, MlConstants.LEVEL_TASK ->
                    taskId == null ? null : instanceRepository
                            .findFirstByTaskIdOrderByIdDesc(taskId)
                            .orElse(null);
            case MlConstants.LEVEL_STAGE -> {
                List<SlaInstanceEntity> stages = instanceRepository
                        .findByTenantIdAndScopeTypeAndCaseInstanceIdOrderByIdDesc(
                                tenantId, SCOPE_STAGE, subjectId)
                        .stream()
                        .filter(i -> !InstanceStates.COMPLETED
                                .equals(i.getState()))
                        .toList();
                yield stages.size() == 1 ? stages.get(0) : null;
            }
            default -> null;
        };
        if (instance != null
                && !tenantId.equals(instance.getTenantId())) {
            return null;
        }
        return instance;
    }

    /** Remaining working seconds, rounded up so resume never moves due earlier. */
    private long remainingSeconds(Instant now, Instant due, ZoneId zone,
                                  WorkingSchedule schedule, HolidayCalendar holidays) {
        return semantics.classicRemainingSeconds(now, due, zone, schedule,
                holidays);
    }

    private Instant shiftDue(Instant now, Long remainingSeconds, boolean breached, Instant currentDue,
                             ZoneId zone, WorkingSchedule schedule, HolidayCalendar holidays) {
        return semantics.classicShiftDue(now, remainingSeconds, breached,
                currentDue, zone, schedule, holidays);
    }

    /** Timer callback entry point used by the scheduler implementation. */
    @Transactional
    public void onTimerFired(Long instanceId, String kind, String stepId) {
        SlaInstanceEntity instance = instanceRepository.findById(instanceId).orElse(null);
        if (instance == null || InstanceStates.COMPLETED.equals(instance.getState())) {
            return;
        }
        // Tenant MDC for this firing (observability), whichever
        // scheduler delivered it (poller or Flowable job); restored
        // afterwards so the tenant never leaks into the next unit
        // of work on this thread.
        java.util.Map<String, String> previousMdc =
                MDC.getCopyOfContextMap();
        if (instance.getTenantId() != null
                && !instance.getTenantId().isBlank()) {
            MDC.put("tenantId", instance.getTenantId());
        }
        try {
            onTimerFiredInternal(instance, kind, stepId);
        } finally {
            if (previousMdc == null || previousMdc.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(previousMdc);
            }
        }
    }

    private void onTimerFiredInternal(SlaInstanceEntity instance,
                                      String kind, String stepId) {
        switch (kind) {
            case TimerKinds.AUTO_RESUME -> resumeInternal(instance, null, true);
            case TimerKinds.REACTION_BREACH -> {
                // Idempotent: a duplicate/retry fire must not re-audit the breach.
                if (instance.getReactionActual() == null && !instance.isReactionBreached()
                        && !InstanceStates.SUSPENDED.equals(instance.getState())) {
                    instance.setReactionBreached(true);
                    instanceRepository.save(instance);
                    audit(instance, AuditEventTypes.REACTION_BREACHED, null, caseSuspendDetail(instance));
                }
            }
            case TimerKinds.COMPLETION_BREACH -> {
                if (!instance.isCompletionBreached()
                        && !InstanceStates.SUSPENDED.equals(instance.getState())) {
                    instance.setCompletionBreached(true);
                    instanceRepository.save(instance);
                    audit(instance, AuditEventTypes.COMPLETION_BREACHED, null, caseSuspendDetail(instance));
                }
            }
            case TimerKinds.ESCALATION -> fireEscalation(instance, stepId);
            default -> { /* unknown timer kind */ }
        }
    }

    private void fireEscalation(SlaInstanceEntity instance, String stepId) {
        if (InstanceStates.SUSPENDED.equals(instance.getState())) {
            return;
        }
        SlaDefinition definition = definitionService.fromJson(instance.getDefinitionSnapshot());
        for (SlaDefinition.EscalationStep step : definition.safeEscalation()) {
            if (!step.stepId().equals(stepId) || hasFired(instance, stepId)) {
                continue;
            }
            if (SlaTypes.IN_PROGRESS_START.equals(step.escalationType())
                    && instance.getReactionActual() != null) {
                return;
            }
            markFired(instance, stepId);
            instanceRepository.save(instance);
            actionExecutor.executeStep(instance, step.asStep(), AuditEventTypes.ESCALATION_STEP, null);
        }
    }

    private void scheduleTimers(SlaInstanceEntity instance, SlaDefinition definition) {
        if (instance.getReactionDue() != null && instance.getReactionActual() == null) {
            timerScheduler.schedule(instance.getId(), TimerKinds.REACTION_BREACH, null,
                    instance.getReactionDue());
        }
        if (instance.getCompletionDue() != null) {
            timerScheduler.schedule(instance.getId(), TimerKinds.COMPLETION_BREACH, null,
                    instance.getCompletionDue());
        }
        WorkingSchedule schedule = scheduleOf(definition);
        HolidayCalendar holidays = holidayCalendarService.find(instance.getTenantId(),
                definition.holidayCalendarKey());
        ZoneId zone = ZoneId.of(instance.getTimezone());
        Map<String, Object> context = actionExecutor.context(instance, null);
        for (SlaDefinition.EscalationStep step : definition.safeEscalation()) {
            if (hasFired(instance, step.stepId())) {
                continue;
            }
            Instant due = SlaTypes.IN_PROGRESS_START.equals(step.escalationType())
                    ? instance.getReactionDue() : instance.getCompletionDue();
            if (due == null) {
                continue;
            }
            if (SlaTypes.IN_PROGRESS_START.equals(step.escalationType())
                    && instance.getReactionActual() != null) {
                continue;
            }
            Duration amount = dueDuration(step.escalationTimeValue(), step.escalationTimeExpression(),
                    step.escalationTimeUnit(), schedule, context);
            Instant fireAt = "before".equals(step.escalationRelativeType())
                    ? calendarEngine.subtractWorkingTime(due, amount, zone, schedule, holidays)
                    : calendarEngine.addWorkingTime(due, amount, zone, schedule, holidays);
            timerScheduler.schedule(instance.getId(), TimerKinds.ESCALATION, step.stepId(), fireAt);
        }
    }

    private void cancelEscalationTimers(SlaInstanceEntity instance, String escalationType) {
        SlaDefinition definition = definitionService.fromJson(instance.getDefinitionSnapshot());
        for (SlaDefinition.EscalationStep step : definition.safeEscalation()) {
            if (escalationType.equals(step.escalationType())) {
                markFired(instance, step.stepId());
            }
        }
        // Scheduler cancels by kind; remaining completion escalations are rescheduled.
        timerScheduler.cancel(instance.getId(), Set.of(TimerKinds.ESCALATION));
        scheduleTimers(instance, definition);
    }

    private Instant suspendLimitInstant(SlaInstanceEntity instance, SlaDefinition definition, Instant now) {
        SlaDefinition.SuspendTimeLimit limit = definition.suspendTimeLimitConfig();
        if (limit == null || limit.type() == null || SuspendLimitTypes.UNLIMITED.equals(limit.type())) {
            return null;
        }
        return switch (limit.type()) {
            case SuspendLimitTypes.COMPLETION -> instance.getCompletionDue();
            case SuspendLimitTypes.IN_PROGRESS_START -> instance.getReactionDue();
            case SuspendLimitTypes.RELATED_TO_COMPLETION, SuspendLimitTypes.RELATED_TO_IN_PROGRESS_START -> {
                WorkingSchedule schedule = scheduleOf(definition);
                HolidayCalendar holidays = holidayCalendarService.find(instance.getTenantId(),
                        definition.holidayCalendarKey());
                Duration amount = dueDuration(limit.value(), null, limit.unit(), schedule,
                        actionExecutor.context(instance, null));
                yield calendarEngine.addWorkingTime(now, amount, ZoneId.of(instance.getTimezone()),
                        schedule, holidays);
            }
            default -> null;
        };
    }

    private void requireSuspendRole(SlaInstanceEntity instance, SlaDefinition definition,
                                    String actor, Set<String> actorGroups) {
        List<String> roles = definition.safeSuspendRoles();
        if (roles.isEmpty()) {
            roles = List.of(SuspendLimitTypes.ROLE_ASSIGNEE, SuspendLimitTypes.ROLE_OWNER);
        }
        Task task = actionExecutor.findTask(instance);
        boolean allowed = false;
        for (String role : roles) {
            allowed |= switch (role) {
                case SuspendLimitTypes.ROLE_ASSIGNEE -> actor != null && task != null
                        && actor.equals(task.getAssignee());
                case SuspendLimitTypes.ROLE_OWNER -> actor != null && task != null
                        && actor.equals(task.getOwner());
                case SuspendLimitTypes.ROLE_CANDIDATES -> hasIdentity(instance, actor, actorGroups, "candidate");
                case SuspendLimitTypes.ROLE_PARTICIPANTS -> hasIdentity(instance, actor, actorGroups, "participant");
                default -> false;
            };
        }
        if (!allowed && actorGroups != null && actorGroups.contains(SlaDefaults.PERMISSION_ACCESS_SLAS)) {
            allowed = true;
        }
        if (!allowed) {
            throw new SlaException(ErrorCodes.SUSPEND_NOT_ALLOWED, 403,
                    "User " + actor + " may not suspend this SLA instance");
        }
    }

    private boolean hasIdentity(SlaInstanceEntity instance, String actor, Set<String> actorGroups, String type) {
        if (instance.getTaskId() == null) {
            return false;
        }
        List<IdentityLink> links = actionExecutor.isCmmnTask(instance)
                ? cmmnTaskService.getIdentityLinksForTask(instance.getTaskId())
                : taskService.getIdentityLinksForTask(instance.getTaskId());
        return links.stream().anyMatch(link -> type.equals(link.getType())
                && ((actor != null && actor.equals(link.getUserId()))
                || (actorGroups != null && link.getGroupId() != null && actorGroups.contains(link.getGroupId()))));
    }

    /** PRD decision 3: record parent case suspend state when a child task breaches. */
    private String caseSuspendDetail(SlaInstanceEntity instance) {
        if (instance.getCaseInstanceId() == null || ScopeTypes.CASE.equals(instance.getScopeType())) {
            return null;
        }
        return instanceRepository
                .findFirstByScopeTypeAndScopeIdOrderByIdDesc(ScopeTypes.CASE, instance.getCaseInstanceId())
                .map(caseInstance -> "caseSlaState=" + caseInstance.getState())
                .orElse(null);
    }

    private Duration dueDuration(String value, String expression, String unit,
                                 WorkingSchedule schedule, Map<String, Object> context) {
        double amount = expression != null && !expression.isBlank()
                ? expressions.evaluateNumber(expression, context)
                : Double.parseDouble(value == null ? "0" : value.trim());
        return calendarEngine.toDuration(amount, unit, schedule);
    }

    public WorkingSchedule scheduleOf(SlaDefinition definition) {
        return switch (definition.effectiveCalendarType()) {
            case CalendarTypes.ALWAYS -> WorkingSchedule.always();
            case CalendarTypes.WORKING_WEEK -> definition.workingWeekIntervals() != null
                    && !definition.workingWeekIntervals().isEmpty()
                    ? WorkingSchedule.fromIntervals(definition.workingWeekIntervals())
                    : WorkingSchedule.preset(definition.businessCalendarValue());
            case CalendarTypes.CUSTOM -> customCalendars.stream()
                    .filter(c -> c.name().equals(definition.businessCalendarValue()))
                    .findFirst()
                    .map(SlaBusinessCalendar::schedule)
                    .orElseThrow(() -> new SlaException(ErrorCodes.CUSTOM_CALENDAR_NOT_FOUND, 400,
                            "Custom business calendar " + definition.businessCalendarValue() + " not found"));
            default -> WorkingSchedule.always();
        };
    }

    private ZoneId timezoneOf(SlaDefinition definition) {
        String timezone = definition.timezone() == null || definition.timezone().isBlank()
                ? defaultTimezone : definition.timezone();
        return ZoneId.of(timezone);
    }

    private void setTaskDueDate(SlaInstanceEntity instance, Instant due) {
        try {
            if (actionExecutor.isCmmnTask(instance)) {
                cmmnTaskService.setDueDate(instance.getTaskId(), java.util.Date.from(due));
            } else {
                taskService.setDueDate(instance.getTaskId(), java.util.Date.from(due));
            }
        } catch (Exception ignored) {
            // Task may not be queryable yet inside the create event; the
            // listener also sets dueDate directly on the DelegateTask.
        }
    }

    private boolean hasFired(SlaInstanceEntity instance, String stepId) {
        return firedStepIds(instance).contains(stepId);
    }

    private void markFired(SlaInstanceEntity instance, String stepId) {
        List<String> fired = new ArrayList<>(firedStepIds(instance));
        if (!fired.contains(stepId)) {
            fired.add(stepId);
        }
        instance.setFiredEscalationStepIds(String.join(",", fired));
    }

    private List<String> firedStepIds(SlaInstanceEntity instance) {
        String raw = instance.getFiredEscalationStepIds();
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(",")).filter(s -> !s.isBlank()).toList();
    }

    public SlaInstanceEntity getRequired(Long instanceId) {
        return instanceRepository.findById(instanceId)
                .orElseThrow(() -> new SlaException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                        "SLA instance " + instanceId + " not found"));
    }

    /** Tenant-scoped lookup for API callers: another tenant's instance is a 404. */
    public SlaInstanceEntity getRequired(Long instanceId, String tenantId) {
        String tenant = tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
        SlaInstanceEntity instance = getRequired(instanceId);
        if (!tenant.equals(instance.getTenantId())) {
            throw new SlaException(ErrorCodes.INSTANCE_NOT_FOUND, 404,
                    "SLA instance " + instanceId + " not found");
        }
        return instance;
    }

    public List<SlaInstanceEntity> listInstances(String tenantId, String scopeId, String state) {
        String tenant = tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
        if (scopeId != null && !scopeId.isBlank()) {
            return instanceRepository.findByTenantIdAndScopeIdOrderByIdDesc(tenant, scopeId);
        }
        if (state != null && !state.isBlank()) {
            return instanceRepository.findByTenantIdAndStateOrderByIdDesc(tenant, state);
        }
        return instanceRepository.findByTenantIdOrderByIdDesc(tenant);
    }


    // ------------------------------------------------------------------
    // Multilevel clock wiring (AG-1): every SLA definition reference
    // that creates a runtime instance also opens the independent
    // CASE/STAGE/PROCESS/STEP/TASK clock for that scope, and scope
    // end closes it. Deadline derives from the completion due (or
    // the reaction due for reaction-only definitions), Goal from
    // the reaction due when it precedes the deadline.
    // ------------------------------------------------------------------

    private void enterMultilevelClock(SlaInstanceEntity instance,
                                      SlaDefinition definition,
                                      ScopeBinding binding,
                                      WorkingSchedule schedule,
                                      HolidayCalendar holidays, ZoneId zone) {
        Instant deadlineDue = instance.getCompletionDue() != null
                ? instance.getCompletionDue() : instance.getReactionDue();
        if (deadlineDue == null) {
            // slaType=none: nothing to measure, no clock. The
            // classic instance still runs its lifecycle steps.
            return;
        }
        ClockCoordinates coordinates = coordinatesOf(binding, instance);
        String preset = clockPresetOf(definition);
        boolean presetSchedule = preset != null;
        long deadlineMinutes = clockMinutes(instance.getCreatedAt(), deadlineDue,
                presetSchedule, schedule, holidays, zone);
        if (deadlineMinutes < 1 || deadlineMinutes > MlConstants.MAX_MINUTES) {
            audit(instance, AuditEventTypes.ACTION_FAILED, binding.initialAssignee(),
                    "multilevel clock skipped: deadlineMinutes=" + deadlineMinutes
                            + " outside 1.." + MlConstants.MAX_MINUTES);
            return;
        }
        Long goalMinutes = null;
        if (instance.getCompletionDue() != null
                && SlaTypes.tracksReaction(definition.effectiveSlaType())) {
            // Goal = reaction target. The classic instance only
            // materialises reactionDue for TASK scope, so for
            // CASE/STAGE/PROCESS/STEP derive it from the definition
            // reaction value directly.
            long goal;
            if (instance.getReactionDue() != null
                    && instance.getReactionDue().isBefore(instance.getCompletionDue())) {
                goal = clockMinutes(instance.getCreatedAt(),
                        instance.getReactionDue(), presetSchedule, schedule,
                        holidays, zone);
            } else if (instance.getReactionDue() == null) {
                try {
                    Duration reaction = dueDuration(
                            definition.inProgressStartDueDateValue(),
                            definition.inProgressStartDueDateExpression(),
                            definition.inProgressStartDueDateTimeUnit(), schedule,
                            actionExecutor.context(instance,
                                    binding.initialAssignee()));
                    goal = (reaction.getSeconds() + 59) / 60;
                } catch (RuntimeException e) {
                    goal = 0;
                }
            } else {
                goal = 0;
            }
            if (goal >= 1 && goal < deadlineMinutes) {
                goalMinutes = goal;
            }
        }
        clockFacade.enter(instance.getTenantId(), binding.initialAssignee(),
                new MlRequests.CreateClock(
                        coordinates.subjectId(), null, null,
                        coordinates.level(), coordinates.scopeKey(),
                        instance.getTaskId(), MlConstants.ANCHOR_SELF,
                        goalMinutes == null ? null : String.valueOf(goalMinutes),
                        String.valueOf(deadlineMinutes),
                        null, null, null,
                        presetSchedule ? preset : CalendarTypes.ALWAYS,
                        instance.getTimezone(),
                        // Only pass the holiday key when the tenant
                        // calendar exists; the multilevel resolver
                        // fails closed on an unknown key.
                        holidays == null ? null : definition.holidayCalendarKey(),
                        null, clockRecipientOf(definition, binding),
                        null, null, instance.getCreatedAt()));
    }

    /**
     * Close the clock(s) of an ended scope. CASE/PROCESS end closes
     * every still-active clock of the subject (child stage/step/
     * task scopes ended with it). Already-closed clocks are a
     * no-op (facade filters to active runs), so replay is safe.
     *
     * <p>A close failure is audited on the classic instance, logged
     * and then <em>rethrown</em> (S5): the classic half has already
     * committed in its own transaction, so propagating cannot roll
     * it back, and the pending-signal caller must know the ML half
     * is unfinished so the sweeper retries it. Swallowing the
     * failure here was the F-5-2 loss window.
     */
    private void exitMultilevelClock(SlaInstanceEntity instance, String scopeType,
                                     String scopeId, String actor,
                                     String clockLevel, String clockSubjectId,
                                     String clockScopeKey, String clockOutcome,
                                     Instant occurredAt) {
        ClockCoordinates coordinates = clockLevel != null
                ? new ClockCoordinates(clockLevel, clockSubjectId, clockScopeKey)
                : instance == null ? null
                        : coordinatesOf(null, instance);
        if (coordinates == null || coordinates.subjectId() == null) {
            return;
        }
        String tenant = instance == null ? SlaDefaults.DEFAULT_TENANT
                : instance.getTenantId();
        String outcome = clockOutcome != null
                && MlConstants.CLOSED_STATES.contains(clockOutcome)
                ? clockOutcome : MlConstants.STATE_COMPLETED;
        try {
            if (MlConstants.LEVEL_CASE.equals(coordinates.level())
                    || MlConstants.LEVEL_PROCESS.equals(coordinates.level())) {
                clockFacade.exitAll(tenant, actor, coordinates.subjectId(),
                        outcome, occurredAt);
            } else {
                clockFacade.exit(tenant, actor, coordinates.subjectId(),
                        coordinates.level(), coordinates.scopeKey(),
                        outcome, occurredAt);
            }
        } catch (RuntimeException e) {
            log.error("Multilevel clock exit failed for {} {} level={} subject={}: {}",
                    scopeType, scopeId, coordinates.level(),
                    coordinates.subjectId(), e.getMessage(), e);
            if (instance != null) {
                try {
                    audit(instance, AuditEventTypes.ACTION_FAILED, actor,
                            "multilevel clock exit failed level="
                                    + coordinates.level() + " scope="
                                    + coordinates.scopeKey() + ": " + e.getMessage());
                } catch (RuntimeException auditFailure) {
                    // Never mask the exit failure with an audit one.
                    log.error("Multilevel clock exit failure audit also "
                            + "failed for {} {}: {}", scopeType, scopeId,
                            auditFailure.getMessage());
                }
            }
            throw e;
        }
    }

    private ClockCoordinates coordinatesOf(ScopeBinding binding,
                                           SlaInstanceEntity instance) {
        if (binding != null && binding.clockLevel() != null) {
            return new ClockCoordinates(binding.clockLevel(),
                    binding.clockSubjectId(), binding.clockScopeKey());
        }
        return switch (instance.getScopeType()) {
            case ScopeTypes.CASE -> new ClockCoordinates(MlConstants.LEVEL_CASE,
                    instance.getScopeId(), "case:" + instance.getScopeId());
            case ScopeTypes.BPMN -> new ClockCoordinates(MlConstants.LEVEL_PROCESS,
                    instance.getScopeId(), "process:" + instance.getScopeId());
            case SCOPE_STAGE -> new ClockCoordinates(MlConstants.LEVEL_STAGE,
                    instance.getCaseInstanceId(), instance.getScopeId());
            default -> instance.getProcessInstanceId() != null
                    // BPMN user task = process step.
                    ? new ClockCoordinates(MlConstants.LEVEL_STEP,
                            instance.getProcessInstanceId(),
                            "step:" + instance.getTaskId())
                    // CMMN human task = work task of the case.
                    : new ClockCoordinates(MlConstants.LEVEL_TASK,
                            instance.getCaseInstanceId() != null
                                    ? instance.getCaseInstanceId()
                                    : instance.getTaskId(),
                            "task:" + instance.getTaskId());
        };
    }

    /**
     * Multilevel calendar preset representing the definition
     * calendar, or null when the definition calendar (custom
     * intervals / custom calendar) has no preset: the clock then
     * runs 24_7 with wall-clock minutes so its deadline instant
     * still matches the classic completion due.
     */
    private String clockPresetOf(SlaDefinition definition) {
        return switch (definition.effectiveCalendarType()) {
            case CalendarTypes.ALWAYS -> CalendarTypes.ALWAYS;
            case CalendarTypes.WORKING_WEEK -> definition.workingWeekIntervals() == null
                    || definition.workingWeekIntervals().isEmpty()
                    ? (CalendarTypes.PRESETS.contains(definition.businessCalendarValue())
                            ? definition.businessCalendarValue() : null)
                    : null;
            default -> null;
        };
    }

    private long clockMinutes(Instant from, Instant due, boolean business,
                              WorkingSchedule schedule, HolidayCalendar holidays,
                              ZoneId zone) {
        long seconds = business
                ? calendarEngine.workingSecondsBetween(from, due, zone, schedule,
                        holidays)
                : Duration.between(from, due).getSeconds();
        return (seconds + 59) / 60;
    }

    /**
     * Clock recipient: the static assignee of the first escalation
     * assignment step (the reassign target at the deadline), else
     * the initial assignee (notified at the goal).
     */
    private String clockRecipientOf(SlaDefinition definition, ScopeBinding binding) {
        for (SlaDefinition.EscalationStep step : definition.safeEscalation()) {
            if (!ActionTypes.ASSIGNMENT.equals(step.action())
                    || step.actionConfig() == null) {
                continue;
            }
            JsonNode payload = step.actionConfig()
                    .get(ActionTypes.PAYLOAD_ASSIGNMENT);
            if (payload == null || !payload.isArray()) {
                continue;
            }
            for (JsonNode entry : payload) {
                JsonNode type = entry.get("type");
                JsonNode selection = entry.get("selection");
                JsonNode value = entry.get("value");
                if (type != null && "assignee".equals(type.asString())
                        && (selection == null
                                || ActionTypes.SELECTION_STATIC.equals(selection.asString()))
                        && value != null && !value.asString().isBlank()) {
                    return value.asString();
                }
            }
        }
        return binding.initialAssignee();
    }

    private void audit(SlaInstanceEntity instance, String eventType, String actor, String detail) {
        auditWriter.record(new SlaAuditEntity(instance.getTenantId(), instance.getId(),
                eventType, actor, detail));
    }
}
