package com.example.spike.sla.operationaltimeout.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import com.example.spike.auditmirror.AuditMirror;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.operationaltimeout.api.OperationalTimeoutViews;
import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;
import com.example.spike.sla.operationaltimeout.events.OperationalTimeoutEvents;
import com.example.spike.sla.operationaltimeout.infrastructure.persistence.OperationalTimeoutEntity;
import com.example.spike.sla.operationaltimeout.infrastructure.persistence.OperationalTimeoutRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Operational timeout state machine for machine/service tasks
 * (phase 3; separate from human SLA clocks).
 *
 * <pre>
 * SCHEDULED --heartbeat(start)--&gt; RUNNING --complete--&gt; COMPLETED
 *    |                               |--fail(retryable, attempts left)--&gt; RETRY_WAIT
 *    |                               |--fail(terminal)--&gt; FAILED
 *    |--scan: start deadline passed--&gt; retry or DEAD_LETTER
 * RUNNING --scan: close/heartbeat deadline passed (hung job / dead
 *    worker)--&gt; retry or DEAD_LETTER
 * RETRY_WAIT --scan: nextRetryAt reached--&gt; SCHEDULED (attempt+1)
 * </pre>
 *
 * Every transition publishes an {@link OperationalTimeoutEvents}
 * application event and a unified-audit row (with its Quickwit
 * outbox entry); heartbeats only move the heartbeat deadline and
 * are not audited. Tenant isolation is fail-closed: another
 * tenant's id is a 404, indistinguishable from unknown. All time
 * inputs are parameters so tests drive a fake clock; controllers
 * pass {@code Instant.now()}.
 *
 * <p>Worker ownership is mandatory (QA2-05/F-08): heartbeat (start
 * and extension), complete and fail all require a {@code workerId};
 * omitting it is 422, a different worker is 409, and fail before
 * start is 409. Deadlines are enforced on the worker verbs
 * themselves, not only by scan: a heartbeat/complete/fail arriving
 * after its deadline performs the timeout transition (retry or
 * dead-letter, event + audit) and is then rejected 409, so a zombie
 * worker can never resurrect or complete a timed-out attempt by
 * racing the scan. The transition commits even though the verb is
 * rejected ({@code noRollbackFor} on the state exception).
 *
 * <p>Concurrency (QA2-06): registration inserts in its own
 * transaction and re-reads on a unique-key race, so parallel
 * re-registration is idempotent instead of 500; scan transitions
 * each due row in its own transaction and skips rows another
 * scanner already moved, so parallel scans are safe and each
 * transition happens exactly once. Scan and list queries are
 * DB-bounded (due rows only / paged, AG-3).
 */
@Service
public class OperationalTimeoutService {

    private static final Logger LOG = LoggerFactory.getLogger(
            OperationalTimeoutService.class);
    private static final Pattern JOB_KEY = Pattern.compile(
            OperationalTimeoutConstants.JOB_KEY_PATTERN);
    /** Actor recorded for scheduler-driven scans (AG-1). */
    public static final String SCHEDULER_ACTOR = "system-scheduler";
    private static final int SCAN_TENANT_CAP = 100;

    private final OperationalTimeoutRepository repository;
    private final ApplicationEventPublisher eventPublisher;
    private final UnifiedAuditService auditService;
    private final TransactionTemplate newTransaction;

    public OperationalTimeoutService(
            OperationalTimeoutRepository repository,
            ApplicationEventPublisher eventPublisher,
            UnifiedAuditService auditService,
            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.eventPublisher = eventPublisher;
        this.auditService = auditService;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional
    public OperationalTimeoutViews.TimeoutView register(
            String tenantId, String actor,
            OperationalTimeoutViews.RegisterRequest request,
            Instant now) {
        Validated config = validate(request);
        var existing = repository.findByTenantIdAndJobKey(tenantId,
                config.jobKey());
        if (existing.isPresent()) {
            return existingView(existing.get(), config);
        }
        OperationalTimeoutEntity row = new OperationalTimeoutEntity();
        row.setTenantId(tenantId);
        row.setJobKey(config.jobKey());
        row.setServiceKey(config.serviceKey());
        row.setOperationKey(config.operationKey());
        row.setScopeType(config.scopeType());
        row.setScopeId(config.scopeId());
        row.setState(OperationalTimeoutConstants.STATE_SCHEDULED);
        row.setAttempt(1);
        row.setMaxAttempts(config.maxAttempts());
        row.setScheduleToStartSeconds(config.scheduleToStartSeconds());
        row.setStartToCloseSeconds(config.startToCloseSeconds());
        row.setHeartbeatTimeoutSeconds(config.heartbeatTimeoutSeconds());
        row.setRetryBackoffSeconds(config.retryBackoffSeconds());
        row.setScheduledAt(now);
        row.setStartDeadline(now.plusSeconds(
                config.scheduleToStartSeconds()));
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        OperationalTimeoutEntity saved;
        try {
            // Own transaction: a parallel registration winning the
            // unique (tenant, jobKey) race rolls back only this
            // insert, then the winner's row is re-read below and the
            // call resolves idempotently instead of 500 (QA2-06).
            saved = newTransaction.execute(status ->
                    repository.saveAndFlush(row));
        } catch (DataIntegrityViolationException race) {
            OperationalTimeoutEntity winner = repository
                    .findByTenantIdAndJobKey(tenantId, config.jobKey())
                    .orElseThrow(() -> race);
            return existingView(winner, config);
        }
        eventPublisher.publishEvent(new OperationalTimeoutEvents
                .Registered(tenantId, saved.getId(), saved.getJobKey(),
                        saved.getServiceKey(), saved.getOperationKey(),
                        saved.getScopeType(), saved.getScopeId(), now));
        audit(tenantId, OperationalTimeoutConstants.AUDIT_REGISTERED,
                saved, actor, AuditDefaults.SUCCESS,
                "attempt=1; scheduleToStartSeconds="
                        + config.scheduleToStartSeconds()
                        + "; startToCloseSeconds="
                        + config.startToCloseSeconds()
                        + "; heartbeatTimeoutSeconds="
                        + config.heartbeatTimeoutSeconds());
        return view(saved);
    }

    /** Idempotent re-registration / conflict rules for a known row. */
    private OperationalTimeoutViews.TimeoutView existingView(
            OperationalTimeoutEntity row, Validated config) {
        if (OperationalTimeoutConstants.isTerminal(row.getState())) {
            throw conflict("jobKey " + config.jobKey()
                    + " already finished (" + row.getState()
                    + "); use a new jobKey for a new job");
        }
        if (!sameConfig(row, config)) {
            throw conflict("jobKey " + config.jobKey()
                    + " is already registered with a different "
                    + "timeout configuration");
        }
        // Reported state = stored state, no duplicate row, no
        // second event.
        return view(row);
    }

    /**
     * Heartbeat: from SCHEDULED it is the start signal (worker
     * picked the job up, close/heartbeat deadlines arm); from
     * RUNNING it only extends the heartbeat deadline. {@code
     * workerId} is required in both cases; a different worker than
     * the one that started is a 409; terminal or retry-wait rows
     * reject heartbeats (409). A heartbeat after the start /
     * heartbeat / close deadline times the attempt out and is
     * rejected 409 (F-08) instead of resurrecting it.
     */
    @Transactional(noRollbackFor = SlaException.class)
    public OperationalTimeoutViews.TimeoutView heartbeat(
            String tenantId, String actor, long id,
            OperationalTimeoutViews.HeartbeatRequest request,
            Instant now) {
        OperationalTimeoutEntity row = required(tenantId, id);
        checkVersion(row, request == null ? null
                : request.expectedVersion());
        String workerId = requiredWorkerId(request == null ? null
                : request.workerId());
        switch (row.getState()) {
            case OperationalTimeoutConstants.STATE_SCHEDULED -> {
                enforceDeadline(tenantId, actor, row, now, "heartbeat");
                row.setState(OperationalTimeoutConstants.STATE_RUNNING);
                row.setStartedAt(now);
                row.setWorkerId(workerId);
                row.setCloseDeadline(now.plusSeconds(
                        row.getStartToCloseSeconds()));
                row.setLastHeartbeatAt(now);
                row.setHeartbeatDeadline(heartbeatDeadline(row, now));
                row.setUpdatedAt(now);
                OperationalTimeoutEntity saved = repository.saveAndFlush(row);
                eventPublisher.publishEvent(new OperationalTimeoutEvents
                        .Started(tenantId, saved.getId(),
                                saved.getJobKey(), workerId,
                                saved.getAttempt(), now));
                audit(tenantId, OperationalTimeoutConstants.AUDIT_STARTED,
                        saved, actor, AuditDefaults.SUCCESS,
                        "attempt=" + saved.getAttempt()
                                + "; workerId=" + workerId);
                return view(saved);
            }
            case OperationalTimeoutConstants.STATE_RUNNING -> {
                checkWorker(row, workerId);
                enforceDeadline(tenantId, actor, row, now, "heartbeat");
                row.setLastHeartbeatAt(now);
                row.setHeartbeatDeadline(heartbeatDeadline(row, now));
                row.setUpdatedAt(now);
                return view(repository.saveAndFlush(row));
            }
            default -> throw stateError(row, "heartbeat");
        }
    }

    @Transactional(noRollbackFor = SlaException.class)
    public OperationalTimeoutViews.TimeoutView complete(
            String tenantId, String actor, long id,
            OperationalTimeoutViews.CompleteRequest request,
            Instant now) {
        OperationalTimeoutEntity row = required(tenantId, id);
        checkVersion(row, request == null ? null
                : request.expectedVersion());
        String workerId = requiredWorkerId(request == null ? null
                : request.workerId());
        if (OperationalTimeoutConstants.STATE_SCHEDULED.equals(
                row.getState())) {
            // Past the start deadline the attempt times out (and
            // this verb is rejected); before it, completing a job
            // that never started is a plain state error.
            enforceDeadline(tenantId, actor, row, now, "complete");
            throw stateError(row, "complete");
        }
        if (!OperationalTimeoutConstants.STATE_RUNNING.equals(
                row.getState())) {
            throw stateError(row, "complete");
        }
        checkWorker(row, workerId);
        enforceDeadline(tenantId, actor, row, now, "complete");
        row.setState(OperationalTimeoutConstants.STATE_COMPLETED);
        row.setCompletedAt(now);
        row.setUpdatedAt(now);
        OperationalTimeoutEntity saved = repository.saveAndFlush(row);
        eventPublisher.publishEvent(new OperationalTimeoutEvents
                .Completed(tenantId, saved.getId(), saved.getJobKey(),
                        saved.getAttempt(), now));
        audit(tenantId, OperationalTimeoutConstants.AUDIT_COMPLETED,
                saved, actor, AuditDefaults.SUCCESS,
                "attempt=" + saved.getAttempt());
        return view(saved);
    }

    @Transactional(noRollbackFor = SlaException.class)
    public OperationalTimeoutViews.TimeoutView fail(
            String tenantId, String actor, long id,
            OperationalTimeoutViews.FailRequest request, Instant now) {
        OperationalTimeoutEntity row = required(tenantId, id);
        checkVersion(row, request == null ? null
                : request.expectedVersion());
        String workerId = requiredWorkerId(request == null ? null
                : request.workerId());
        if (OperationalTimeoutConstants.STATE_SCHEDULED.equals(
                row.getState())) {
            // A job that never started cannot be failed by a worker
            // (QA2-05); past its start deadline it times out instead.
            enforceDeadline(tenantId, actor, row, now, "fail");
            throw stateError(row, "fail");
        }
        if (!OperationalTimeoutConstants.STATE_RUNNING.equals(
                row.getState())) {
            throw stateError(row, "fail");
        }
        checkWorker(row, workerId);
        enforceDeadline(tenantId, actor, row, now, "fail");
        boolean retryable = request != null
                && Boolean.TRUE.equals(request.retryable());
        String error = request == null ? null
                : truncate(request.error(), 2000);
        eventPublisher.publishEvent(new OperationalTimeoutEvents.Failed(
                tenantId, row.getId(), row.getJobKey(), row.getAttempt(),
                retryable, now));
        audit(tenantId, OperationalTimeoutConstants.AUDIT_FAILED, row,
                actor, AuditDefaults.FAILURE,
                "attempt=" + row.getAttempt() + "; retryable="
                        + retryable);
        if (!retryable) {
            row.setState(OperationalTimeoutConstants.STATE_FAILED);
            row.setLastErrorReason(
                    OperationalTimeoutConstants.REASON_WORKER_FAILED);
            row.setLastError(error);
            row.setCompletedAt(now);
            row.setUpdatedAt(now);
            return view(repository.saveAndFlush(row));
        }
        return view(retryOrDeadLetter(tenantId, actor, row,
                OperationalTimeoutConstants.REASON_WORKER_FAILED, error,
                now));
    }

    /**
     * Timeout scan for one tenant: promotes due retries, then
     * detects schedule-to-start (never picked up), start-to-close
     * (hung job) and heartbeat (dead worker) breaches. Each breach
     * retries with exponential backoff while attempts remain, else
     * dead-letters. Idempotent at a fixed {@code now}: a second scan
     * performs no further transitions. Only due rows are loaded
     * (DB-capped, AG-3) and each transitions in its own transaction,
     * so concurrent scans neither 500 nor double-transition
     * (QA2-06); a row another scanner already moved is skipped.
     */
    public OperationalTimeoutViews.ScanResult scan(String tenantId,
                                                   String actor,
                                                   Instant now) {
        List<Long> dueIds = repository.findDueIds(tenantId, now,
                PageRequest.of(0,
                        OperationalTimeoutConstants.SCAN_BATCH_CAP));
        List<OperationalTimeoutViews.ScanTransition> transitions =
                new ArrayList<>();
        int timedOut = 0;
        int promoted = 0;
        int deadLettered = 0;
        for (Long id : dueIds) {
            ScanOutcome outcome;
            try {
                outcome = newTransaction.execute(status ->
                        scanOne(tenantId, actor, id, now));
            } catch (ConcurrencyFailureException
                    | DataIntegrityViolationException race) {
                // Another scanner/worker won this row; its
                // transition is the one that counts.
                LOG.debug("Operational timeout scan skipped raced row "
                        + "{} tenant {}", id, tenantId);
                continue;
            }
            if (outcome == null) {
                continue;
            }
            transitions.add(outcome.transition());
            if (outcome.promoted()) {
                promoted++;
            } else {
                timedOut++;
                if (outcome.deadLettered()) {
                    deadLettered++;
                }
            }
        }
        return new OperationalTimeoutViews.ScanResult(tenantId, now,
                dueIds.size(), timedOut, promoted, deadLettered,
                List.copyOf(transitions));
    }

    /**
     * Auto-scan entry point for the scheduler (AG-1): every tenant
     * with a due row is scanned once. Returns transitions performed.
     */
    public int scanAllTenants(Instant now) {
        List<String> tenants = repository.findTenantsWithDueRows(now,
                PageRequest.of(0, SCAN_TENANT_CAP));
        int transitions = 0;
        for (String tenantId : tenants) {
            transitions += scan(tenantId, SCHEDULER_ACTOR, now)
                    .transitions().size();
        }
        return transitions;
    }

    private record ScanOutcome(
            OperationalTimeoutViews.ScanTransition transition,
            boolean promoted, boolean deadLettered) {
    }

    /** One due row inside its own transaction; null when no longer due. */
    private ScanOutcome scanOne(String tenantId, String actor, long id,
                                Instant now) {
        OperationalTimeoutEntity row = repository
                .findByIdAndTenantId(id, tenantId).orElse(null);
        if (row == null) {
            return null;
        }
        String from = row.getState();
        if (OperationalTimeoutConstants.STATE_RETRY_WAIT.equals(from)
                && row.getNextRetryAt() != null
                && !row.getNextRetryAt().isAfter(now)) {
            row.setAttempt(row.getAttempt() + 1);
            row.setState(OperationalTimeoutConstants.STATE_SCHEDULED);
            row.setScheduledAt(now);
            row.setStartDeadline(now.plusSeconds(
                    row.getScheduleToStartSeconds()));
            row.setStartedAt(null);
            row.setCloseDeadline(null);
            row.setHeartbeatDeadline(null);
            row.setLastHeartbeatAt(null);
            row.setNextRetryAt(null);
            row.setWorkerId(null);
            row.setUpdatedAt(now);
            OperationalTimeoutEntity saved = repository.saveAndFlush(row);
            // Promotion is a transition like any other: event +
            // audit, not a silent state flip (F-09).
            eventPublisher.publishEvent(new OperationalTimeoutEvents
                    .RetryPromoted(tenantId, saved.getId(),
                            saved.getJobKey(), saved.getAttempt(),
                            saved.getStartDeadline(), now));
            audit(tenantId,
                    OperationalTimeoutConstants.AUDIT_RETRY_PROMOTED,
                    saved, actor, AuditDefaults.SUCCESS,
                    "attempt=" + saved.getAttempt()
                            + "; startDeadline="
                            + saved.getStartDeadline());
            return new ScanOutcome(transition(saved, from, null),
                    true, false);
        }
        String reason = timeoutReason(row, now);
        if (reason == null) {
            return null;
        }
        eventPublisher.publishEvent(new OperationalTimeoutEvents
                .TimedOut(tenantId, row.getId(), row.getJobKey(),
                        row.getAttempt(), reason, now));
        audit(tenantId, OperationalTimeoutConstants.AUDIT_TIMED_OUT,
                row, actor, AuditDefaults.FAILURE,
                "attempt=" + row.getAttempt() + "; reason=" + reason);
        OperationalTimeoutEntity after = retryOrDeadLetter(tenantId,
                actor, row, reason, null, now);
        return new ScanOutcome(transition(after, from, reason), false,
                OperationalTimeoutConstants.STATE_DEAD_LETTER.equals(
                        after.getState()));
    }

    @Transactional(readOnly = true)
    public OperationalTimeoutViews.TimeoutView get(String tenantId,
                                                   long id) {
        return view(required(tenantId, id));
    }

    @Transactional(readOnly = true)
    public OperationalTimeoutViews.TimeoutList list(String tenantId,
                                                    String state,
                                                    Integer limit) {
        int capped = limit == null
                ? OperationalTimeoutConstants.DEFAULT_LIST_LIMIT : limit;
        if (capped < 1
                || capped > OperationalTimeoutConstants.MAX_LIST_LIMIT) {
            throw invalid("limit must be 1.."
                    + OperationalTimeoutConstants.MAX_LIST_LIMIT);
        }
        String wanted = blankToNull(state);
        if (wanted != null && !List.of(
                OperationalTimeoutConstants.STATE_SCHEDULED,
                OperationalTimeoutConstants.STATE_RUNNING,
                OperationalTimeoutConstants.STATE_RETRY_WAIT,
                OperationalTimeoutConstants.STATE_COMPLETED,
                OperationalTimeoutConstants.STATE_FAILED,
                OperationalTimeoutConstants.STATE_DEAD_LETTER)
                .contains(wanted)) {
            throw invalid("unknown state " + wanted);
        }
        // DB-paged (AG-3): fetch one extra row to report hasMore
        // without loading the tenant's whole history.
        PageRequest page = PageRequest.of(0, capped + 1);
        List<OperationalTimeoutEntity> rows = wanted == null
                ? repository.findByTenantIdOrderByIdDesc(tenantId, page)
                : repository.findByTenantIdAndStateOrderByIdDesc(
                        tenantId, wanted, page);
        return new OperationalTimeoutViews.TimeoutList(tenantId, wanted,
                capped, rows.size() > capped,
                rows.stream().limit(capped)
                        .map(OperationalTimeoutService::view).toList());
    }

    // --- internals -------------------------------------------------

    private record Validated(String jobKey, String serviceKey,
                             String operationKey, String scopeType,
                             String scopeId,
                             long scheduleToStartSeconds,
                             long startToCloseSeconds,
                             Long heartbeatTimeoutSeconds,
                             int maxAttempts,
                             long retryBackoffSeconds) {
    }

    private Validated validate(
            OperationalTimeoutViews.RegisterRequest request) {
        if (request == null) {
            throw invalid("registration body is required");
        }
        String jobKey = blankToNull(request.jobKey());
        if (jobKey == null || !JOB_KEY.matcher(jobKey).matches()) {
            throw invalid("jobKey is required and must match "
                    + OperationalTimeoutConstants.JOB_KEY_PATTERN);
        }
        long scheduleToStart = requiredPositive(
                request.scheduleToStartSeconds(),
                "scheduleToStartSeconds",
                OperationalTimeoutConstants
                        .MAX_SCHEDULE_TO_START_SECONDS);
        long startToClose = requiredPositive(
                request.startToCloseSeconds(), "startToCloseSeconds",
                OperationalTimeoutConstants.MAX_START_TO_CLOSE_SECONDS);
        Long heartbeat = request.heartbeatTimeoutSeconds();
        if (heartbeat != null) {
            requiredPositive(heartbeat, "heartbeatTimeoutSeconds",
                    OperationalTimeoutConstants.MAX_HEARTBEAT_SECONDS);
            if (heartbeat >= startToClose) {
                throw invalid("heartbeatTimeoutSeconds must be less "
                        + "than startToCloseSeconds, otherwise the "
                        + "heartbeat deadline can never fire first");
            }
        }
        int maxAttempts = request.maxAttempts() == null
                ? 1 : request.maxAttempts();
        if (maxAttempts < 1 || maxAttempts
                > OperationalTimeoutConstants.MAX_ATTEMPTS_LIMIT) {
            throw invalid("maxAttempts must be 1.."
                    + OperationalTimeoutConstants.MAX_ATTEMPTS_LIMIT);
        }
        long backoff = request.retryBackoffSeconds() == null
                ? 30 : request.retryBackoffSeconds();
        if (backoff < 1 || backoff
                > OperationalTimeoutConstants.MAX_BACKOFF_SECONDS) {
            throw invalid("retryBackoffSeconds must be 1.."
                    + OperationalTimeoutConstants.MAX_BACKOFF_SECONDS);
        }
        return new Validated(jobKey,
                bounded(request.serviceKey(), "serviceKey",
                        OperationalTimeoutConstants
                                .MAX_SERVICE_KEY_LENGTH),
                bounded(request.operationKey(), "operationKey",
                        OperationalTimeoutConstants
                                .MAX_OPERATION_KEY_LENGTH),
                bounded(request.scopeType(), "scopeType",
                        OperationalTimeoutConstants
                                .MAX_SCOPE_TYPE_LENGTH),
                bounded(request.scopeId(), "scopeId",
                        OperationalTimeoutConstants
                                .MAX_SCOPE_ID_LENGTH),
                scheduleToStart, startToClose, heartbeat, maxAttempts,
                backoff);
    }

    /** Trimmed value, or 422 when over the column bound (QA2-07). */
    private String bounded(String value, String field, int max) {
        String trimmed = blankToNull(value);
        if (trimmed != null && trimmed.length() > max) {
            throw invalid(field + " must be at most " + max
                    + " characters");
        }
        return trimmed;
    }

    private boolean sameConfig(OperationalTimeoutEntity row,
                               Validated config) {
        return Objects.equals(row.getServiceKey(), config.serviceKey())
                && Objects.equals(row.getOperationKey(),
                        config.operationKey())
                && Objects.equals(row.getScopeType(), config.scopeType())
                && Objects.equals(row.getScopeId(), config.scopeId())
                && row.getScheduleToStartSeconds()
                        == config.scheduleToStartSeconds()
                && row.getStartToCloseSeconds()
                        == config.startToCloseSeconds()
                && Objects.equals(row.getHeartbeatTimeoutSeconds(),
                        config.heartbeatTimeoutSeconds())
                && row.getMaxAttempts() == config.maxAttempts()
                && row.getRetryBackoffSeconds()
                        == config.retryBackoffSeconds();
    }

    private String timeoutReason(OperationalTimeoutEntity row,
                                 Instant now) {
        if (OperationalTimeoutConstants.STATE_SCHEDULED.equals(
                row.getState())
                && row.getStartDeadline() != null
                && row.getStartDeadline().isBefore(now)) {
            return OperationalTimeoutConstants.REASON_SCHEDULE_TO_START;
        }
        if (OperationalTimeoutConstants.STATE_RUNNING.equals(
                row.getState())) {
            // Heartbeat first: it is the more specific diagnosis
            // (dead worker) and its deadline is always earlier.
            if (row.getHeartbeatDeadline() != null
                    && row.getHeartbeatDeadline().isBefore(now)) {
                return OperationalTimeoutConstants.REASON_HEARTBEAT;
            }
            if (row.getCloseDeadline() != null
                    && row.getCloseDeadline().isBefore(now)) {
                return OperationalTimeoutConstants.REASON_START_TO_CLOSE;
            }
        }
        return null;
    }

    /**
     * Deadline gate for worker verbs (F-08): when the attempt is
     * already past its deadline, perform the timeout transition
     * (event + audit + retry/dead-letter, committed via the verb's
     * {@code noRollbackFor}) and reject the verb 409.
     */
    private void enforceDeadline(String tenantId, String actor,
                                 OperationalTimeoutEntity row,
                                 Instant now, String verb) {
        String reason = timeoutReason(row, now);
        if (reason == null) {
            return;
        }
        eventPublisher.publishEvent(new OperationalTimeoutEvents
                .TimedOut(tenantId, row.getId(), row.getJobKey(),
                        row.getAttempt(), reason, now));
        audit(tenantId, OperationalTimeoutConstants.AUDIT_TIMED_OUT,
                row, actor, AuditDefaults.FAILURE,
                "attempt=" + row.getAttempt() + "; reason=" + reason
                        + "; detectedBy=" + verb);
        retryOrDeadLetter(tenantId, actor, row, reason, null, now);
        throw new SlaException(
                OperationalTimeoutConstants.ERR_STATE, 409,
                "Cannot " + verb + ": attempt " + row.getAttempt()
                        + " already timed out (" + reason + ")");
    }

    private OperationalTimeoutEntity retryOrDeadLetter(
            String tenantId, String actor,
            OperationalTimeoutEntity row, String reason, String error,
            Instant now) {
        row.setLastErrorReason(reason);
        if (error != null) {
            row.setLastError(error);
        }
        if (row.getAttempt() < row.getMaxAttempts()) {
            long backoff = backoffSeconds(row.getRetryBackoffSeconds(),
                    row.getAttempt());
            Instant nextRetryAt = now.plusSeconds(backoff);
            row.setState(OperationalTimeoutConstants.STATE_RETRY_WAIT);
            row.setNextRetryAt(nextRetryAt);
            row.setUpdatedAt(now);
            OperationalTimeoutEntity saved = repository.saveAndFlush(row);
            eventPublisher.publishEvent(new OperationalTimeoutEvents
                    .RetryScheduled(tenantId, saved.getId(),
                            saved.getJobKey(), saved.getAttempt() + 1,
                            nextRetryAt, reason, now));
            audit(tenantId,
                    OperationalTimeoutConstants.AUDIT_RETRY_SCHEDULED,
                    saved, actor, AuditDefaults.FAILURE,
                    "attempt=" + saved.getAttempt() + "; reason="
                            + reason + "; nextRetryAt=" + nextRetryAt);
            return saved;
        }
        row.setState(OperationalTimeoutConstants.STATE_DEAD_LETTER);
        row.setCompletedAt(now);
        row.setUpdatedAt(now);
        OperationalTimeoutEntity saved = repository.saveAndFlush(row);
        eventPublisher.publishEvent(new OperationalTimeoutEvents
                .DeadLettered(tenantId, saved.getId(), saved.getJobKey(),
                        saved.getAttempt(), reason, now));
        audit(tenantId, OperationalTimeoutConstants.AUDIT_DEAD_LETTER,
                saved, actor, AuditDefaults.FAILURE,
                "attempts=" + saved.getAttempt() + "; reason=" + reason);
        return saved;
    }

    /** Deterministic exponential backoff, capped; no jitter. */
    static long backoffSeconds(long base, int attempt) {
        long value = base;
        for (int i = 1; i < attempt; i++) {
            value = Math.min(
                    OperationalTimeoutConstants.BACKOFF_CEILING_SECONDS,
                    value * 2);
        }
        return Math.min(
                OperationalTimeoutConstants.BACKOFF_CEILING_SECONDS,
                value);
    }

    private Instant heartbeatDeadline(OperationalTimeoutEntity row,
                                      Instant now) {
        return row.getHeartbeatTimeoutSeconds() == null ? null
                : now.plusSeconds(row.getHeartbeatTimeoutSeconds());
    }

    private OperationalTimeoutEntity required(String tenantId, long id) {
        return repository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new SlaException(
                        OperationalTimeoutConstants.ERR_NOT_FOUND, 404,
                        "Operational timeout not found"));
    }

    private void checkVersion(OperationalTimeoutEntity row,
                              Long expectedVersion) {
        if (expectedVersion != null
                && expectedVersion != row.getVersion()) {
            throw conflict("stale version " + expectedVersion
                    + "; current version is " + row.getVersion());
        }
    }

    /** workerId is mandatory on every worker verb (QA2-05). */
    private String requiredWorkerId(String workerId) {
        String trimmed = blankToNull(workerId);
        if (trimmed == null) {
            throw invalid("workerId is required");
        }
        if (trimmed.length()
                > OperationalTimeoutConstants.MAX_WORKER_ID_LENGTH) {
            throw invalid("workerId must be at most "
                    + OperationalTimeoutConstants.MAX_WORKER_ID_LENGTH
                    + " characters");
        }
        return trimmed;
    }

    private void checkWorker(OperationalTimeoutEntity row,
                             String workerId) {
        if (row.getWorkerId() == null) {
            // Row started before workerId became mandatory: the
            // first identified worker adopts ownership, recorded on
            // the row; omission is still rejected above.
            row.setWorkerId(workerId);
            return;
        }
        if (!workerId.equals(row.getWorkerId())) {
            throw conflict("job is owned by another worker");
        }
    }

    private SlaException stateError(OperationalTimeoutEntity row,
                                    String verb) {
        return new SlaException(
                OperationalTimeoutConstants.ERR_STATE, 409,
                "Cannot " + verb + " a job in state " + row.getState());
    }

    private SlaException conflict(String message) {
        return new SlaException(
                OperationalTimeoutConstants.ERR_CONFLICT, 409, message);
    }

    private SlaException invalid(String message) {
        return new SlaException(
                OperationalTimeoutConstants.ERR_INVALID, 422, message);
    }

    private long requiredPositive(Long value, String field, long max) {
        if (value == null || value < 1 || value > max) {
            throw invalid(field + " is required and must be 1.." + max);
        }
        return value;
    }

    private void audit(String tenantId, String action,
                       OperationalTimeoutEntity row, String actor,
                       String outcome, String detail) {
        try {
            auditService.record(UnifiedAuditService.AuditEvent.user(
                    tenantId, AuditMirror.CATEGORY_SLA, action, actor,
                    OperationalTimeoutConstants.AUDIT_RESOURCE,
                    String.valueOf(row.getId()), outcome,
                    "jobKey=" + row.getJobKey() + "; " + detail));
        } catch (RuntimeException e) {
            LOG.warn("Operational timeout audit failed action={} id={}: {}",
                    action, row.getId(), e.getMessage());
        }
    }

    private OperationalTimeoutViews.ScanTransition transition(
            OperationalTimeoutEntity row, String fromState,
            String reason) {
        return new OperationalTimeoutViews.ScanTransition(row.getId(),
                row.getJobKey(), fromState, row.getState(), reason,
                row.getAttempt(), row.getNextRetryAt());
    }

    static OperationalTimeoutViews.TimeoutView view(
            OperationalTimeoutEntity row) {
        return new OperationalTimeoutViews.TimeoutView(row.getId(),
                row.getTenantId(), row.getJobKey(), row.getServiceKey(),
                row.getOperationKey(), row.getScopeType(),
                row.getScopeId(), row.getState(), row.getAttempt(),
                row.getMaxAttempts(), row.getScheduleToStartSeconds(),
                row.getStartToCloseSeconds(),
                row.getHeartbeatTimeoutSeconds(),
                row.getRetryBackoffSeconds(), row.getScheduledAt(),
                row.getStartedAt(), row.getLastHeartbeatAt(),
                row.getStartDeadline(), row.getCloseDeadline(),
                row.getHeartbeatDeadline(), row.getNextRetryAt(),
                row.getWorkerId(), row.getLastErrorReason(),
                row.getLastError(), row.getCreatedAt(),
                row.getUpdatedAt(), row.getCompletedAt(),
                row.getVersion());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
