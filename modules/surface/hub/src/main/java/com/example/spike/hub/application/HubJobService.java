package com.example.spike.hub.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
import org.flowable.cmmn.api.CmmnManagementService;
import org.flowable.common.engine.api.FlowableOptimisticLockingException;
import org.flowable.engine.ManagementService;
import org.flowable.job.api.JobNotFoundException;
import org.flowable.job.api.HistoryJob;
import org.flowable.job.api.Job;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub jobs/incidents: executable, timer, suspended, dead-letter and
 * history jobs across BPMN + CMMN, deduplicated by job id (both
 * engines can see the shared job tables; the owning engine is derived
 * from the job scope type so actions run on the right management
 * service). The async executor is off by default
 * ({@code sla.timer.mode=poller}), so moving a dead-letter job back to
 * executable does not run it by itself: {@code retry} accepts
 * {@code executeNow} and {@code execute} runs a job immediately.
 *
 * <p>There is no separate incident producer in this codebase, so the
 * incident view is the dead-letter + exception-bearing job list; that
 * limitation is recorded in docs/hub-status.md instead of faking rows.
 */
@Service
public class HubJobService {

    private final HubSupport support;
    private final ManagementService managementService;
    private final CmmnManagementService cmmnManagementService;

    public HubJobService(HubSupport support,
                         ManagementService managementService,
                         CmmnManagementService cmmnManagementService) {
        this.support = support;
        this.managementService = managementService;
        this.cmmnManagementService = cmmnManagementService;
    }

    public record ListRequest(String kind, String engine, String query,
                              boolean onlyException, int page, int perPage) {
    }

    public record ActionRequest(String action, Integer retries,
                                Boolean executeNow, String dueDate,
                                String reason) {
    }

    private record FoundJob(String kind, String engine, Job job,
                            HistoryJob historyJob) {
    }

    public Map<String, Object> list(HeaderAccessService.Identity identity,
                                    ListRequest request) {
        String tenant = support.tenant(identity);
        String kind = requireKind(request.kind());
        String engine = blank(request.engine());
        if (engine != null && !HubConstants.ENGINES.contains(engine)) {
            throw HubException.invalid("Unknown engine: " + engine);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        var scanned = findAll(tenant, kind);
        for (FoundJob found : scanned.items()) {
            Map<String, Object> row = row(found);
            if (engine != null && !engine.equals(row.get("engine"))) {
                continue;
            }
            if (request.onlyException()
                    && row.get("exceptionMessage") == null) {
                continue;
            }
            if (!support.matchesQuery(request.query(),
                    str(row.get("elementName")), str(row.get("elementId")),
                    str(row.get("handlerType")),
                    str(row.get("exceptionMessage")),
                    str(row.get("processInstanceId")),
                    str(row.get("scopeId")), str(row.get("id")))) {
                continue;
            }
            rows.add(row);
        }
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("dueDate")) == null
                        ? str(row.get("createTime")) : str(row.get("dueDate")),
                Comparator.nullsLast(Comparator.naturalOrder())));
        Map<String, Object> body = support.page(rows, request.page(),
                request.perPage(), scanned.truncated(),
                HubConstants.MERGE_CAP);
        body.put("counts", counts(tenant));
        body.put("executorNote", "async-executor-off-by-default");
        return body;
    }

    public Map<String, Object> detail(HeaderAccessService.Identity identity,
                                      String engine, String kind, String id) {
        String tenant = support.tenant(identity);
        FoundJob found = requireJob(tenant, requireKind(kind), id);
        Map<String, Object> body = new LinkedHashMap<>(row(found));
        body.put("stacktrace", stacktrace(found));
        body.put("lockOwner", lockField(found.job(), "getLockOwner"));
        body.put("lockExpirationTime",
                lockField(found.job(), "getLockExpirationTime"));
        return body;
    }

    public Map<String, Object> action(HeaderAccessService.Identity identity,
                                      String engine, String kind, String id,
                                      ActionRequest request) {
        String tenant = support.tenant(identity);
        String jobKind = requireKind(kind);
        String verb = blank(request.action());
        if (verb == null) {
            throw HubException.invalid("action is required");
        }
        if (!HubConstants.JOB_ACTIONS.contains(verb)) {
            // Rejected before any audit row: a caller-invented verb
            // must not pollute the audit taxonomy as job.<verb>
            // (scout-hub P0-4b, same rule as instance actions). The
            // attempted token is not echoed back either.
            throw HubException.invalid("Unknown job action");
        }
        String detail = "kind=" + jobKind + " engine=" + blank(engine)
                + (request.reason() == null || request.reason().isBlank()
                        ? "" : " reason=" + request.reason().trim());
        return support.audited(identity, "job." + verb,
                HubConstants.RES_JOB, id, detail, () -> {
            FoundJob found = requireJob(tenant, jobKind, id);
            String[] result = apply(found, verb, request);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("id", result[1]);
            body.put("action", verb);
            body.put("kind", result[0]);
            body.put("engine", found.engine());
            return body;
        });
    }

    public record BulkItem(String engine, String kind, String id) {
    }

    static final int MAX_BULK = 100;

    /**
     * Bulk retry/execute/delete over selected jobs [docs Batches
     * pattern]. Each job runs through the single-job audited action;
     * one failure does not stop the rest and is reported per item.
     */
    public Map<String, Object> bulk(HeaderAccessService.Identity identity,
                                    String action, String reason,
                                    List<BulkItem> items) {
        String verb = blank(action);
        if (!HubConstants.ACTION_RETRY.equals(verb)
                && !HubConstants.ACTION_EXECUTE.equals(verb)
                && !HubConstants.ACTION_DELETE.equals(verb)) {
            throw HubException.invalid(
                    "bulk action must be retry, execute or delete");
        }
        if (items == null || items.isEmpty()) {
            throw HubException.invalid("items is required");
        }
        if (items.size() > MAX_BULK) {
            throw HubException.invalid(
                    "bulk is capped at " + MAX_BULK + " jobs");
        }
        List<Map<String, Object>> results = new java.util.ArrayList<>();
        int succeeded = 0;
        for (BulkItem item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("engine", item.engine());
            row.put("kind", item.kind());
            row.put("id", item.id());
            try {
                action(identity, item.engine(), item.kind(), item.id(),
                        new ActionRequest(verb, null,
                                HubConstants.ACTION_RETRY.equals(verb)
                                        ? Boolean.TRUE : null,
                                null, reason));
                row.put("ok", true);
                succeeded++;
            } catch (RuntimeException e) {
                row.put("ok", false);
                // Sanitised like the audit FAILURE detail: raw
                // engine/DB message text never reaches the caller
                // (scout-hub P0-4a).
                row.put("error", HubSupport.failureLabel(e));
                row.put("errorCode", HubSupport.failureCode(e));
            }
            results.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", verb);
        body.put("succeeded", succeeded);
        body.put("failed", results.size() - succeeded);
        body.put("results", results);
        return body;
    }

    /** Per-kind counts from the merge-cap scan; {@code truncated}
     * marks them as lower bounds when any source hit the cap. */
    public Map<String, Object> counts(String tenant) {
        Map<String, Object> counts = new LinkedHashMap<>();
        boolean truncated = false;
        long incidents = 0;
        for (String kind : List.of(HubConstants.JOB_EXECUTABLE,
                HubConstants.JOB_TIMER, HubConstants.JOB_SUSPENDED,
                HubConstants.JOB_DEADLETTER, HubConstants.JOB_HISTORY)) {
            var scanned = findAll(tenant, kind);
            counts.put(kind, scanned.items().size());
            truncated |= scanned.truncated();
            if (HubConstants.JOB_DEADLETTER.equals(kind)) {
                incidents = scanned.items().size();
            }
        }
        counts.put("incidents", incidents);
        counts.put("truncated", truncated);
        counts.put("scanLimit", HubConstants.MERGE_CAP);
        return counts;
    }

    // --- actions -------------------------------------------------------

    /** Returns {resultKind, jobId} — reschedule creates a new job id. */
    private String[] apply(FoundJob found, String verb,
                         ActionRequest request) {
        String id = found.job() != null ? found.job().getId()
                : found.historyJob().getId();
        boolean cmmn = HubConstants.ENGINE_CMMN.equals(found.engine());
        switch (verb) {
            case HubConstants.ACTION_EXECUTE -> {
                if (HubConstants.JOB_HISTORY.equals(found.kind())) {
                    if (cmmn) {
                        cmmnManagementService.executeHistoryJob(id);
                    } else {
                        managementService.executeHistoryJob(id);
                    }
                    return new String[] {"executed", id};
                }
                if (HubConstants.JOB_DEADLETTER.equals(found.kind())
                        || HubConstants.JOB_SUSPENDED.equals(found.kind())
                        || HubConstants.JOB_TIMER.equals(found.kind())) {
                    moveToExecutable(found, retries(request));
                }
                execute(found.engine(), id);
                return new String[] {"executed", id};
            }
            case HubConstants.ACTION_RETRY,
                    HubConstants.ACTION_MOVE -> {
                if (HubConstants.JOB_EXECUTABLE.equals(found.kind())) {
                    throw HubException.conflict(
                            "Job is already executable");
                }
                if (HubConstants.JOB_HISTORY.equals(found.kind())) {
                    throw HubException.invalid(
                            "History jobs can only be executed or deleted");
                }
                moveToExecutable(found, retries(request));
                if (Boolean.TRUE.equals(request.executeNow())) {
                    execute(found.engine(), id);
                    return new String[] {"executed", id};
                }
                return new String[] {HubConstants.JOB_EXECUTABLE, id};
            }
            case HubConstants.ACTION_RESCHEDULE -> {
                if (!HubConstants.JOB_TIMER.equals(found.kind())) {
                    throw HubException.invalid(
                            "Only timer jobs can be rescheduled");
                }
                Instant due = support.parseBound(request.dueDate(), false);
                if (due == null) {
                    throw HubException.invalid("dueDate is required");
                }
                Job rescheduled = cmmn
                        ? cmmnManagementService.rescheduleTimeDateJob(id,
                                Date.from(due))
                        : managementService.rescheduleTimeDateJob(id,
                                due.toString());
                return new String[] {HubConstants.JOB_TIMER,
                        rescheduled == null ? id : rescheduled.getId()};
            }
            case HubConstants.ACTION_RETRIES -> {
                int retries = retries(request);
                if (HubConstants.JOB_TIMER.equals(found.kind())) {
                    if (cmmn) {
                        cmmnManagementService.setTimerJobRetries(id, retries);
                    } else {
                        managementService.setTimerJobRetries(id, retries);
                    }
                } else if (HubConstants.JOB_EXECUTABLE.equals(found.kind())) {
                    if (cmmn) {
                        cmmnManagementService.setJobRetries(id, retries);
                    } else {
                        managementService.setJobRetries(id, retries);
                    }
                } else {
                    throw HubException.invalid(
                            "Retries can only be set on executable/timer jobs");
                }
                return new String[] {found.kind(), id};
            }
            case HubConstants.ACTION_DELETE -> {
                delete(found);
                return new String[] {"deleted", id};
            }
            default -> throw HubException.invalid(
                    "Unknown job action");
        }
    }

    private void moveToExecutable(FoundJob found, int retries) {
        String id = found.job().getId();
        boolean cmmn = HubConstants.ENGINE_CMMN.equals(found.engine());
        switch (found.kind()) {
            case HubConstants.JOB_DEADLETTER -> {
                if (cmmn) {
                    cmmnManagementService
                            .moveDeadLetterJobToExecutableJob(id, retries);
                } else {
                    managementService
                            .moveDeadLetterJobToExecutableJob(id, retries);
                }
            }
            case HubConstants.JOB_TIMER -> {
                if (cmmn) {
                    cmmnManagementService.moveTimerToExecutableJob(id);
                } else {
                    managementService.moveTimerToExecutableJob(id);
                }
            }
            case HubConstants.JOB_SUSPENDED -> {
                if (cmmn) {
                    cmmnManagementService.moveSuspendedJobToExecutableJob(id);
                } else {
                    managementService.moveSuspendedJobToExecutableJob(id);
                }
            }
            default -> {
                // already executable
            }
        }
    }

    private void execute(String engine, String id) {
        try {
            if (HubConstants.ENGINE_CMMN.equals(engine)) {
                cmmnManagementService.executeJob(id);
            } else {
                managementService.executeJob(id);
            }
        } catch (JobNotFoundException
                | FlowableOptimisticLockingException e) {
            // The async executor is always on: between moving a
            // dead-letter/timer job to executable and this manual
            // execute, the executor may run it first. If the job is
            // gone from every queue, the requested effect happened
            // exactly once — report executed, not a 400 for a job
            // that already ran. If it is still queued (e.g. it
            // failed again and was rescheduled), surface a conflict
            // so the operator reloads instead of assuming success.
            if (jobStillQueued(engine, id)) {
                throw HubException.conflict(
                        "Job changed while executing; reload and retry");
            }
        }
    }

    private boolean jobStillQueued(String engine, String id) {
        if (HubConstants.ENGINE_CMMN.equals(engine)) {
            return cmmnManagementService.createJobQuery().jobId(id)
                    .count() > 0
                    || cmmnManagementService.createTimerJobQuery()
                            .jobId(id).count() > 0
                    || cmmnManagementService.createDeadLetterJobQuery()
                            .jobId(id).count() > 0
                    || cmmnManagementService.createSuspendedJobQuery()
                            .jobId(id).count() > 0;
        }
        return managementService.createJobQuery().jobId(id).count() > 0
                || managementService.createTimerJobQuery().jobId(id)
                        .count() > 0
                || managementService.createDeadLetterJobQuery().jobId(id)
                        .count() > 0
                || managementService.createSuspendedJobQuery().jobId(id)
                        .count() > 0;
    }

    private void delete(FoundJob found) {
        String id = found.job() != null ? found.job().getId()
                : found.historyJob().getId();
        boolean cmmn = HubConstants.ENGINE_CMMN.equals(found.engine());
        switch (found.kind()) {
            case HubConstants.JOB_EXECUTABLE -> {
                if (cmmn) cmmnManagementService.deleteJob(id);
                else managementService.deleteJob(id);
            }
            case HubConstants.JOB_TIMER -> {
                if (cmmn) cmmnManagementService.deleteTimerJob(id);
                else managementService.deleteTimerJob(id);
            }
            case HubConstants.JOB_SUSPENDED -> {
                if (cmmn) cmmnManagementService.deleteSuspendedJob(id);
                else managementService.deleteSuspendedJob(id);
            }
            case HubConstants.JOB_DEADLETTER -> {
                if (cmmn) cmmnManagementService.deleteDeadLetterJob(id);
                else managementService.deleteDeadLetterJob(id);
            }
            case HubConstants.JOB_HISTORY -> {
                if (cmmn) cmmnManagementService.deleteHistoryJob(id);
                else managementService.deleteHistoryJob(id);
            }
            default -> throw HubException.invalid(
                    "Unknown job kind: " + found.kind());
        }
    }

    private int retries(ActionRequest request) {
        int retries = request.retries() == null
                ? HubConstants.DEFAULT_JOB_RETRIES : request.retries();
        if (retries < 0 || retries > 100) {
            throw HubException.invalid("retries must be between 0 and 100");
        }
        return retries;
    }

    // --- lookup --------------------------------------------------------

    private FoundJob requireJob(String tenant, String kind, String id) {
        return findAll(tenant, kind).items().stream()
                .filter(found -> id.equals(found.job() != null
                        ? found.job().getId() : found.historyJob().getId()))
                .findFirst()
                .orElseThrow(() -> HubException.notFound("Job"));
    }

    private HubSupport.Capped<FoundJob> findAll(String tenant,
                                                String kind) {
        Map<String, FoundJob> byId = new LinkedHashMap<>();
        boolean truncated = false;
        if (HubConstants.JOB_HISTORY.equals(kind)) {
            var bpmn = historyJobs(tenant, true);
            truncated |= bpmn.truncated();
            for (HistoryJob job : bpmn.items()) {
                byId.put(job.getId(), new FoundJob(kind,
                        engineOf(job.getScopeType()), null, job));
            }
            var cmmn = historyJobs(tenant, false);
            truncated |= cmmn.truncated();
            for (HistoryJob job : cmmn.items()) {
                byId.putIfAbsent(job.getId(), new FoundJob(kind,
                        engineOf(job.getScopeType()), null, job));
            }
            return new HubSupport.Capped<>(
                    new ArrayList<>(byId.values()), truncated);
        }
        var bpmn = jobs(tenant, kind, true);
        truncated |= bpmn.truncated();
        for (Job job : bpmn.items()) {
            byId.put(job.getId(),
                    new FoundJob(kind, engineOf(job), job, null));
        }
        var cmmn = jobs(tenant, kind, false);
        truncated |= cmmn.truncated();
        for (Job job : cmmn.items()) {
            byId.putIfAbsent(job.getId(),
                    new FoundJob(kind, engineOf(job), job, null));
        }
        return new HubSupport.Capped<>(new ArrayList<>(byId.values()),
                truncated);
    }

    private HubSupport.Capped<Job> jobs(String tenant, String kind,
                                        boolean bpmn) {
        List<Job> result;
        if (bpmn) {
            var query = switch (kind) {
                case HubConstants.JOB_TIMER ->
                        managementService.createTimerJobQuery();
                case HubConstants.JOB_SUSPENDED ->
                        managementService.createSuspendedJobQuery();
                case HubConstants.JOB_DEADLETTER ->
                        managementService.createDeadLetterJobQuery();
                default -> managementService.createJobQuery();
            };
            if (support.isDefaultTenant(tenant)) {
                query.jobWithoutTenantId();
            } else {
                query.jobTenantId(tenant);
            }
            result = query.listPage(0, HubConstants.MERGE_CAP + 1);
        } else {
            var query = switch (kind) {
                case HubConstants.JOB_TIMER ->
                        cmmnManagementService.createTimerJobQuery();
                case HubConstants.JOB_SUSPENDED ->
                        cmmnManagementService.createSuspendedJobQuery();
                case HubConstants.JOB_DEADLETTER ->
                        cmmnManagementService.createDeadLetterJobQuery();
                default -> cmmnManagementService.createJobQuery();
            };
            if (support.isDefaultTenant(tenant)) {
                query.jobWithoutTenantId();
            } else {
                query.jobTenantId(tenant);
            }
            result = query.listPage(0, HubConstants.MERGE_CAP + 1);
        }
        // Probe row included in the cap check, then tenant filter:
        // a source beyond the cap is truncated even if the probe
        // row itself is filtered out below.
        var probed = HubSupport.capped(result, HubConstants.MERGE_CAP);
        return new HubSupport.Capped<>(probed.items().stream()
                .filter(job -> support.matchesTenant(tenant,
                        job.getTenantId()))
                .toList(), probed.truncated());
    }

    private HubSupport.Capped<HistoryJob> historyJobs(String tenant,
                                                      boolean bpmn) {
        var query = bpmn ? managementService.createHistoryJobQuery()
                : cmmnManagementService.createHistoryJobQuery();
        if (support.isDefaultTenant(tenant)) {
            query.jobWithoutTenantId();
        } else {
            query.jobTenantId(tenant);
        }
        var probed = HubSupport.capped(
                query.listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
        return new HubSupport.Capped<>(probed.items().stream()
                .filter(job -> support.matchesTenant(tenant,
                        job.getTenantId()))
                .toList(), probed.truncated());
    }

    private String engineOf(Job job) {
        return engineOf(job.getScopeType());
    }

    private String engineOf(String scopeType) {
        return HubConstants.ENGINE_CMMN.equalsIgnoreCase(
                scopeType == null ? "" : scopeType)
                ? HubConstants.ENGINE_CMMN : HubConstants.ENGINE_BPMN;
    }

    private Map<String, Object> row(FoundJob found) {
        if (found.historyJob() != null) {
            HistoryJob job = found.historyJob();
            return support.map(
                    "id", job.getId(), "kind", found.kind(),
                    "engine", found.engine(), "jobType", "history",
                    "handlerType", job.getJobHandlerType(),
                    "elementId", null, "elementName", null,
                    "processInstanceId", null, "scopeId", null,
                    "scopeType", job.getScopeType(), "retries", job.getRetries(),
                    "exceptionMessage", job.getExceptionMessage(),
                    "dueDate", null,
                    "createTime", support.iso(job.getCreateTime()),
                    "tenantId", support.effectiveTenant(job.getTenantId()));
        }
        Job job = found.job();
        return support.map(
                "id", job.getId(), "kind", found.kind(),
                "engine", found.engine(), "jobType", job.getJobType(),
                "handlerType", job.getJobHandlerType(),
                "handlerConfiguration", job.getJobHandlerConfiguration(),
                "category", job.getCategory(),
                "elementId", job.getElementId(),
                "elementName", first(job.getElementName(), job.getElementId(),
                        job.getJobHandlerType()),
                "processInstanceId", job.getProcessInstanceId(),
                "executionId", job.getExecutionId(),
                "processDefinitionId", job.getProcessDefinitionId(),
                "scopeId", job.getScopeId(), "subScopeId", job.getSubScopeId(),
                "scopeType", job.getScopeType(),
                "scopeDefinitionId", job.getScopeDefinitionId(),
                "correlationId", job.getCorrelationId(),
                "exclusive", job.isExclusive(), "retries", job.getRetries(),
                "exceptionMessage", job.getExceptionMessage(),
                "dueDate", support.iso(job.getDuedate()),
                "createTime", support.iso(job.getCreateTime()),
                "tenantId", support.effectiveTenant(job.getTenantId()));
    }

    private String stacktrace(FoundJob found) {
        if (found.job() == null) {
            return null;
        }
        String id = found.job().getId();
        boolean cmmn = HubConstants.ENGINE_CMMN.equals(found.engine());
        try {
            return switch (found.kind()) {
                case HubConstants.JOB_TIMER -> cmmn
                        ? cmmnManagementService
                                .getTimerJobExceptionStacktrace(id)
                        : managementService.getTimerJobExceptionStacktrace(id);
                case HubConstants.JOB_SUSPENDED -> cmmn
                        ? cmmnManagementService
                                .getSuspendedJobExceptionStacktrace(id)
                        : managementService
                                .getSuspendedJobExceptionStacktrace(id);
                case HubConstants.JOB_DEADLETTER -> cmmn
                        ? cmmnManagementService
                                .getDeadLetterJobExceptionStacktrace(id)
                        : managementService
                                .getDeadLetterJobExceptionStacktrace(id);
                default -> cmmn
                        ? cmmnManagementService.getJobExceptionStacktrace(id)
                        : managementService.getJobExceptionStacktrace(id);
            };
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Lock fields are not on the public Job API in Flowable 8. */
    private Object lockField(Job job, String getter) {
        if (job == null) {
            return null;
        }
        try {
            Object value = job.getClass().getMethod(getter).invoke(job);
            return value instanceof Date date ? support.iso(date) : value;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private String requireKind(String kind) {
        String value = blank(kind);
        if (value == null) {
            return HubConstants.JOB_DEADLETTER;
        }
        // Accept the Enterprise-ish spellings too.
        value = switch (value) {
            case "dead-letter", "dead_letter" -> HubConstants.JOB_DEADLETTER;
            case "executable", "async" -> HubConstants.JOB_EXECUTABLE;
            default -> value;
        };
        if (!HubConstants.JOB_KINDS.contains(value)) {
            throw HubException.invalid("Unknown job kind: " + kind);
        }
        return value;
    }

    private String blank(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase();
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    @SuppressWarnings("unused")
    private Instant unused(Instant instant) {
        return instant;
    }
}
