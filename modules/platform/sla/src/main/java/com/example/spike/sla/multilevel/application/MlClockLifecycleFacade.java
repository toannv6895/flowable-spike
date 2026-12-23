package com.example.spike.sla.multilevel.application;

import java.time.Instant;
import java.util.List;

import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.api.MlViews;
import com.example.spike.sla.api.MlConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public producer contract for lifecycle owners (Case/Stage/Process/
 * Step/Task) — AG-1 wiring seam. Producers call this facade on
 * enter/exit instead of touching multilevel persistence or the REST
 * payload shape. Wired producers: {@code SlaRuntimeService} creates
 * the clock whenever an SLA definition reference creates a runtime
 * instance (CMMN case/stage/human-task, BPMN process/user-task via
 * the {@code sla/engine} listeners) and closes it when that scope
 * ends; the Work assignment listener consumes the escalation
 * actions these clocks publish.
 *
 * <p>{@link #enter} is idempotent for producer retries: entering a
 * scope that already has an active run returns that run instead of
 * conflicting, and re-entering after an exit opens the next run
 * number. {@link #exit} closes the active run of a scope and is a
 * no-op when none is active; a paused clock is resumed at the exit
 * instant first (the scope ended, so the pause cannot outlive it),
 * which can still fail closed when the pause was propagated from a
 * parent CASE clock or needs a long-pause approver — the caller
 * records that failure instead of the clock silently staying open.
 */
@Service
public class MlClockLifecycleFacade {

    /** Parent levels first: resuming a CASE clock also resumes the
     *  pauses it propagated to STAGE clocks, so they can then close. */
    private static final List<String> EXIT_ALL_ORDER = List.of(
            MlConstants.LEVEL_CASE, MlConstants.LEVEL_PROCESS,
            MlConstants.LEVEL_STAGE, MlConstants.LEVEL_STEP,
            MlConstants.LEVEL_TASK);

    private final MlClockService clockService;
    private final ObjectProvider<MlClockLifecycleFacade> self;

    @Autowired
    public MlClockLifecycleFacade(MlClockService clockService,
                                  ObjectProvider<MlClockLifecycleFacade> self) {
        this.clockService = clockService;
        this.self = self;
    }

    /** Unit-test constructor: no proxy, exits run inline. */
    public MlClockLifecycleFacade(MlClockService clockService) {
        this(clockService, null);
    }

    private MlClockLifecycleFacade self() {
        return self == null ? this : self.getObject();
    }

    /**
     * Retries an exit on optimistic-lock conflict: the clock row is
     * also touched by the escalation scan and pause/resume, and the
     * after-commit executor (prod-blocker 2026-12-23) widened the
     * race window enough to lose a clock closure to a version
     * conflict in regression. Each attempt runs in its own
     * REQUIRES_NEW transaction and re-reads the active run, so a
     * retry after another writer closed it is a no-op.
     */
    private <T> T retryOnOptimisticLock(
            java.util.function.Supplier<T> attempt) {
        OptimisticLockingFailureException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                return attempt.get();
            } catch (OptimisticLockingFailureException e) {
                last = e;
            }
        }
        throw last;
    }

    /** Enter a level/scope (case start, stage enter, task created...). */
    public MlViews.ClockView enter(String tenantId, String actor,
                                   MlRequests.CreateClock request) {
        try {
            return clockService.create(tenantId, actor, request);
        } catch (SlaException e) {
            if (e.getStatus() != 409) {
                throw e;
            }
            String scope = request.scopeKey() == null
                    || request.scopeKey().isBlank()
                    ? request.level() : request.scopeKey();
            return clockService.list(tenantId, request.subjectId(), null)
                    .stream()
                    .filter(c -> c.level().equals(request.level())
                            && c.scopeKey().equals(scope)
                            && MlConstants.ACTIVE_STATES.contains(c.state()))
                    .findFirst()
                    .orElseThrow(() -> e);
        }
    }

    /**
     * Exit a level/scope (stage exit, case close...). No-op if none
     * active. Runs in its own transaction: the engine scope has
     * already ended, so a clock-close failure must be recorded by
     * the caller without rolling back the caller's completion
     * bookkeeping (and vice versa).
     */
    public MlViews.ClockView exit(String tenantId, String actor,
                                  String subjectId, String level,
                                  String scopeKey, String outcome,
                                  Instant occurredAt) {
        return retryOnOptimisticLock(() -> self().exitOnce(tenantId,
                actor, subjectId, level, scopeKey, outcome,
                occurredAt));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public MlViews.ClockView exitOnce(String tenantId, String actor, String subjectId,
                                  String level, String scopeKey, String outcome,
                                  Instant occurredAt) {
        String scope = scopeKey == null || scopeKey.isBlank() ? level : scopeKey;
        return clockService.list(tenantId, subjectId, null).stream()
                .filter(c -> c.level().equals(level)
                        && c.scopeKey().equals(scope)
                        && MlConstants.ACTIVE_STATES.contains(c.state()))
                .findFirst()
                .map(active -> closeActive(tenantId, actor, active, outcome,
                        occurredAt))
                .orElse(null);
    }

    /**
     * Close every still-active clock of a subject (case/process
     * ended: child stage/step/task scopes ended with it). Returns
     * the clocks closed by this call; already-closed clocks are
     * untouched, so a repeated call is a no-op. Own transaction,
     * same reasoning as {@link #exit}.
     */
    public List<MlViews.ClockView> exitAll(String tenantId, String actor,
                                           String subjectId,
                                           String outcome,
                                           Instant occurredAt) {
        return retryOnOptimisticLock(() -> self().exitAllOnce(tenantId,
                actor, subjectId, outcome, occurredAt));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<MlViews.ClockView> exitAllOnce(String tenantId, String actor,
                                           String subjectId, String outcome,
                                           Instant occurredAt) {
        List<MlViews.ClockView> active = clockService
                .list(tenantId, subjectId, null).stream()
                .filter(c -> MlConstants.ACTIVE_STATES.contains(c.state()))
                .sorted((a, b) -> Integer.compare(
                        EXIT_ALL_ORDER.indexOf(a.level()),
                        EXIT_ALL_ORDER.indexOf(b.level())))
                .toList();
        List<MlViews.ClockView> closed = new java.util.ArrayList<>();
        for (MlViews.ClockView clock : active) {
            // Re-read: closing the CASE clock may have resumed a
            // propagated STAGE pause, changing its state.
            MlViews.ClockView current = clockService.get(tenantId, clock.id(),
                    occurredAt);
            if (MlConstants.ACTIVE_STATES.contains(current.state())) {
                closed.add(closeActive(tenantId, actor, current, outcome,
                        occurredAt));
            }
        }
        return closed;
    }

    private MlViews.ClockView closeActive(String tenantId, String actor,
                                          MlViews.ClockView active,
                                          String outcome, Instant occurredAt) {
        if (MlConstants.STATE_PAUSED.equals(active.state())) {
            clockService.resume(tenantId, actor, active.id(),
                    new MlRequests.Resume(occurredAt, null, null,
                            "scope ended while paused"));
        }
        return clockService.close(tenantId, actor, active.id(),
                new MlRequests.Lifecycle(occurredAt, null, outcome,
                        "scope ended"));
    }
}
