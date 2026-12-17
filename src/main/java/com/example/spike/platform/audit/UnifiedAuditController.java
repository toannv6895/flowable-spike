package com.example.spike.platform.audit;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Unified audit query/export for Hub/Identity panels.
 * GET /api/audit?category=&actor=&action=&resourceType=&resourceId=
 *   &outcome=&from=&to=&limit=&offset= -> {items:[...]}
 * GET /api/audit/export?format=csv|json (same filters, cap 10000)
 * Tenant isolation: only the caller's tenant. Permission: admin,
 * access-identity-admin or access-hub; empty dev/system identity passes
 * (same convention as other modules).
 */
@RestController
@RequestMapping("/api/audit")
public class UnifiedAuditController {

    static final Set<String> PERMISSIONS = Set.of("admin",
            "access-identity-admin", "access-hub");

    private final UnifiedAuditService audit;
    private final FormAccessControl accessControl;

    public UnifiedAuditController(UnifiedAuditService audit,
                                  FormAccessControl accessControl) {
        this.audit = audit;
        this.accessControl = accessControl;
    }

    @GetMapping
    public Map<String, Object> query(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String outcome,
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
        var identity = require(user, tenant, groups);
        int capped = Math.max(1, Math.min(limit, AuditDefaults.MAX_LIMIT));
        List<UnifiedAuditService.AuditView> items = audit.query(
                identity.effectiveTenant(),
                new UnifiedAuditService.Query(category, actor, action,
                        resourceType, resourceId, outcome, parse(from),
                        parse(to), capped, offset));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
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
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        List<UnifiedAuditService.AuditView> items = audit.query(
                identity.effectiveTenant(),
                new UnifiedAuditService.Query(category, actor, action,
                        resourceType, resourceId, outcome, parse(from),
                        parse(to), AuditDefaults.MAX_EXPORT, 0));
        audit.record(identity.effectiveTenant(), AuditDefaults.CONFIG,
                "audit.export", identity.userId(), "audit", null,
                AuditDefaults.SUCCESS,
                "format=" + format + " rows=" + items.size());
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"audit.json\"")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(toJson(items));
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"audit.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(toCsv(items));
    }

    private FormAccessControl.Identity require(String user, String tenant,
                                               String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.isSystem()
                || identity.groups().stream().anyMatch(PERMISSIONS::contains)) {
            return identity;
        }
        throw new AuditForbiddenException(
                "Permission admin/access-identity-admin/access-hub required");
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

    static String toCsv(List<UnifiedAuditService.AuditView> items) {
        StringBuilder csv = new StringBuilder(
                "id,createdAt,tenantId,category,action,actorType,actor,"
                        + "resourceType,resourceId,outcome,detail\n");
        for (var item : items) {
            csv.append(item.id()).append(',')
                    .append(csv(item.createdAt())).append(',')
                    .append(csv(item.tenantId())).append(',')
                    .append(csv(item.category())).append(',')
                    .append(csv(item.action())).append(',')
                    .append(csv(item.actorType())).append(',')
                    .append(csv(item.actor())).append(',')
                    .append(csv(item.resourceType())).append(',')
                    .append(csv(item.resourceId())).append(',')
                    .append(csv(item.outcome())).append(',')
                    .append(csv(item.detail())).append('\n');
        }
        return csv.toString();
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private static String toJson(List<UnifiedAuditService.AuditView> items) {
        StringBuilder json = new StringBuilder("{\"items\":[");
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"id\":").append(item.id())
                    .append(",\"createdAt\":").append(json(item.createdAt()))
                    .append(",\"tenantId\":").append(json(item.tenantId()))
                    .append(",\"category\":").append(json(item.category()))
                    .append(",\"action\":").append(json(item.action()))
                    .append(",\"actorType\":").append(json(item.actorType()))
                    .append(",\"actor\":").append(json(item.actor()))
                    .append(",\"resourceType\":")
                    .append(json(item.resourceType()))
                    .append(",\"resourceId\":").append(json(item.resourceId()))
                    .append(",\"outcome\":").append(json(item.outcome()))
                    .append(",\"detail\":").append(json(item.detail()))
                    .append('}');
        }
        return json.append("]}").toString();
    }

    private static String json(String value) {
        if (value == null) {
            return "null";
        }
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r") + '"';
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
