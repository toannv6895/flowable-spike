package com.example.spike.hub.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditSearch;
import com.example.spike.audit.api.AuditIndexAdmin;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Quickwit-backed audit reads + Hub index operations.
 *
 * <pre>
 * GET  /api/audit/search        ?category=&amp;action=&amp;actor=
 *      &amp;resourceType=&amp;resourceId=&amp;outcome=&amp;scopeType=
 *      &amp;scopeId=&amp;auditType=&amp;subType=&amp;q=&amp;from=
 *      &amp;to=&amp;limit=&amp;offset=  -&gt; {items, source, degraded, hasMore}
 *      ({@code size} is an alias of {@code limit}, GF-5)
 * GET  /api/audit/aggregations  (same filters) -&gt; {source, degraded,
 *      byDay, byAction, byOutcome}
 * GET  /api/audit/stats         (same filters) -&gt; exact PostgreSQL KPI
 * GET  /api/hub/audit-index     -&gt; index/outbox status
 * POST /api/hub/audit-index/rebuild -&gt; {tenantId, scanned, queued}
 * </pre>
 *
 * Tenant always comes from the caller identity, never a parameter.
 * Search/aggregations/stats use the UnifiedAuditController gate
 * (admin/access-identity-admin/access-hub, no system bypass); the Hub
 * endpoints use HubAccessControl (access-hub/admin, no system
 * bypass). Errors use the shared {errorCode, message} contract
 * (AuditApiErrors), same as /api/hub/**.
 */
@RestController
public class AuditQuickwitController {

    /** Same gate as UnifiedAuditController (its set is package-private). */
    static final Set<String> AUDIT_READ_PERMISSIONS = Set.of("admin",
            "access-identity-admin", "access-hub",
            "access-hub-readonly");

    private final AuditSearch searchService;
    private final AuditIndexAdmin indexAdmin;
    private final AuditTrail audit;
    private final HeaderAccessService accessControl;
    private final HubAccessControl hubAccessControl;

    public AuditQuickwitController(AuditSearch searchService,
                                   AuditIndexAdmin indexAdmin,
                                   AuditTrail audit,
                                   HeaderAccessService accessControl,
                                   HubAccessControl hubAccessControl) {
        this.searchService = searchService;
        this.indexAdmin = indexAdmin;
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
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String screen,
            @RequestParam(required = false) String sessionRef,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) Boolean sensitive,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false, defaultValue = "0") int offset,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAuditReader(user, tenant, groups);
        int effectiveLimit = resolveLimit(limit, size);
        requirePage(effectiveLimit, offset);
        var result = searchService.search(identity.effectiveTenant(),
                filters(category, action, actor, resourceType, resourceId,
                        outcome, scopeType, scopeId, auditType, subType,
                        module, screen, sessionRef, correlationId,
                        sensitive, q, from, to, effectiveLimit,
                        offset));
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
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String screen,
            @RequestParam(required = false) String sessionRef,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) Boolean sensitive,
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
                        module, screen, sessionRef, correlationId,
                        sensitive, q, from, to, 0, 0));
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
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String screen,
            @RequestParam(required = false) String sessionRef,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) Boolean sensitive,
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
                        module, screen, sessionRef, correlationId,
                        sensitive, q, from, to, 0, 0));
    }

    @GetMapping("/api/hub/audit-index")
    public Map<String, Object> indexStatus(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireHub(user, tenant, groups,
                HubAccessControl.PERM_AUDIT_READ);
        return indexAdmin.indexStatus(identity.effectiveTenant());
    }

    @PostMapping("/api/hub/audit-index/rebuild")
    public Map<String, Object> rebuild(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireHubWrite(user, tenant, groups);
        if (!indexAdmin.rebuildAvailable()) {
            // Index switched off: say so instead of reporting a
            // queue nothing will ever drain (wave1b runtime-3).
            throw new AuditIndexUnavailableException(
                    "Audit index is not available");
        }
        var result = indexAdmin.rebuild(identity.effectiveTenant());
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
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false, defaultValue = "0") int offset,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireHub(user, tenant, groups,
                HubAccessControl.PERM_LOG_READ);
        int effectiveLimit = resolveLimit(limit, size);
        if (level != null && !level.isBlank()
                && !java.util.Set.of("TRACE", "DEBUG", "INFO",
                        "WARN", "ERROR")
                        .contains(level.trim().toUpperCase())) {
            throw new AuditBadRequestException(
                    "Unknown log level: " + level.trim());
        }
        requirePage(effectiveLimit, offset);
        requireRange(parse(from), parse(to));
        var result = indexAdmin.appLogSearch(
                new AuditIndexAdmin.AppLogFilters(level, logger, q,
                        identity.effectiveTenant(),
                        correlationId, parse(from), parse(to),
                        effectiveLimit, offset));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", result.items());
        body.put("source", result.source());
        body.put("degraded", result.degraded());
        body.put("hasMore", result.hasMore());
        body.put("capture", result.capture());
        return body;
    }

    private HeaderAccessService.Identity requireAuditReader(String user,
                                                          String tenant,
                                                          String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.groups().stream()
                .anyMatch(AUDIT_READ_PERMISSIONS::contains)
                || HubAccessControl.canRead(identity.groups(),
                        HubAccessControl.PERM_AUDIT_READ)) {
            return identity;
        }
        throw new AuditIndexForbiddenException(
                "Permission admin/access-identity-admin/access-hub"
                        + " required");
    }

    private HeaderAccessService.Identity requireHubWrite(String user,
                                                       String tenant,
                                                       String groups) {
        try {
            return hubAccessControl.requireWrite(user, tenant, groups,
                    HubAccessControl.PERM_INDEX_REBUILD);
        } catch (HubException e) {
            throw new AuditIndexForbiddenException(e.getMessage());
        }
    }

    private HeaderAccessService.Identity requireHub(String user, String tenant,
                                                  String groups,
                                                  String permission) {
        try {
            return hubAccessControl.require(user, tenant, groups,
                    permission);
        } catch (HubException e) {
            throw new AuditIndexForbiddenException(e.getMessage());
        }
    }

    private static AuditSearch.Filters filters(
            String category, String action, String actor,
            String resourceType, String resourceId, String outcome,
            String scopeType, String scopeId, String auditType,
            String subType, String module, String screen,
            String sessionRef, String correlationId, Boolean sensitive,
            String q, String from, String to,
            int limit, int offset) {
        String wantedCategory;
        String wantedOutcome;
        try {
            wantedCategory = AuditDefaults.requireCategory(category);
            wantedOutcome = AuditDefaults.requireOutcome(outcome);
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
        requireRange(parse(from), parse(to));
        return new AuditSearch.Filters(wantedCategory, action,
                actor, resourceType, resourceId, wantedOutcome, q,
                parse(from), parse(to), limit, offset,
                scopeType, scopeId, auditType, subType, module,
                screen, sessionRef, correlationId, sensitive);
    }

    private static void requirePage(int limit, int offset) {
        try {
            AuditDefaults.requirePage(limit, offset);
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
    }

    private static int resolveLimit(Integer limit, Integer size) {
        try {
            return AuditDefaults.resolveLimit(limit, size);
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
    }

    private static void requireRange(Instant from, Instant to) {
        try {
            AuditDefaults.requireRange(from, to);
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
    }

    /** Strict bound: a malformed date is 400, never a widened query. */
    private static Instant parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (RuntimeException e) {
            throw new AuditBadRequestException(
                    "Invalid date bound: " + value);
        }
    }

    // Same {errorCode, message} contract as /api/hub/**.
    @ExceptionHandler(AuditIndexForbiddenException.class)
    public ResponseEntity<Map<String, Object>> forbidden(
            AuditIndexForbiddenException e) {
        return AuditApiErrors.forbidden(e.getMessage());
    }

    @ExceptionHandler(AuditIndexUnavailableException.class)
    public ResponseEntity<Map<String, Object>> unavailable(
            AuditIndexUnavailableException e) {
        return AuditApiErrors.unavailable(e.getMessage());
    }

    @ExceptionHandler(AuditBadRequestException.class)
    public ResponseEntity<Map<String, Object>> invalid(
            AuditBadRequestException e) {
        return AuditApiErrors.invalid(e.getMessage());
    }

    /** 400 for a malformed audit filter. */
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    static class AuditBadRequestException extends RuntimeException {
        AuditBadRequestException(String message) {
            super(message);
        }
    }

    /** 503 when the audit index is switched off. */
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    static class AuditIndexUnavailableException
            extends RuntimeException {
        AuditIndexUnavailableException(String message) {
            super(message);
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
