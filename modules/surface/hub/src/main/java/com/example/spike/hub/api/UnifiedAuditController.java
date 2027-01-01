package com.example.spike.hub.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.audit.api.AuditChainAdmin;
import com.example.spike.audit.api.DataLifecycleAdmin;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Unified audit query/export for Hub/Identity panels.
 * GET /api/audit?category=&actor=&action=&resourceType=&resourceId=
 *   &outcome=&module=&screen=&sessionRef=&correlationId=&sensitive=
 *   &seqFrom=&seqTo=&from=&to=&limit=&offset= -> {items:[...]}
 * GET /api/audit/chain/head, GET /api/audit/chain/verify,
 * GET/PUT /api/audit/retention, POST /api/audit/retention/purge
 *   (hash chain + retention, đợt audit thống nhất 2026-12-24)
 * ({@code size} is an alias of {@code limit}, GF-5)
 * GET /api/audit/export?format=csv|json (same filters, cap 10000;
 * a capped export says so via {@code X-Audit-Truncated} /
 * {@code X-Audit-Has-More} headers, JSON {@code truncated}/
 * {@code hasMore} fields, and the audit-export detail — never a
 * silent cut, scout-hub P1-5). Query likewise returns
 * {@code hasMore} (probed with limit+1).
 * Tenant isolation: only the caller's tenant. Permission: admin,
 * access-identity-admin or access-hub; an empty identity is 403 like
 * Hub (no system bypass on audit reads/exports).
 *
 * <p>Legal hold + erasure (L42, FIX-QA 2027-01-01; previously the
 * service had no HTTP surface at all): GET/POST
 * /api/audit/legal-holds, POST /api/audit/legal-holds/{id}/release,
 * GET/POST /api/audit/erasures, POST
 * /api/audit/erasures/{id}/execute. Writes need a write group
 * (admin/access-identity-admin/access-hub; the readonly and
 * audit-read groups that may read the trail get 403), the tenant
 * always comes from the authenticated identity (never the body),
 * and an id from another tenant is 404, indistinguishable from
 * missing.
 */
@RestController
@RequestMapping("/api/audit")
public class UnifiedAuditController {

    static final Set<String> PERMISSIONS = Set.of("admin",
            "access-identity-admin", "access-hub",
            "access-hub-readonly");

    /** Write groups for legal-hold/erasure (no readonly). */
    static final Set<String> WRITE_PERMISSIONS = Set.of("admin",
            "access-identity-admin", "access-hub");

    private final AuditTrail audit;
    private final AuditTrailReader auditReader;
    private final AuditChainAdmin chainAdmin;
    private final HeaderAccessService accessControl;
    private final org.springframework.beans.factory
            .ObjectProvider<DataLifecycleAdmin> lifecycle;

    @org.springframework.beans.factory.annotation.Autowired
    public UnifiedAuditController(AuditTrail audit,
                                   AuditTrailReader auditReader,
                                   AuditChainAdmin chainAdmin,
                                  HeaderAccessService accessControl,
                                  org.springframework.beans.factory
                                          .ObjectProvider<
                                                  DataLifecycleAdmin>
                                          lifecycle) {
        this.audit = audit;
        this.auditReader = auditReader;
        this.chainAdmin = chainAdmin;
        this.accessControl = accessControl;
        this.lifecycle = lifecycle;
    }

    public UnifiedAuditController(AuditTrail audit,
                                   AuditTrailReader auditReader,
                                   AuditChainAdmin chainAdmin,
                                  HeaderAccessService accessControl) {
        this(audit, auditReader, chainAdmin, accessControl, null);
    }

    /** Pre-chain constructor (tests); chain endpoints unavailable. */
    public UnifiedAuditController(AuditTrail audit,
                                   AuditTrailReader auditReader,
                                  HeaderAccessService accessControl) {
        this(audit, auditReader, null, accessControl);
    }

    @GetMapping
    public Map<String, Object> query(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String screen,
            @RequestParam(required = false) String sessionRef,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) Boolean sensitive,
            @RequestParam(required = false) Long seqFrom,
            @RequestParam(required = false) Long seqTo,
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
        var identity = require(user, tenant, groups);
        int effectiveLimit = resolveLimit(limit, size);
        requirePage(effectiveLimit, offset);
        requireRange(parse(from), parse(to));
        int capped = Math.min(effectiveLimit, AuditDefaults.MAX_LIMIT);
        List<AuditTrailReader.AuditView> probed = auditReader.query(
                identity.effectiveTenant(),
                new AuditTrailReader.Query(categoryFilter(category), actor,
                        action, resourceType, resourceId,
                        outcomeFilter(outcome), parse(from),
                        parse(to), capped + 1, offset, q, module,
                        screen, sessionRef, correlationId, sensitive,
                        seqFrom, seqTo));
        boolean hasMore = probed.size() > capped;
        List<AuditTrailReader.AuditView> items = hasMore
                ? probed.subList(0, capped) : probed;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("hasMore", hasMore);
        body.put("limit", capped);
        body.put("offset", offset);
        body.put("categories", AuditDefaults.CATEGORIES.stream().sorted()
                .toList());
        return body;
    }

    @GetMapping("/export")
    public ResponseEntity<String> export(
            @RequestParam(required = false, defaultValue = "csv")
            String format,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String screen,
            @RequestParam(required = false) String sessionRef,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) Boolean sensitive,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        if (!"csv".equalsIgnoreCase(format)
                && !"json".equalsIgnoreCase(format)) {
            throw new AuditBadRequestException(
                    "format must be csv or json");
        }
        requireRange(parse(from), parse(to));
        // Probe one row past the cap so a truncated export is
        // reported as truncated instead of looking complete.
        List<AuditTrailReader.AuditView> probed = auditReader.query(
                identity.effectiveTenant(),
                new AuditTrailReader.Query(categoryFilter(category), actor,
                        action, resourceType, resourceId,
                        outcomeFilter(outcome), parse(from),
                        parse(to), AuditDefaults.MAX_EXPORT + 1, 0, q,
                        module, screen, sessionRef, correlationId,
                        sensitive, null, null));
        boolean truncated = probed.size() > AuditDefaults.MAX_EXPORT;
        List<AuditTrailReader.AuditView> items = truncated
                ? probed.subList(0, AuditDefaults.MAX_EXPORT) : probed;
        audit.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), AuditDefaults.EXPORT,
                "audit.export", identity.userId(), "audit", null,
                AuditDefaults.SUCCESS,
                "format=" + format + " rows=" + items.size()
                        + " limit=" + AuditDefaults.MAX_EXPORT
                        + " truncated=" + truncated
                        + " hasMore=" + truncated)
                .withContext(AuditTrail.Context.of("hub",
                        "hub/audit/export").withSensitive(true)));
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"audit.json\"")
                    .header("X-Audit-Truncated",
                            String.valueOf(truncated))
                    .header("X-Audit-Has-More",
                            String.valueOf(truncated))
                    .header("X-Audit-Export-Limit",
                            String.valueOf(AuditDefaults.MAX_EXPORT))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(toJson(items, truncated));
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"audit.csv\"")
                .header("X-Audit-Truncated", String.valueOf(truncated))
                .header("X-Audit-Has-More", String.valueOf(truncated))
                .header("X-Audit-Export-Limit",
                        String.valueOf(AuditDefaults.MAX_EXPORT))
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(toCsv(items));
    }

    /** Hash-chain head of the caller's tenant. */
    @GetMapping("/chain/head")
    public AuditChainAdmin.Head chainHead(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        return chainAdmin.head(identity.effectiveTenant());
    }

    /** Verify the caller's tenant chain (tamper check). Audited as
     * a sensitive view: verification itself reads the whole trail. */
    @GetMapping("/chain/verify")
    public AuditChainAdmin.VerifyResult chainVerify(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        AuditChainAdmin.VerifyResult result =
                chainAdmin.verify(identity.effectiveTenant());
        audit.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), AuditDefaults.VIEW,
                "audit.chain.verify", identity.userId(), "audit",
                null, result.ok() ? AuditDefaults.SUCCESS
                        : AuditDefaults.FAILURE,
                "checked=" + result.checked() + " ok=" + result.ok()
                        + (result.reason() == null ? ""
                                : " reason=" + result.reason()
                                        + " firstBadSeq="
                                        + result.firstBadSeq()))
                .withContext(AuditTrail.Context.of("hub",
                        "hub/audit/chain").withSensitive(true)));
        return result;
    }

    @GetMapping("/retention")
    public AuditChainAdmin.Retention retention(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        return chainAdmin.retention(identity.effectiveTenant());
    }

    /** Body: {@code {"retentionDays": 365}} (0 = keep forever). */
    @org.springframework.web.bind.annotation.PutMapping("/retention")
    public AuditChainAdmin.Retention updateRetention(
            @org.springframework.web.bind.annotation.RequestBody
            Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        Object days = body == null ? null : body.get("retentionDays");
        if (!(days instanceof Number)) {
            throw new AuditBadRequestException(
                    "retentionDays is required");
        }
        try {
            return chainAdmin.updateRetention(
                    identity.effectiveTenant(),
                    ((Number) days).intValue(), identity.userId());
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
    }

    /** Purge rows past retention (checkpoint-anchored). */
    @org.springframework.web.bind.annotation.PostMapping(
            "/retention/purge")
    public AuditChainAdmin.PurgeResult purgeRetention(
            @RequestParam(required = false, defaultValue = "false")
            boolean dryRun,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        return chainAdmin.purge(identity.effectiveTenant(),
                identity.userId(), dryRun);
    }

    // ---- Legal hold + erasure (L42) ----

    @GetMapping("/legal-holds")
    public List<DataLifecycleAdmin.Hold> legalHolds(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWrite(user, tenant, groups);
        return lifecycle().activeHolds(identity.effectiveTenant());
    }

    /** Body: {@code {"reason": "...", "resourceType": ...,
     * "resourceId": ...}} (resource fields optional). */
    @org.springframework.web.bind.annotation.PostMapping(
            "/legal-holds")
    public DataLifecycleAdmin.Hold placeLegalHold(
            @org.springframework.web.bind.annotation.RequestBody
            Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWrite(user, tenant, groups);
        return lifecycle().placeHold(identity.effectiveTenant(),
                text(body, "resourceType"),
                text(body, "resourceId"),
                text(body, "reason"), identity.userId());
    }

    @org.springframework.web.bind.annotation.PostMapping(
            "/legal-holds/{id}/release")
    public DataLifecycleAdmin.Hold releaseLegalHold(
            @org.springframework.web.bind.annotation.PathVariable
            String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWrite(user, tenant, groups);
        return lifecycle().releaseHold(identity.effectiveTenant(),
                id, identity.userId());
    }

    @GetMapping("/erasures")
    public List<DataLifecycleAdmin.Erasure> erasures(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWrite(user, tenant, groups);
        return lifecycle().erasures(identity.effectiveTenant());
    }

    /** Body: {@code {"subjectId": "...", "reason": "..."}}. */
    @org.springframework.web.bind.annotation.PostMapping(
            "/erasures")
    public DataLifecycleAdmin.Erasure requestErasure(
            @org.springframework.web.bind.annotation.RequestBody
            Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWrite(user, tenant, groups);
        return lifecycle().requestErasure(
                identity.effectiveTenant(),
                text(body, "subjectId"), text(body, "reason"),
                identity.userId());
    }

    /**
     * Execute (or retry after hold release) one erasure request.
     * A request blocked by an active legal hold returns 200 with
     * status BLOCKED_LEGAL_HOLD and nothing anonymised.
     */
    @org.springframework.web.bind.annotation.PostMapping(
            "/erasures/{id}/execute")
    public DataLifecycleAdmin.Erasure executeErasure(
            @org.springframework.web.bind.annotation.PathVariable
            String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWrite(user, tenant, groups);
        return lifecycle().executeErasure(
                identity.effectiveTenant(), id, identity.userId());
    }

    private DataLifecycleAdmin lifecycle() {
        DataLifecycleAdmin admin = lifecycle == null
                ? null : lifecycle.getIfAvailable();
        if (admin == null) {
            throw new AuditBadRequestException(
                    "data lifecycle unavailable");
        }
        return admin;
    }

    /** String body field; a non-string value is 400, never
     * silently coerced or dropped. */
    private static String text(Map<String, Object> body,
                               String field) {
        Object value = body == null ? null : body.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new AuditBadRequestException(
                    field + " must be a string");
        }
        return text;
    }

    /** Write gate for hold/erasure: readonly groups get 403. */
    private HeaderAccessService.Identity requireWrite(
            String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.groups().stream()
                .anyMatch(WRITE_PERMISSIONS::contains)) {
            return identity;
        }
        throw new AuditForbiddenException(
                "Permission admin/access-identity-admin/access-hub"
                        + " required");
    }

    /** Unknown category/outcome filter is 400, not an empty list
     * that looks like "no audit rows" (wave1 adv-6). */
    private static String categoryFilter(String category) {
        try {
            return AuditDefaults.requireCategory(category);
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
    }

    private static String outcomeFilter(String outcome) {
        try {
            return AuditDefaults.requireOutcome(outcome);
        } catch (IllegalArgumentException e) {
            throw new AuditBadRequestException(e.getMessage());
        }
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

    private HeaderAccessService.Identity require(String user, String tenant,
                                               String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        // Fine-grained hub:permission:audit:read [docs] reads and
        // exports the same set it can search (wave1b adv-2): the
        // search/aggregations gate already accepted it, query/export
        // must not 403 behind a visible CSV/JSON button.
        if (identity.groups().stream().anyMatch(PERMISSIONS::contains)
                || HubAccessControl.canRead(identity.groups(),
                        HubAccessControl.PERM_AUDIT_READ)) {
            return identity;
        }
        throw new AuditForbiddenException(
                "Permission admin/access-identity-admin/access-hub required");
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

    static String toCsv(List<AuditTrailReader.AuditView> items) {
        StringBuilder csv = new StringBuilder(
                "id,seq,createdAt,tenantId,category,action,actorType,"
                        + "actor,resourceType,resourceId,outcome,module,"
                        + "screen,sessionRef,ipPrefix,sensitive,"
                        + "correlationId,entryHash,detail\n");
        for (var item : items) {
            csv.append(item.id()).append(',')
                    .append(item.seq() == null ? "" : item.seq())
                    .append(',')
                    .append(csv(item.createdAt())).append(',')
                    .append(csv(item.tenantId())).append(',')
                    .append(csv(item.category())).append(',')
                    .append(csv(item.action())).append(',')
                    .append(csv(item.actorType())).append(',')
                    .append(csv(item.actor())).append(',')
                    .append(csv(item.resourceType())).append(',')
                    .append(csv(item.resourceId())).append(',')
                    .append(csv(item.outcome())).append(',')
                    .append(csv(item.sourceModule())).append(',')
                    .append(csv(item.screen())).append(',')
                    .append(csv(item.sessionRef())).append(',')
                    .append(csv(item.ipPrefix())).append(',')
                    .append(item.sensitive()).append(',')
                    .append(csv(item.correlationId())).append(',')
                    .append(csv(item.entryHash())).append(',')
                    .append(csv(item.detail())).append('\n');
        }
        return csv.toString();
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        // Spreadsheet formula injection: a cell starting with
        // = + - @ (or tab/CR) is neutralised with a leading quote.
        String safe = value;
        String trimmed = safe.stripLeading();
        if (!trimmed.isEmpty()
                && "=+-@\t\r".indexOf(trimmed.charAt(0)) >= 0) {
            safe = "'" + safe;
        }
        return '"' + safe.replace("\"", "\"\"") + '"';
    }

    public static String toJson(List<AuditTrailReader.AuditView> items) {
        return toJson(items, false);
    }

    public static String toJson(List<AuditTrailReader.AuditView> items,
                                boolean truncated) {
        // Real JSON writer: control characters in detail/content are
        // escaped, so the export always parses with a standard parser.
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("rows", items.size());
        body.put("limit", AuditDefaults.MAX_EXPORT);
        body.put("truncated", truncated);
        body.put("hasMore", truncated);
        try {
            return new tools.jackson.databind.ObjectMapper()
                    .writeValueAsString(body);
        } catch (RuntimeException e) {
            throw new IllegalStateException("audit export failed", e);
        }
    }

    @ExceptionHandler(AuditForbiddenException.class)
    public ResponseEntity<Map<String, Object>> forbidden(
            AuditForbiddenException e) {
        return AuditApiErrors.forbidden(e.getMessage());
    }

    @ExceptionHandler(AuditBadRequestException.class)
    public ResponseEntity<Map<String, Object>> invalid(
            AuditBadRequestException e) {
        return AuditApiErrors.invalid(e.getMessage());
    }

    @ExceptionHandler(DataLifecycleAdmin.NotFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(
            DataLifecycleAdmin.NotFoundException e) {
        return ResponseEntity
                .status(org.springframework.http.HttpStatus.NOT_FOUND)
                .body(Map.of("errorCode", "NOT_FOUND",
                        "message", e.getMessage()));
    }

    @ExceptionHandler(DataLifecycleAdmin.ConflictException.class)
    public ResponseEntity<Map<String, Object>> conflict(
            DataLifecycleAdmin.ConflictException e) {
        return ResponseEntity
                .status(org.springframework.http.HttpStatus.CONFLICT)
                .body(Map.of("errorCode", "CONFLICT",
                        "message", e.getMessage()));
    }

    /** Service validation (blank reason/subject) is 400. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> invalidArgument(
            IllegalArgumentException e) {
        return AuditApiErrors.invalid(e.getMessage());
    }

    /** 400 for a malformed audit filter (date bound / format). */
    @org.springframework.web.bind.annotation.ResponseStatus(
            org.springframework.http.HttpStatus.BAD_REQUEST)
    static class AuditBadRequestException extends RuntimeException {
        AuditBadRequestException(String message) {
            super(message);
        }
    }

    /** 403 for audit query without an admin-ish group. */
    @org.springframework.web.bind.annotation.ResponseStatus(
            org.springframework.http.HttpStatus.FORBIDDEN)
    static class AuditForbiddenException extends RuntimeException {
        AuditForbiddenException(String message) {
            super(message);
        }
    }
}
