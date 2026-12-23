package com.example.spike.hub.api;

import java.util.Map;

import com.example.spike.history.api.DomainEventTrend;
import com.example.spike.history.api.Housekeeping;
import com.example.spike.history.api.HistoryConstants;
import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hub housekeeping + domain-event trend, fine-grained Hub gate
 * [docs]: read = hub:instance:housekeeping:read, config =
 * :update, preview/run/stop = :execute (operator passes all,
 * reader reads only; no empty-identity bypass):
 * <ul>
 *   <li>GET /api/hub/housekeeping -&gt; {config, quickwitRetention,
 *       lastRun, eligible:{processInstances, caseInstances,
 *       auditRows, documentRows, commentRows, indexRows,
 *       decisionRows}}</li>
 *   <li>GET/PUT /api/hub/housekeeping/config {retentionDays,
 *       scheduleEnabled} (default retention 365 [docs])</li>
 *   <li>POST /api/hub/housekeeping/preview {retentionDays?,
 *       scopeType?, definitionKey?} -&gt; wizard preview {cutoff,
 *       counts, sample, truncated}, deletes nothing [docs]</li>
 *   <li>POST /api/hub/housekeeping/run {dryRun, retentionDays?,
 *       scopeType?, definitionKey?, batchSize?, name?} -&gt; run
 *       row; dry-run counts synchronously without deleting, a real
 *       run starts off-thread and returns RUNNING [docs]</li>
 *   <li>POST /api/hub/housekeeping/runs/{id}/stop -&gt; stop an
 *       in-progress run, partial counts kept [docs]</li>
 *   <li>GET /api/hub/housekeeping/runs?start=&amp;size=&amp;status=
 *       &amp;scopeType= and /runs/{id} -&gt; monitor</li>
 *   <li>GET /api/hub/domain-events/trend?days=&amp;category=&amp;
 *       action= -&gt; {source:postgres, series:[{date, category,
 *       action, count}], byDay, byCategory, byAction, total}</li>
 * </ul>
 */
@RestController
public class HubHousekeepingController {

    private final Housekeeping housekeeping;
    private final DomainEventTrend trend;
    private final HubAccessControl access;

    public HubHousekeepingController(Housekeeping housekeeping,
                                     DomainEventTrend trend,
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
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_READ);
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
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_READ);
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
        var identity = access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_UPDATE);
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
        var identity = access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE);
        Map<String, Object> safe = body == null ? Map.of() : body;
        Boolean dryRun = bool(safe.get("dryRun"));
        var filter = filter(safe);
        // Dry-run counts synchronously; a real run goes off-thread
        // so the monitor can show progress and Stop can land.
        if (dryRun == null || dryRun) {
            return housekeeping.run(identity.effectiveTenant(),
                    identity.userId(), true,
                    integer(safe.get("retentionDays")),
                    HistoryConstants.TRIGGER_MANUAL, filter);
        }
        return housekeeping.startRun(identity.effectiveTenant(),
                identity.userId(),
                integer(safe.get("retentionDays")), filter);
    }

    @GetMapping(ApiPaths.HOUSEKEEPING_RUNS)
    public Map<String, Object> runs(
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String scopeType,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_READ);
        return housekeeping.listRuns(identity.effectiveTenant(), start,
                size, status, scopeType);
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
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_READ);
        return housekeeping.runDetail(identity.effectiveTenant(), id);
    }

    @PostMapping(ApiPaths.HOUSEKEEPING_PREVIEW)
    public Map<String, Object> preview(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE);
        Map<String, Object> safe = body == null ? Map.of() : body;
        return housekeeping.preview(identity.effectiveTenant(),
                integer(safe.get("retentionDays")), filter(safe));
    }

    @PostMapping(ApiPaths.HOUSEKEEPING_RUN_STOP)
    public Map<String, Object> stopRun(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE);
        return housekeeping.stopRun(identity.effectiveTenant(), id,
                identity.userId());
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
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_LOG_READ);
        return trend.trend(identity.effectiveTenant(), days, category,
                action);
    }

    private static Housekeeping.RunFilter filter(
            Map<String, Object> body) {
        return new Housekeeping.RunFilter(
                text(body.get("scopeType")),
                text(body.get("definitionKey")),
                integer(body.get("batchSize")),
                text(body.get("name")));
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return text;
        }
        throw com.example.spike.history.api.HistoryException
                .invalid("value must be text");
    }

    /** Present-but-wrong-type is 400, never silently ignored. */
    private static Integer integer(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            double asDouble = number.doubleValue();
            if (asDouble != Math.floor(asDouble)
                    || !Double.isFinite(asDouble)) {
                throw com.example.spike.history.api.HistoryException
                        .invalid("value must be a whole number");
            }
            return number.intValue();
        }
        throw com.example.spike.history.api.HistoryException
                .invalid("value must be a number");
    }

    private static Boolean bool(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        throw com.example.spike.history.api.HistoryException
                .invalid("value must be a boolean");
    }

    // Step 6b B5: the controller moved from history.api to hub.api;
    // these local handlers keep the exact error shape the history
    // handler produced for housekeeping (403/400 {errorCode,message})
    // without widening any package-scoped advice.
    @ExceptionHandler(com.example.spike.history.api.HistoryException.class)
    public ResponseEntity<Map<String, Object>> handleHistory(
            com.example.spike.history.api.HistoryException e) {
        return errorBody(e.getErrorCode(), e.getStatus(),
                e.getMessage());
    }

    @ExceptionHandler(HubException.class)
    public ResponseEntity<Map<String, Object>> handleHub(
            HubException e) {
        return errorBody(e.getErrorCode(), e.getStatus(),
                e.getMessage());
    }

    private ResponseEntity<Map<String, Object>> errorBody(
            String errorCode, int status, String message) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("errorCode", errorCode);
        body.put("message", message);
        return ResponseEntity
                .status(HttpStatus.valueOf(status > 0 ? status : 500))
                .body(body);
    }
}
