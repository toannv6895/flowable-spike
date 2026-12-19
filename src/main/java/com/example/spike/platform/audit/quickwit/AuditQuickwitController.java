package com.example.spike.platform.audit.quickwit;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.domain.HubException;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Quickwit-backed audit reads + Hub index operations.
 *
 * <pre>
 * GET  /api/audit/search        ?category=&amp;action=&amp;actor=
 *      &amp;resourceType=&amp;resourceId=&amp;outcome=&amp;scopeType=
 *      &amp;scopeId=&amp;auditType=&amp;subType=&amp;q=&amp;from=
 *      &amp;to=&amp;limit=&amp;offset=  -&gt; {items, source, degraded, hasMore}
 * GET  /api/audit/aggregations  (same filters) -&gt; {source, degraded,
 *      byDay, byAction, byOutcome}
 * GET  /api/audit/stats         (same filters) -&gt; exact PostgreSQL KPI
 * GET  /api/hub/audit-index     -&gt; index/outbox status
 * POST /api/hub/audit-index/rebuild -&gt; {tenantId, scanned, queued}
 * </pre>
 *
 * Tenant always comes from the caller identity, never a parameter.
 * Search/aggregations/stats use the UnifiedAuditController gate
 * (admin/access-identity-admin/access-hub or system); the Hub
 * endpoints use HubAccessControl (access-hub/admin, no system
 * bypass). HubExceptionHandler only covers the hub package, so a
 * HubException here is translated to a plain 403.
 */
@RestController
public class AuditQuickwitController {

    /** Same gate as UnifiedAuditController (its set is package-private). */
    static final Set<String> AUDIT_READ_PERMISSIONS = Set.of("admin",
            "access-identity-admin", "access-hub");

    private final AuditSearchService searchService;
    private final AppLogSearchService appLogSearchService;
    private final AuditIndexStatusService statusService;
    private final AuditIndexRebuildService rebuildService;
    private final UnifiedAuditService audit;
    private final FormAccessControl accessControl;
    private final HubAccessControl hubAccessControl;

    public AuditQuickwitController(AuditSearchService searchService,
                                   AppLogSearchService appLogSearchService,
                                   AuditIndexStatusService statusService,
                                   AuditIndexRebuildService rebuildService,
                                   UnifiedAuditService audit,
                                   FormAccessControl accessControl,
                                   HubAccessControl hubAccessControl) {
        this.searchService = searchService;
        this.appLogSearchService = appLogSearchService;
        this.statusService = statusService;
        this.rebuildService = rebuildService;
        this.audit = audit;
        this.accessControl = accessControl;
        this.hubAccessControl = hubAccessControl;
    }

    @GetMapping("/api/audit/search")
    public Map<String, Object> search(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String auditType,
            @RequestParam(required = false) String subType,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false, defaultValue = "100") int limit,
            @RequestParam(required = false, defaultValue = "0") int offset,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAuditReader(user, tenant, groups);
        var result = searchService.search(identity.effectiveTenant(),
                filters(category, action, actor, resourceType, resourceId,
                        outcome, scopeType, scopeId, auditType, subType,
                        q, from, to, limit, offset));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", result.items());
        body.put("source", result.source());
        body.put("degraded", result.degraded());
        body.put("hasMore", result.hasMore());
        return body;
    }

    @GetMapping("/api/audit/aggregations")
    public Map<String, Object> aggregations(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String auditType,
            @RequestParam(required = false) String subType,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAuditReader(user, tenant, groups);
        var result = searchService.aggregations(
                identity.effectiveTenant(),
                filters(category, action, actor, resourceType, resourceId,
                        outcome, scopeType, scopeId, auditType, subType,
                        q, from, to, 0, 0));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("source", result.source());
        body.put("degraded", result.degraded());
        body.put("byDay", result.byDay());
        body.put("byAction", result.byAction());
        body.put("byOutcome", result.byOutcome());
        return body;
    }

    @GetMapping("/api/audit/stats")
    public Map<String, Object> stats(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String auditType,
            @RequestParam(required = false) String subType,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAuditReader(user, tenant, groups);
        return searchService.statsExact(identity.effectiveTenant(),
                filters(category, action, actor, resourceType, resourceId,
                        outcome, scopeType, scopeId, auditType, subType,
                        q, from, to, 0, 0));
    }

    @GetMapping("/api/hub/audit-index")
    public Map<String, Object> indexStatus(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireHub(user, tenant, groups);
        return statusService.status(identity.effectiveTenant());
    }

    @PostMapping("/api/hub/audit-index/rebuild")
    public Map<String, Object> rebuild(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireHub(user, tenant, groups);
        var result = rebuildService.rebuild(identity.effectiveTenant());
        audit.record(identity.effectiveTenant(), AuditDefaults.HUB,
                "audit-index.rebuild", identity.userId(), "auditIndex",
                null, AuditDefaults.SUCCESS,
                "scanned=" + result.scanned()
                        + " queued=" + result.queued());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", result.tenantId());
        body.put("scanned", result.scanned());
        body.put("queued", result.queued());
        return body;
    }

    /** App-log search: Hub-admin only (operational logs). */
    @GetMapping("/api/hub/app-logs")
    public Map<String, Object> appLogs(
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String logger,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false, defaultValue = "100") int limit,
            @RequestParam(required = false, defaultValue = "0") int offset,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        requireHub(user, tenant, groups);
        var result = appLogSearchService.search(
                new AppLogSearchService.Filters(level, logger, q, tenantId,
                        correlationId, parse(from), parse(to),
                        limit, offset));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", result.items());
        body.put("source", result.source());
        body.put("degraded", result.degraded());
        body.put("hasMore", result.hasMore());
        body.put("capture", result.capture());
        return body;
    }

    private FormAccessControl.Identity requireAuditReader(String user,
                                                          String tenant,
                                                          String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.isSystem()
                || identity.groups().stream()
                        .anyMatch(AUDIT_READ_PERMISSIONS::contains)) {
            return identity;
        }
        throw new AuditIndexForbiddenException(
                "Permission admin/access-identity-admin/access-hub"
                        + " required");
    }

    private FormAccessControl.Identity requireHub(String user, String tenant,
                                                  String groups) {
        try {
            return hubAccessControl.require(user, tenant, groups);
        } catch (HubException e) {
            throw new AuditIndexForbiddenException(e.getMessage());
        }
    }

    private static AuditSearchService.Filters filters(
            String category, String action, String actor,
            String resourceType, String resourceId, String outcome,
            String scopeType, String scopeId, String auditType,
            String subType, String q, String from, String to,
            int limit, int offset) {
        return new AuditSearchService.Filters(category, action, actor,
                resourceType, resourceId, outcome, q,
                parse(from), parse(to), limit, offset,
                scopeType, scopeId, auditType, subType);
    }

    private static Instant parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 403 for audit-index endpoints without the required group. */
    @ResponseStatus(HttpStatus.FORBIDDEN)
    static class AuditIndexForbiddenException extends RuntimeException {
        AuditIndexForbiddenException(String message) {
            super(message);
        }
    }
}
