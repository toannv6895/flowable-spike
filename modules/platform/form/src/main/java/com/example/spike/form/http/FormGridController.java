package com.example.spike.form.http;

import java.util.Map;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.GridBatchEditService;
import com.example.spike.form.application.GridExportService;
import com.example.spike.form.application.GridPresenceService;
import com.example.spike.form.application.GridViewService;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.web.api.HeaderAccessService;
import tools.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Grid backend verbs (2026-12-25), all POST under
 * {@code /api/forms/grid/*} with the same identity/tenant/component
 * permission semantics as query-table: access-forms required,
 * componentRef permissionGroups fail-closed, tenant from identity
 * never from the body. Write verbs additionally require an
 * authenticated user (no system/anonymous batch edit). Export,
 * pivot and batch verbs are audited on success and denial.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormGridController {

    private final GridViewService viewService;
    private final GridExportService exportService;
    private final GridBatchEditService batchEditService;
    private final GridPresenceService presenceService;
    private final HeaderAccessService accessControl;
    private final ComponentPermissionService componentPermissions;
    private final AuditTrail auditTrail;

    public FormGridController(GridViewService viewService,
                              GridExportService exportService,
                              GridBatchEditService batchEditService,
                              GridPresenceService presenceService,
                              HeaderAccessService accessControl,
                              ComponentPermissionService componentPermissions,
                              AuditTrail auditTrail) {
        this.viewService = viewService;
        this.exportService = exportService;
        this.batchEditService = batchEditService;
        this.presenceService = presenceService;
        this.accessControl = accessControl;
        this.componentPermissions = componentPermissions;
        this.auditTrail = auditTrail;
    }

    private HeaderAccessService.Identity authorize(String user, String tenant,
                                                   String groups, JsonNode body,
                                                   boolean write) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        if (body != null && body.isObject()) {
            componentPermissions.require(identity.effectiveTenant(),
                    identity.groups(), identity.isSystem(),
                    body.get(FormFields.COMPONENT_REF));
        }
        if (write && (identity.isUnauthenticated()
                || identity.userId() == null || identity.userId().isBlank())) {
            throw new FormException(ErrorCodes.FORBIDDEN, 403,
                    ProblemIds.INVALID_QUERY,
                    "grid write requires an authenticated user");
        }
        return identity;
    }

    @PostMapping(ApiPaths.GRID_HEADER_VALUES)
    public Map<String, Object> headerValues(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        return viewService.headerValues(identity.userId(),
                identity.effectiveTenant(), identity.groups(), body);
    }

    @PostMapping(ApiPaths.GRID_PIVOT)
    public Map<String, Object> pivot(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        try {
            Map<String, Object> result = viewService.pivot(identity.userId(),
                    identity.effectiveTenant(), identity.groups(), body);
            audit(identity, "grid.pivot", body, "success",
                    "rows=" + result.get("rowCount"));
            return result;
        } catch (RuntimeException e) {
            audit(identity, "grid.pivot", body, "denied", e.getMessage());
            throw e;
        }
    }

    @PostMapping(ApiPaths.GRID_TREE_CHILDREN)
    public Map<String, Object> treeChildren(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        return viewService.treeChildren(identity.userId(),
                identity.effectiveTenant(), identity.groups(), body);
    }

    @PostMapping(ApiPaths.GRID_EXPORT)
    public ResponseEntity<byte[]> export(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        try {
            GridExportService.ExportResult result = exportService.export(
                    identity.userId(), identity.effectiveTenant(),
                    identity.groups(), body);
            audit(identity, "grid.export", body, "success",
                    "rows=" + result.rowCount() + " file=" + result.filename());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_TYPE, result.contentType())
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + result.filename() + "\"")
                    .body(result.bytes());
        } catch (RuntimeException e) {
            audit(identity, "grid.export", body, "denied", e.getMessage());
            throw e;
        }
    }

    @PostMapping(ApiPaths.GRID_BATCH_EDIT)
    public Map<String, Object> batchEdit(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, true);
        try {
            return batchEditService.batchEdit(identity.userId(),
                    identity.effectiveTenant(), identity.groups(), body);
        } catch (RuntimeException e) {
            audit(identity, "grid.batch-edit", body, "denied", e.getMessage());
            throw e;
        }
    }

    @PostMapping(ApiPaths.GRID_MASTER_DETAIL)
    public Map<String, Object> masterDetail(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, true);
        try {
            return batchEditService.masterDetail(identity.userId(),
                    identity.effectiveTenant(), identity.groups(), body);
        } catch (RuntimeException e) {
            audit(identity, "grid.master-detail", body, "denied", e.getMessage());
            throw e;
        }
    }

    @PostMapping(ApiPaths.GRID_PRESENCE)
    public Map<String, Object> presenceHeartbeat(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, true);
        return presenceService.heartbeat(identity.userId(),
                identity.effectiveTenant(), body);
    }

    @PostMapping(ApiPaths.GRID_PRESENCE_LIST)
    public Map<String, Object> presenceList(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        return presenceService.list(identity.userId(),
                identity.effectiveTenant(), body);
    }

    @PostMapping(ApiPaths.GRID_PRESENCE_RELEASE)
    public Map<String, Object> presenceRelease(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, true);
        return presenceService.release(identity.userId(),
                identity.effectiveTenant(), body);
    }

    private void audit(HeaderAccessService.Identity identity, String action,
                       JsonNode body, String outcome, String detail) {
        String definitionKey = body != null && body.isObject()
                && body.get("definitionKey") != null
                && body.get("definitionKey").isString()
                ? body.get("definitionKey").asString() : "grid";
        auditTrail.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), "grid", action, identity.userId(),
                "dataObject", definitionKey, outcome,
                detail == null ? "" : detail.substring(0,
                        Math.min(detail.length(), 500)))
                .withContext(AuditTrail.Context.of("form", "grid")
                        .withSensitive(true)));
    }
}
