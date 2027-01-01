package com.example.spike.report.http;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.report.application.ReportDefinitionService;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.web.api.HeaderAccessService;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP wiring for the draft/published lifecycle and per-report
 * ACL of designer reports, on the same /api/report-templates
 * prefix as rendering. RBAC route gate: every path under
 * /definitions/ needs report:report:update (designer surface,
 * including reads of versions/ACL); on top of that the service
 * enforces designer groups for draft/publish and admin-only ACL
 * replacement. version/status/contentHash in responses are
 * server-stamped; client-sent values are ignored by the service.
 * Every mutation is audited (ACL replacement grants data
 * exfiltration, so it must leave a row).
 */
@RestController
@RequestMapping("/api/report-templates/definitions")
public class ReportDefinitionController {

    private final ReportDefinitionService service;
    private final HeaderAccessService access;
    private final AuditTrail audit;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ReportDefinitionController(
            ReportDefinitionService service,
            HeaderAccessService access, AuditTrail audit) {
        this.service = service;
        this.access = access;
        this.audit = audit;
    }

    @PutMapping("/{key}/draft")
    public ResponseEntity<Map<String, Object>> saveDraft(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        Map<String, Object> definition = definition(rawBody);
        if (!key.equals(definition.get("key"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Khoá báo cáo trên đường dẫn không khớp định nghĩa");
        }
        var stored = call(() -> service.saveDraft(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), definition));
        audit(identity, "report.draft.save", key, stored);
        Map<String, Object> payload = storedPayload(stored);
        // S12 findings on the authored definition: migration
        // inside saveDraft may re-stamp an engine, and that
        // override must reach the designer, not vanish.
        payload.put("warnings", warningPayload(
                service.warnings(definition)));
        return ok(payload);
    }

    @PostMapping("/{key}/publish")
    public ResponseEntity<Map<String, Object>> publish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        var identity = identity(user, tenant, groups);
        var stored = call(() -> service.publish(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), key));
        audit(identity, "report.publish", key, stored);
        Map<String, Object> payload = storedPayload(stored);
        payload.put("warnings", warningPayload(
                service.warnings(stored.definition())));
        return ok(payload);
    }

    @GetMapping("/{key}/versions")
    public ResponseEntity<Map<String, Object>> versions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        var identity = identity(user, tenant, groups);
        var versions = call(() -> service.versions(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), key));
        return ok(Map.of("reportKey", key, "versions",
                versions.stream().map(v -> Map.<String, Object>of(
                        "reportKey", key,
                        "version", v.version(),
                        "status", v.status(),
                        // L59: designer seeds its draft precondition
                        // from the draft hash at load time.
                        "contentHash", v.contentHash()))
                        .toList()));
    }

    @GetMapping("/{key}/acl")
    public ResponseEntity<Map<String, Object>> acl(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        var identity = identity(user, tenant, groups);
        var entries = call(() -> service.aclEntries(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), key));
        return ok(aclPayload(key, entries));
    }

    @PutMapping("/{key}/acl")
    public ResponseEntity<Map<String, Object>> replaceAcl(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        List<ReportAclPolicy.Entry> entries = aclEntries(rawBody);
        call(() -> {
            service.replaceAcl(identity.effectiveTenant(),
                    identity.userId(), identity.groups(), key,
                    entries);
            return null;
        });
        audit.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), AuditDefaults.CONFIG,
                "report.acl.replace", identity.userId(), "report",
                key, AuditDefaults.SUCCESS,
                "entries=" + entries.size()));
        return ok(aclPayload(key, entries));
    }

    private void audit(HeaderAccessService.Identity identity,
                       String action, String key,
                       ReportPolicyStore.StoredDefinition stored) {
        audit.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), AuditDefaults.CONFIG,
                action, identity.userId(), "report", key,
                AuditDefaults.SUCCESS,
                "version=" + stored.version() + " status="
                        + stored.status() + " hash="
                        + stored.contentHash()));
    }

    private static List<Map<String, Object>> warningPayload(
            List<com.example.spike.report.api
                    .ReportValidationError> warnings) {
        return warnings.stream().map(warning -> Map.<String,
                Object>of(
                "code", warning.code(),
                "path", warning.path(),
                "message", warning.message())).toList();
    }

    private static Map<String, Object> storedPayload(
            ReportPolicyStore.StoredDefinition stored) {
        Map<String, Object> payload = versionPayload(stored);
        payload.put("definition", stored.definition());
        return payload;
    }

    private static Map<String, Object> versionPayload(
            ReportPolicyStore.StoredDefinition stored) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reportKey", stored.reportKey());
        payload.put("version", stored.version());
        payload.put("status", stored.status());
        payload.put("contentHash", stored.contentHash());
        return payload;
    }

    private static Map<String, Object> aclPayload(
            String key, List<ReportAclPolicy.Entry> entries) {
        return Map.of("reportKey", key, "entries",
                entries.stream().map(entry -> Map.of(
                        "subjectType", entry.subjectType(),
                        "subjectId", entry.subjectId(),
                        "action", entry.action(),
                        "effect", entry.effect())).toList());
    }

    private Map<String, Object> definition(byte[] rawBody) {
        JsonNode body = parseBody(rawBody);
        JsonNode definition = body.path("definition");
        if (!definition.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thiếu định nghĩa báo cáo");
        }
        if (definition.toString().length()
                > ReportRenderController.MAX_DEFINITION_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "Định nghĩa báo cáo vượt giới hạn 256KB");
        }
        return objectMapper.convertValue(definition,
                new TypeReference<Map<String, Object>>() { });
    }

    private List<ReportAclPolicy.Entry> aclEntries(byte[] rawBody) {
        JsonNode body = parseBody(rawBody);
        JsonNode entries = body.path("entries");
        if (!entries.isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thiếu danh sách phân quyền báo cáo");
        }
        List<ReportAclPolicy.Entry> parsed =
                new java.util.ArrayList<>();
        for (JsonNode item : entries) {
            if (!item.isObject()
                    || !item.path("subjectType").isTextual()
                    || !item.path("subjectId").isTextual()
                    || !item.path("action").isTextual()
                    || !item.path("effect").isTextual()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Mục phân quyền báo cáo không hợp lệ");
            }
            parsed.add(new ReportAclPolicy.Entry(
                    item.path("subjectType").asText(),
                    item.path("subjectId").asText(),
                    item.path("action").asText(),
                    item.path("effect").asText()));
        }
        return parsed;
    }

    private JsonNode parseBody(byte[] rawBody) {
        if (rawBody == null || rawBody.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thiếu nội dung yêu cầu");
        }
        if (rawBody.length
                > ReportRenderController.MAX_BODY_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "Nội dung yêu cầu vượt giới hạn 2MB");
        }
        try {
            return objectMapper.readTree(rawBody);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Nội dung yêu cầu không phải JSON hợp lệ");
        }
    }

    private HeaderAccessService.Identity identity(
            String user, String tenant, String groups) {
        var identity = access.identity(user, tenant, groups);
        if (identity.userId() == null
                || identity.userId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Cần đăng nhập để thiết kế báo cáo");
        }
        return identity;
    }

    private static ResponseEntity<Map<String, Object>> ok(
            Map<String, Object> payload) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(payload);
    }

    /** Service refusals: denied 403, missing draft 404, else 422. */
    private static <T> T call(
            java.util.function.Supplier<T> work) {
        try {
            return work.get();
        } catch (ReportDefinitionService.DefinitionRefused refused) {
            HttpStatus status = refused.badRequest()
                    ? HttpStatus.BAD_REQUEST
                    : refused.conflict()
                    ? HttpStatus.CONFLICT
                    : refused.denied()
                    ? HttpStatus.FORBIDDEN
                    : refused.getMessage() != null
                            && refused.getMessage().contains(
                                    "Không tìm thấy")
                            ? HttpStatus.NOT_FOUND
                            : HttpStatus.UNPROCESSABLE_ENTITY;
            throw new ResponseStatusException(status,
                    refused.getMessage());
        }
    }
}
