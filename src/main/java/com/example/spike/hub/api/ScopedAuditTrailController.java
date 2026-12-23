package com.example.spike.hub.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.hub.application.ScopedAuditAccess;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Scoped business audit-trail (Enterprise audit-instance semantics,
 * local equivalent of {@code /work/platform-api/audit-trail}):
 *
 * <pre>
 * GET  /api/work/audit-trail?scopeId=&amp;scopeType=cmmn|bpmn|task|
 *      conversation|user|user-account|&lt;custom&gt;
 *      [&amp;type=&amp;subType=&amp;includePayload=false&amp;page=0
 *       &amp;size=50&amp;sort=creationTime,asc|desc]
 *      -&gt; {items:[{id:"AUD-…",auditId,scopeId,scopeType,subScopeId,
 *          scopeDefinitionId,type,subType,content,creationTime,
 *          creationType:system|user,creatorId,outcome,correlationId,
 *          payload?}], total, page, size}
 *      payload is present only with includePayload=true.
 * GET  /api/work/audit-trail-type-info?scopeId=&amp;scopeType=
 *      -&gt; {scopeId, scopeType, types:[{type, subTypes:[…], count}]}
 * POST /api/work/audit-trail {scopeType, scopeId, subScopeId?,
 *      scopeDefinitionId?, type, subType?, content?, creationType?,
 *      creatorId?, payload?, correlationId?} -&gt; 201 entry
 *      (builder REST for apps writing business/custom-scope audit;
 *      tenant always from the caller identity, a tenantId in the
 *      body is ignored; payload/content are redacted; entries are
 *      immutable — no update/delete endpoint exists)
 * </pre>
 *
 * Identity headers stand in for OIDC like the other Work endpoints:
 * access-forms required (no empty-identity bypass), then the
 * scope-derived permission in {@link ScopedAuditAccess}
 * (case/process.audittrail.view via the security-policy matrix,
 * admin/hub for custom scopes and for POST). Errors:
 * {errorCode, message} with 400 auditTrailInvalid,
 * 403 auditTrailForbidden, 404 auditTrailScopeNotFound.
 */
@RestController
public class ScopedAuditTrailController {

    public static final String ERR_INVALID = "auditTrailInvalid";
    public static final String ERR_FORBIDDEN = "auditTrailForbidden";
    public static final String ERR_NOT_FOUND = "auditTrailScopeNotFound";

    private final AuditTrail audit;
    private final AuditTrailReader auditReader;
    private final ScopedAuditAccess access;
    private final HeaderAccessService accessControl;

    public ScopedAuditTrailController(AuditTrail audit,
                                   AuditTrailReader auditReader,
                                      ScopedAuditAccess access,
                                      HeaderAccessService accessControl) {
        this.audit = audit;
        this.auditReader = auditReader;
        this.access = access;
        this.accessControl = accessControl;
    }

    @GetMapping("/api/work/audit-trail")
    public Map<String, Object> trail(
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String subType,
            @RequestParam(required = false, defaultValue = "false")
            boolean includePayload,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "50") int size,
            @RequestParam(required = false) String sort,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWorkAccess(user, tenant, groups);
        requireScopeParams(scopeType, scopeId);
        access.requireRead(identity, scopeType, scopeId);
        var result = auditReader.scopedTrail(identity.effectiveTenant(),
                scopeType, scopeId, type, subType, includePayload,
                page, size, ascending(sort));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", result.items().stream()
                .map(item -> entry(item, includePayload)).toList());
        body.put("total", result.total());
        body.put("page", result.page());
        body.put("size", result.size());
        return body;
    }

    @GetMapping("/api/work/audit-trail-type-info")
    public Map<String, Object> typeInfo(
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String scopeType,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWorkAccess(user, tenant, groups);
        requireScopeParams(scopeType, scopeId);
        access.requireRead(identity, scopeType, scopeId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scopeId", scopeId.trim());
        body.put("scopeType", scopeType.trim().toLowerCase());
        body.put("types", auditReader.scopedTypeInfo(
                identity.effectiveTenant(), scopeType, scopeId));
        return body;
    }

    @PostMapping("/api/work/audit-trail")
    public ResponseEntity<Map<String, Object>> create(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireWorkAccess(user, tenant, groups);
        access.requireWrite(identity);
        if (body == null) {
            throw new IllegalArgumentException("body is required");
        }
        String creationType = text(body, "creationType");
        // Creator is server-verified: a body creatorId is never
        // trusted (forgery), and a REST caller can never mint an
        // anonymous system entry — system entries are produced
        // internally only. Omitting creationType means the
        // authenticated caller (Enterprise creatorId default).
        String creation = creationType == null ? null
                : creationType.trim().toLowerCase();
        if (AuditDefaults.CREATION_SYSTEM.equals(creation)) {
            throw new IllegalArgumentException(
                    "creationType system is reserved for internal "
                            + "entries; omit it or use user");
        }
        if (creation != null && !creation.isEmpty()
                && !AuditDefaults.CREATION_USER.equals(creation)) {
            // Never silently coerce an unknown provenance to user:
            // audit provenance must be explicit or absent.
            throw new IllegalArgumentException(
                    "creationType must be user");
        }
        String creatorId = identity.userId();
        String scopeType = text(body, "scopeType");
        String scopeId = text(body, "scopeId");
        requireScopeParams(scopeType, scopeId);
        // Engine scope must exist: no orphan entries (404 as GET).
        access.requireExistingEngineScope(identity, scopeType, scopeId);
        Long id = audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(identity.effectiveTenant())
                .scopeType(scopeType)
                .scopeId(scopeId)
                .subScopeId(text(body, "subScopeId"))
                .scopeDefinitionId(text(body, "scopeDefinitionId"))
                .type(text(body, "type"))
                .subType(text(body, "subType"))
                .content(text(body, "content"))
                .creationType(AuditDefaults.CREATION_USER)
                .creatorId(creatorId)
                .payload(payload(body))
                .correlationId(text(body, "correlationId")));
        if (id == null) {
            throw new IllegalStateException("scoped audit write failed");
        }
        var saved = auditReader.scopedById(identity.effectiveTenant(), id, true);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(entry(saved, true));
    }

    /** Entry JSON; payload key only when requested/present. */
    static Map<String, Object> entry(
            AuditTrailReader.ScopedAuditView item,
            boolean includePayload) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", item.id());
        out.put("auditId", item.auditId());
        out.put("scopeId", item.scopeId());
        out.put("scopeType", item.scopeType());
        out.put("subScopeId", item.subScopeId());
        out.put("scopeDefinitionId", item.scopeDefinitionId());
        out.put("type", item.type());
        out.put("subType", item.subType());
        out.put("content", item.content());
        out.put("creationTime", item.creationTime());
        out.put("creationType", item.creationType());
        out.put("creatorId", item.creatorId());
        out.put("outcome", item.outcome());
        out.put("correlationId", item.correlationId());
        if (includePayload) {
            out.put("payload", item.payload());
        }
        return out;
    }

    private HeaderAccessService.Identity requireWorkAccess(String user,
                                                         String tenant,
                                                         String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        boolean workAccess = identity.groups().contains(
                com.example.spike.form.api.FormDefaults
                        .PERMISSION_ACCESS_FORMS);
        if (!workAccess && !access.isAdmin(identity)) {
            throw new ScopedAuditAccess.ScopeForbiddenException(
                    com.example.spike.form.api.FormDefaults
                            .FORBIDDEN_MESSAGE);
        }
        return identity;
    }

    private static void requireScopeParams(String scopeType,
                                           String scopeId) {
        if (scopeType == null || scopeType.isBlank()) {
            throw new IllegalArgumentException("scopeType is required");
        }
        if (scopeId == null || scopeId.isBlank()) {
            throw new IllegalArgumentException("scopeId is required");
        }
    }

    /** sort=creationTime,asc|desc (bare asc|desc also accepted). */
    static boolean ascending(String sort) {
        if (sort == null || sort.isBlank()) {
            return true;
        }
        String value = sort.trim().toLowerCase();
        if (value.equals("asc") || value.equals("creationtime,asc")) {
            return true;
        }
        if (value.equals("desc") || value.equals("creationtime,desc")) {
            return false;
        }
        throw new IllegalArgumentException(
                "sort must be creationTime,asc or creationTime,desc");
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String s)) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> payload(Map<String, Object> body) {
        Object value = body.get("payload");
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map)) {
            throw new IllegalArgumentException(
                    "payload must be a JSON object");
        }
        return (Map<String, Object>) value;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> invalid(
            IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, ERR_INVALID, e.getMessage());
    }

    @ExceptionHandler(ScopedAuditAccess.ScopeForbiddenException.class)
    public ResponseEntity<Map<String, Object>> forbidden(
            ScopedAuditAccess.ScopeForbiddenException e) {
        return error(HttpStatus.FORBIDDEN, ERR_FORBIDDEN, e.getMessage());
    }

    @ExceptionHandler(ScopedAuditAccess.ScopeNotFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(
            ScopedAuditAccess.ScopeNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, ERR_NOT_FOUND, e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(
            HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
