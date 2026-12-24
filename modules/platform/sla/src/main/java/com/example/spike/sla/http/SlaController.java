package com.example.spike.sla.http;

import com.example.spike.sla.application.SlaInstanceViews;

import com.example.spike.sla.api.ApiPaths;
import com.example.spike.sla.api.ImportRequest;
import com.example.spike.sla.api.PreviewRequest;
import com.example.spike.sla.api.PreviewView;
import com.example.spike.sla.api.SlaDashboardView;
import com.example.spike.sla.api.SlaInstanceView;
import com.example.spike.sla.api.SuspendRequest;

import java.util.List;
import java.util.Map;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.sla.application.HolidayCalendarService;
import com.example.spike.sla.application.SlaAccessControl;
import com.example.spike.sla.application.SlaDashboardService;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.application.SlaPendingSignalOpsService;
import com.example.spike.sla.application.SlaPreviewService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.HolidayCalendar;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.api.ValidationProblem;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * SLA management + runtime API (PRD section 8). Identity headers stand in
 * for OIDC; management endpoints require the access-slas permission.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class SlaController {

    private final SlaDefinitionService definitionService;
    private final HolidayCalendarService holidayCalendarService;
    private final SlaRuntimeService runtimeService;
    private final SlaAccessControl accessControl;
    private final SlaAuditRepository auditRepository;
    private final SlaDashboardService dashboardService;
    private final SlaPreviewService previewService;
    private final SlaPendingSignalOpsService pendingSignalOps;

    public SlaController(SlaDefinitionService definitionService,
                         HolidayCalendarService holidayCalendarService,
                         SlaRuntimeService runtimeService,
                         SlaAccessControl accessControl,
                         SlaAuditRepository auditRepository,
                         SlaDashboardService dashboardService,
                         SlaPreviewService previewService,
                         SlaPendingSignalOpsService pendingSignalOps) {
        this.definitionService = definitionService;
        this.holidayCalendarService = holidayCalendarService;
        this.runtimeService = runtimeService;
        this.accessControl = accessControl;
        this.auditRepository = auditRepository;
        this.dashboardService = dashboardService;
        this.previewService = previewService;
        this.pendingSignalOps = pendingSignalOps;
    }

    /**
     * Operator requeue of a FAILED pending signal (F-QA-5): same
     * access-slas permission and tenant scoping as the other
     * management endpoints. 404 for an id outside the caller's
     * tenant, 409 when the signal is not FAILED.
     */
    /**
     * FAILED pending signals of the caller's tenant (F-QA-5 UI):
     * same access-slas permission and tenant scoping as requeue.
     */
    @GetMapping(ApiPaths.PENDING_SIGNALS)
    public List<SlaPendingSignalOpsService.FailedView>
            listFailedPendingSignals(
            @RequestParam(required = false, defaultValue = "50")
            int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return pendingSignalOps.listFailed(
                identity.effectiveTenant(), limit);
    }

    @PostMapping(ApiPaths.PENDING_SIGNAL_REQUEUE)
    public SlaPendingSignalOpsService.RequeueView requeuePendingSignal(
            @PathVariable Long id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return pendingSignalOps.requeueFailed(identity.effectiveTenant(),
                id, identity.userId());
    }

    @GetMapping(ApiPaths.DASHBOARD)
    public SlaDashboardView dashboard(@RequestParam(required = false) Integer atRiskWithinHours,
                                      @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                      @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                      @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return dashboardService.dashboard(identity.effectiveTenant(), atRiskWithinHours);
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<SlaDefinition> listDefinitions(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return definitionService.list(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public SlaDefinition createDefinition(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return definitionService.deploy(identity.effectiveTenant(), content, identity.userId());
    }

    @GetMapping(ApiPaths.DEFINITION)
    public SlaDefinition getDefinition(@PathVariable String key,
                                       @RequestParam(required = false) Integer version,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return definitionService.getRequired(identity.effectiveTenant(), key, version);
    }

    @PutMapping(ApiPaths.DEFINITION)
    public SlaDefinition updateDefinition(@PathVariable String key,
                                          @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                          @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                          @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                          @RequestBody JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        // PUT is update-only (QA2-16): the key must already exist in
        // the caller's tenant (another tenant's key is 404, never a
        // silent upsert into the wrong tenant), and a body key that
        // disagrees with the path is 422 instead of deploying a
        // different definition than the URL names. Creation is POST.
        definitionService.getRequired(identity.effectiveTenant(), key,
                null);
        JsonNode bodyKey = content == null ? null : content.get("key");
        if (bodyKey != null && !bodyKey.isNull()
                && (!bodyKey.isString()
                        || !key.equals(bodyKey.asString()))) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 422,
                    "Definition key in body does not match path key");
        }
        return definitionService.deploy(identity.effectiveTenant(), content, identity.userId());
    }

    @DeleteMapping(ApiPaths.DEFINITION)
    public ResponseEntity<Void> deleteDefinition(@PathVariable String key,
                                                 @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                 @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        definitionService.delete(identity.effectiveTenant(), key, identity.userId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.DEFINITION_VERSIONS)
    public List<SlaDefinition> definitionVersions(@PathVariable String key,
                                                  @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                  @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                  @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return definitionService.versions(identity.effectiveTenant(), key);
    }

    @PostMapping(ApiPaths.DEFINITION_VALIDATE)
    public Map<String, Object> validateDefinition(@PathVariable String key,
                                                  @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                  @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                  @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                                  @RequestBody(required = false) JsonNode content) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        List<ValidationProblem> problems = definitionService.validate(identity.effectiveTenant(), content);
        return Map.of("validationStatus", problems.isEmpty() ? "valid" : "error",
                "validations", problems);
    }

    /**
     * Due-date preview for the editor: same permission and tenant scoping as
     * validate; the definition in the body is previewed as-is (unsaved), the
     * path key is not required to exist yet.
     */
    @PostMapping(ApiPaths.DEFINITION_PREVIEW)
    public PreviewView previewDefinition(@PathVariable String key,
                                         @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                         @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                         @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                         @RequestBody(required = false) PreviewRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return previewService.preview(identity.effectiveTenant(),
                request == null ? null : request.definition(),
                request == null ? null : request.startAt());
    }

    @GetMapping(ApiPaths.INSTANCES)
    public List<SlaInstanceView> listInstances(@RequestParam(required = false) String scopeId,
                                               @RequestParam(required = false) String state,
                                               @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                               @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        // Same fail-closed contract as audit-instances: an identity without
        // access-slas must not read instance data (W2-GEN-1 / W3-SLA-1).
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return runtimeService.listInstances(identity.effectiveTenant(), scopeId, state).stream()
                .map(SlaInstanceViews::of).toList();
    }

    @PostMapping(ApiPaths.INSTANCE_START_PROGRESS)
    public SlaInstanceView startProgress(@PathVariable Long id,
                                         @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                         @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                         @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        return SlaInstanceViews.of(runtimeService.startProgress(id, identity.effectiveTenant(), user));
    }

    @PostMapping(ApiPaths.INSTANCE_SUSPEND)
    public SlaInstanceView suspend(@PathVariable Long id,
                                   @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                   @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                   @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                   @RequestBody(required = false) SuspendRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        return SlaInstanceViews.of(runtimeService.suspend(id,
                identity.effectiveTenant(), identity.userId(),
                identity.groups(),
                new SlaRuntimeService.SuspendCommand(
                        request == null ? null : request.reason(),
                        request == null ? null : request.reasonCode(),
                        request == null ? null : request.note(),
                        request == null ? null : request.approverId(),
                        request == null ? null
                                : request.plannedBusinessMinutes())));
    }

    @PostMapping(ApiPaths.INSTANCE_RESUME)
    public SlaInstanceView resume(@PathVariable Long id,
                                  @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                  @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                  @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                  @RequestBody(required = false) SuspendRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        return SlaInstanceViews.of(runtimeService.resume(id,
                identity.effectiveTenant(), identity.userId(),
                request == null ? null : request.approverId()));
    }

    @GetMapping(ApiPaths.AUDIT_INSTANCES)
    public List<SlaInstanceView> auditInstances(@RequestParam(required = false) String scopeId,
                                                @RequestParam(required = false) String state,
                                                @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return runtimeService.listInstances(identity.effectiveTenant(), scopeId, state).stream()
                .map(SlaInstanceViews::of).toList();
    }

    @GetMapping(ApiPaths.AUDIT_INSTANCES + "/{id}/events")
    public List<Map<String, Object>> auditEvents(@PathVariable Long id,
                                                 @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                 @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        runtimeService.getRequired(id, identity.effectiveTenant());
        return auditRepository.findBySlaInstanceIdOrderByIdAsc(id).stream()
                .map(e -> Map.<String, Object>of("id", e.getId(), "eventType", e.getEventType(),
                        "actor", e.getActor() == null ? "" : e.getActor(),
                        "detail", e.getDetail() == null ? "" : e.getDetail(),
                        "createdAt", e.getCreatedAt().toString()))
                .toList();
    }

    @GetMapping(ApiPaths.HOLIDAY_CALENDARS)
    public List<HolidayCalendar> listHolidayCalendars(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return holidayCalendarService.list(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.HOLIDAY_CALENDARS)
    public HolidayCalendar createHolidayCalendar(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody HolidayCalendar calendar) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return holidayCalendarService.save(identity.effectiveTenant(), calendar, identity.userId());
    }

    @GetMapping(ApiPaths.HOLIDAY_CALENDAR)
    public HolidayCalendar getHolidayCalendar(@PathVariable String key,
                                              @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                              @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                              @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return holidayCalendarService.getRequired(identity.effectiveTenant(), key);
    }

    @PutMapping(ApiPaths.HOLIDAY_CALENDAR)
    public HolidayCalendar updateHolidayCalendar(@PathVariable String key,
                                                 @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                 @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                                 @RequestBody HolidayCalendar calendar) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return holidayCalendarService.save(identity.effectiveTenant(), calendar, identity.userId());
    }

    @DeleteMapping(ApiPaths.HOLIDAY_CALENDAR)
    public ResponseEntity<Void> deleteHolidayCalendar(@PathVariable String key,
                                                      @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                      @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                      @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        holidayCalendarService.delete(identity.effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.HOLIDAY_CALENDAR_IMPORT)
    public HolidayCalendar importHolidayCalendar(@PathVariable String key,
                                                 @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                 @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                                 @RequestBody ImportRequest request) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return holidayCalendarService.importHolidays(identity.effectiveTenant(), key,
                request.format(), request.content(), identity.userId());
    }
}
