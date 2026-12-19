package com.example.spike.history.api;

import java.util.Map;

import com.example.spike.history.application.DomainEventTrendService;
import com.example.spike.history.application.HousekeepingService;
import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hub housekeeping + domain-event trend (batch D), Hub gate
 * (access-hub/admin, no empty-identity bypass):
 * <ul>
 *   <li>GET /api/hub/housekeeping -&gt; {config, quickwitRetention,
 *       lastRun, eligible:{processInstances, caseInstances,
 *       auditRows, documentRows, commentRows, indexRows,
 *       decisionRows}}</li>
 *   <li>GET/PUT /api/hub/housekeeping/config {retentionDays,
 *       scheduleEnabled} (default retention 365 [docs])</li>
 *   <li>POST /api/hub/housekeeping/run {dryRun, retentionDays?}
 *       -&gt; run row {id, status, counts, truncated, ...}; dry-run
 *       counts without deleting</li>
 *   <li>GET /api/hub/housekeeping/runs?start=&amp;size= and
 *       /runs/{id} -&gt; monitor</li>
 *   <li>GET /api/hub/domain-events/trend?days=&amp;category=&amp;
 *       action= -&gt; {source:postgres, series:[{date, category,
 *       action, count}], byDay, byCategory, byAction, total}</li>
 * </ul>
 */
@RestController
public class HubHousekeepingController {

    private final HousekeepingService housekeeping;
    private final DomainEventTrendService trend;
    private final HubAccessControl access;

    public HubHousekeepingController(HousekeepingService housekeeping,
                                     DomainEventTrendService trend,
                                     HubAccessControl access) {
        this.housekeeping = housekeeping;
        this.trend = trend;
        this.access = access;
    }

    @GetMapping(ApiPaths.HOUSEKEEPING)
    public Map<String, Object> status(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        return housekeeping.status(identity.effectiveTenant());
    }

    @GetMapping(ApiPaths.HOUSEKEEPING_CONFIG)
    public Map<String, Object> config(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        return housekeeping.config(identity.effectiveTenant());
    }

    @PutMapping(ApiPaths.HOUSEKEEPING_CONFIG)
    public Map<String, Object> putConfig(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        Map<String, Object> safe = body == null ? Map.of() : body;
        return housekeeping.putConfig(identity.effectiveTenant(),
                integer(safe.get("retentionDays")),
                bool(safe.get("scheduleEnabled")), identity.userId());
    }

    @PostMapping(ApiPaths.HOUSEKEEPING_RUN)
    public Map<String, Object> run(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        Map<String, Object> safe = body == null ? Map.of() : body;
        Boolean dryRun = bool(safe.get("dryRun"));
        return housekeeping.run(identity.effectiveTenant(),
                identity.userId(), dryRun == null || dryRun,
                integer(safe.get("retentionDays")),
                HistoryConstants.TRIGGER_MANUAL);
    }

    @GetMapping(ApiPaths.HOUSEKEEPING_RUNS)
    public Map<String, Object> runs(
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "20") int size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        return housekeeping.listRuns(identity.effectiveTenant(), start,
                size);
    }

    @GetMapping(ApiPaths.HOUSEKEEPING_RUN_DETAIL)
    public Map<String, Object> runDetail(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        return housekeeping.runDetail(identity.effectiveTenant(), id);
    }

    @GetMapping(ApiPaths.DOMAIN_EVENT_TREND)
    public Map<String, Object> trend(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String action,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups);
        return trend.trend(identity.effectiveTenant(), days, category,
                action);
    }

    private static Integer integer(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static Boolean bool(Object value) {
        return value instanceof Boolean bool ? bool : null;
    }
}
