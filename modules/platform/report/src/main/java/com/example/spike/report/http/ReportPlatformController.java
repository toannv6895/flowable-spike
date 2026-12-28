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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.report.application.ReportSourceService;
import com.example.spike.report.application.ReportSpiRegistry;
import com.example.spike.web.api.HeaderAccessService;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Parity28-d platform endpoints under /api/report-templates:
 * SPI descriptor registry (palette descriptors, admin
 * register/approve/revoke) and Source tab validate/apply.
 * RBAC route gate maps /spi/* and /source/* to
 * report:report:update; registry mutations additionally require
 * admin. Every mutation is audited.
 */
@RestController
@RequestMapping("/api/report-templates")
public class ReportPlatformController {

    private final ReportSpiRegistry registry;
    private final ReportSourceService sourceService =
            new ReportSourceService();
    private final HeaderAccessService access;
    private final AuditTrail audit;
    private final ObjectMapper mapper = new ObjectMapper();

    public ReportPlatformController(ReportSpiRegistry registry,
                                    HeaderAccessService access,
                                    AuditTrail audit) {
        this.registry = registry;
        this.access = access;
        this.audit = audit;
    }

    // ---------------------------------------------------------------
    // SPI registry
    // ---------------------------------------------------------------

    @GetMapping("/spi/descriptors")
    public ResponseEntity<Map<String, Object>> descriptors(
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups) {
        var identity = identity(user, tenant, groups);
        List<Map<String, Object>> descriptors = registry
                .listForTenant(identity.effectiveTenant()).stream()
                .map(this::descriptorPayload).toList();
        return ok(Map.of("descriptors", descriptors));
    }

    @PostMapping("/spi/descriptors")
    public ResponseEntity<Map<String, Object>> register(
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        requireAdmin(identity);
        JsonNode body = parseBody(rawBody);
        ReportSpiRegistry.Descriptor draft;
        try {
            draft = new ReportSpiRegistry.Descriptor(
                    body.path("key").asText(null),
                    ReportSpiRegistry.Kind.valueOf(
                            body.path("kind").asText("ELEMENT")),
                    body.path("version").asInt(0),
                    ReportSpiRegistry.Status.DRAFT,
                    body.path("tenantScope").asText(
                            ReportSpiRegistry.GLOBAL),
                    body.path("binding").asText(null),
                    body.path("label").asText(null),
                    body.path("propertiesSchema").isObject()
                            ? mapper.convertValue(
                                    body.path("propertiesSchema"),
                                    new TypeReference<
                                            Map<String, Object>>() {
                                    })
                            : Map.of(),
                    null, null, identity.userId());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Descriptor SPI không hợp lệ");
        }
        ReportSpiRegistry.Descriptor stored;
        try {
            stored = registry.register(draft, identity.userId());
        } catch (IllegalArgumentException e) {
            audit(identity, "report.spi.register", draft.key(),
                    AuditDefaults.FAILURE, e.getMessage());
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
        audit(identity, "report.spi.register", stored.key(),
                AuditDefaults.SUCCESS,
                "version=" + stored.version() + " status=DRAFT");
        return ok(descriptorPayload(stored));
    }

    @PostMapping("/spi/descriptors/{key}/{version}/{action}")
    public ResponseEntity<Map<String, Object>> transition(
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups,
            @PathVariable String key, @PathVariable int version,
            @PathVariable String action) {
        var identity = identity(user, tenant, groups);
        requireAdmin(identity);
        ReportSpiRegistry.Status next = switch (action) {
            case "approve" -> ReportSpiRegistry.Status.APPROVED;
            case "reject" -> ReportSpiRegistry.Status.REJECTED;
            case "revoke" -> ReportSpiRegistry.Status.REVOKED;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Thao tác SPI không hỗ trợ");
        };
        ReportSpiRegistry.Descriptor updated;
        try {
            updated = registry.transition(key, version, next,
                    identity.userId());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, e.getMessage());
        }
        audit(identity, "report.spi." + action, key,
                AuditDefaults.SUCCESS,
                "version=" + version + " status=" + next);
        return ok(descriptorPayload(updated));
    }

    private Map<String, Object> descriptorPayload(
            ReportSpiRegistry.Descriptor descriptor) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("key", descriptor.key());
        payload.put("kind", descriptor.kind().name());
        payload.put("version", descriptor.version());
        payload.put("status", descriptor.status().name());
        payload.put("tenantScope", descriptor.tenantScope());
        payload.put("binding", descriptor.binding());
        payload.put("label", descriptor.label());
        payload.put("propertiesSchema",
                descriptor.propertiesSchema());
        payload.put("approvedBy", descriptor.approvedBy());
        payload.put("signatureValid",
                registry.signatureValid(descriptor));
        return payload;
    }

    // ---------------------------------------------------------------
    // Source tab
    // ---------------------------------------------------------------

    @PostMapping("/source/validate")
    public ResponseEntity<Map<String, Object>> validateSource(
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups,
            @RequestBody(required = false) byte[] rawBody) {
        identity(user, tenant, groups);
        JsonNode body = parseBody(rawBody);
        var result = sourceService.validateDefinitionSource(
                body.path("text").asText(null));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("valid", result.valid());
        payload.put("errors", result.errors().stream()
                .map(error -> Map.of("code", error.code(),
                        "path", error.path(),
                        "message", error.message(),
                        "line", error.line(),
                        "column", error.column())).toList());
        payload.put("contentHash", result.contentHash());
        return ok(payload);
    }

    @PostMapping("/source/apply")
    public ResponseEntity<Map<String, Object>> applySource(
            @RequestHeader(value = ApiHeaders.USER,
                    required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT,
                    required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS,
                    required = false) String groups,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        JsonNode body = parseBody(rawBody);
        String currentHash = body.path("currentHash").isTextual()
                ? body.path("currentHash").asText() : null;
        boolean confirm = body.path("confirmOverwrite")
                .asBoolean(false);
        ReportSourceService.ApplyResult result;
        try {
            if (body.path("jrxml").isTextual()) {
                requireAdmin(identity);
                result = sourceService.applyJrxmlSource(
                        body.path("jrxml").asText(), currentHash,
                        confirm);
            } else {
                result = sourceService.applyDefinitionSource(
                        body.path("text").asText(null), currentHash,
                        confirm);
            }
        } catch (IllegalStateException overwrite) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    overwrite.getMessage());
        } catch (IllegalArgumentException refused) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    refused.getMessage());
        }
        audit(identity, "report.source.apply",
                String.valueOf(result.definition()
                        .getOrDefault("key", "report")),
                AuditDefaults.SUCCESS,
                "hash=" + result.contentHash());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("definition", result.definition());
        payload.put("contentHash", result.contentHash());
        payload.put("notes", result.notes());
        return ok(payload);
    }

    // ---------------------------------------------------------------

    private HeaderAccessService.Identity identity(
            String user, String tenant, String groups) {
        return access.identity(user, tenant, groups);
    }

    private static void requireAdmin(
            HeaderAccessService.Identity identity) {
        if (identity.groups() == null
                || !identity.groups().contains("admin")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Chỉ quản trị viên mới quản trị SPI/JRXML nguồn");
        }
    }

    private JsonNode parseBody(byte[] rawBody) {
        if (rawBody == null || rawBody.length == 0
                || rawBody.length
                        > ReportRenderController.MAX_BODY_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thân yêu cầu không hợp lệ");
        }
        try {
            return mapper.readTree(rawBody);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thân yêu cầu không phải JSON hợp lệ");
        }
    }

    private void audit(HeaderAccessService.Identity identity,
                       String action, String key, String outcome,
                       String detail) {
        audit.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), AuditDefaults.CONFIG,
                action, identity.userId(), "report",
                key == null ? "report" : key, outcome, detail));
    }

    private static ResponseEntity<Map<String, Object>> ok(
            Map<String, Object> payload) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(payload);
    }
}
