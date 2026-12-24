package com.example.spike.sla.multilevel.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.sla.application.SlaAccessControl;
import com.example.spike.sla.multilevel.application.MlClockLifecycleFacade;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.multilevel.application.MlReportService;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.SlaDefaults;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Multilevel SLA REST API (phase 2 + phase 3), additive under
 * {@code /api/sla/multilevel}. Same identity/permission contract as the
 * core SLA API: every verb requires {@code access-slas} (403 without
 * it), the tenant comes from the identity and cross-tenant ids read as
 * 404. Validation is 422, version/state conflicts are 409. There is
 * deliberately no PUT/PATCH/DELETE: clock history is append-only.
 */
@RestController
@RequestMapping(MlConstants.API_BASE)
public class MlController {

    private final SlaAccessControl accessControl;
    private final MlClockService clockService;
    private final MlClockLifecycleFacade clockFacade;
    private final MlReportService reportService;

    public MlController(SlaAccessControl accessControl,
                        MlClockService clockService,
                        MlClockLifecycleFacade clockFacade,
                        MlReportService reportService) {
        this.accessControl = accessControl;
        this.clockService = clockService;
        this.clockFacade = clockFacade;
        this.reportService = reportService;
    }

    private record Caller(String tenantId, String actor,
                          java.util.Set<String> groups) {
    }

    /**
     * Concurrency conflicts are 409, never 500: optimistic-lock
     * failures and unique-constraint races (active run, open pause,
     * notification dedupe) all mean "someone else won; re-read".
     */
    @ExceptionHandler({ObjectOptimisticLockingFailureException.class,
            OptimisticLockException.class,
            DataIntegrityViolationException.class})
    public ResponseEntity<Map<String, Object>> handleConflict(
            RuntimeException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", MlConstants.ERR_CONFLICT);
        body.put("message", "Concurrent modification conflict; re-read and retry");
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Malformed payloads / wrong types are caller errors (422). */
    @ExceptionHandler({HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, Object>> handleUnreadable(
            Exception e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", MlConstants.ERR_INVALID);
        body.put("message", "Request payload is malformed or has wrong types");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(body);
    }

    private Caller caller(String user, String tenant, String groups) {
        if ((user != null && user.length() > MlConstants.MAX_ID_LENGTH)
                || (tenant != null
                        && tenant.length() > MlConstants.MAX_TENANT_LENGTH)) {
            throw new com.example.spike.sla.api.SlaException(
                    MlConstants.ERR_INVALID, 422,
                    "Identity header value too long");
        }
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return new Caller(identity.effectiveTenant(),
                identity.userId() == null
                        ? SlaDefaults.SYSTEM_ACTOR : identity.userId(),
                identity.groups());
    }

    @PostMapping("/clocks")
    public MlViews.ClockView create(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) MlRequests.CreateClock request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.create(caller.tenantId(), caller.actor(), request);
    }

    @GetMapping("/clocks")
    public MlViews.ClockListView list(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestParam(required = false) String subjectId,
            @RequestParam(required = false) Instant at) {
        Caller caller = caller(user, tenant, groups);
        return clockService.listPage(caller.tenantId(), subjectId, at);
    }

    @GetMapping("/clocks/{id}")
    public MlViews.ClockView get(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestParam(required = false) Instant at) {
        Caller caller = caller(user, tenant, groups);
        return clockService.get(caller.tenantId(), id, at);
    }

    @GetMapping("/clocks/{id}/history")
    public List<MlViews.EventView> history(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        Caller caller = caller(user, tenant, groups);
        return clockService.history(caller.tenantId(), id);
    }

    @GetMapping("/clocks/{id}/pauses")
    public List<MlViews.PauseView> pauses(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        Caller caller = caller(user, tenant, groups);
        return clockService.pauses(caller.tenantId(), id);
    }

    @PostMapping("/clocks/{id}/pause")
    public MlViews.ClockView pause(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Pause request) {
        Caller caller = caller(user, tenant, groups);
        return clockFacade.pauseClock(caller.tenantId(), caller.actor(),
                caller.groups(), id, request);
    }

    @PostMapping("/clocks/{id}/resume")
    public MlViews.ClockView resume(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Resume request) {
        Caller caller = caller(user, tenant, groups);
        return clockFacade.resumeClock(caller.tenantId(), caller.actor(),
                id, request);
    }

    /** Exit a level/scope; re-entry afterwards opens a new run. */
    @PostMapping("/clocks/{id}/close")
    public MlViews.ClockView close(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Lifecycle request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.close(caller.tenantId(), caller.actor(), id, request);
    }

    @PostMapping("/clocks/{id}/reopen")
    public MlViews.ClockView reopen(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Lifecycle request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.reopen(caller.tenantId(), caller.actor(), id, request);
    }

    @PostMapping("/clocks/{id}/evaluate")
    public MlViews.EvaluateView evaluate(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Evaluate request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.evaluate(caller.tenantId(), caller.actor(), id, request);
    }

    @GetMapping("/clocks/{id}/overrides")
    public List<MlViews.OverrideView> overrides(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id) {
        Caller caller = caller(user, tenant, groups);
        return clockService.overrides(caller.tenantId(), id);
    }

    @PostMapping("/clocks/{id}/overrides")
    public MlViews.OverrideView requestOverride(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.OverrideRequest request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.requestOverride(caller.tenantId(), caller.actor(), id, request);
    }

    @PostMapping("/overrides/{overrideId}/approve")
    public MlViews.OverrideView approveOverride(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long overrideId,
            @RequestBody(required = false) MlRequests.Decide request) {
        Caller caller = caller(user, tenant, groups);
        return clockFacade.decideOverride(caller.tenantId(), caller.actor(),
                overrideId, true, request);
    }

    @PostMapping("/overrides/{overrideId}/reject")
    public MlViews.OverrideView rejectOverride(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long overrideId,
            @RequestBody(required = false) MlRequests.Decide request) {
        Caller caller = caller(user, tenant, groups);
        return clockFacade.decideOverride(caller.tenantId(), caller.actor(),
                overrideId, false, request);
    }

    @PostMapping("/clocks/{id}/recalc-preview")
    public MlViews.RecalcPreviewView recalcPreview(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.RecalcPreview request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.recalcPreview(caller.tenantId(), id, request);
    }

    @PostMapping("/clocks/{id}/nudge")
    public MlViews.ClockView nudge(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Nudge request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.nudge(caller.tenantId(), caller.actor(), id, request);
    }

    @PostMapping("/clocks/{id}/csat")
    public MlViews.ClockView csat(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @PathVariable Long id,
            @RequestBody(required = false) MlRequests.Csat request) {
        Caller caller = caller(user, tenant, groups);
        return clockService.csat(caller.tenantId(), caller.actor(), id, request);
    }

    @GetMapping("/report")
    public MlViews.ReportView report(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestParam(required = false) String subjectId,
            @RequestParam(required = false) Instant at) {
        Caller caller = caller(user, tenant, groups);
        return reportService.report(caller.tenantId(), subjectId, at);
    }

    @PostMapping("/design-warnings")
    public MlViews.DesignWarningsView designWarnings(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) MlRequests.DesignWarnings request) {
        caller(user, tenant, groups);
        return reportService.designWarnings(request);
    }
}
