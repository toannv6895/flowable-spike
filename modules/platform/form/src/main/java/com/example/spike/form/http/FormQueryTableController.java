package com.example.spike.form.http;

import java.util.Map;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.api.FormException;
import com.example.spike.form.application.FormQueryTableService;
import com.example.spike.form.application.GridBatchEditService;
import com.example.spike.form.application.GridExportService;
import com.example.spike.form.application.GridExportJobService;
import com.example.spike.form.application.GridPresenceService;
import com.example.spike.form.application.GridViewService;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.api.FormFields;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Query-table runtime for the {@code queryTable} component:
 * {@code POST /api/forms/query-table}
 * {@code {source:"dataObject"|"processVariables", definitionKey?,
 * filters:[{field, operator, value}], page, perPage, sorts?}}
 * -&gt; {@code {items:[rows], total}}. Same identity/permission/tenant
 * semantics as the other form endpoints (access-forms, empty identity is
 * system); see {@link FormQueryTableService} for the safety contract.
 *
 * <p>Grid verbs ({@code POST /api/forms/grid/*}, 2026-12-25) live in
 * this same controller: they are the query-table family (same
 * identity/tenant/component-permission semantics), and folding them
 * here keeps one HTTP door instead of a second controller importing
 * the same web/kernel identity contract. Write verbs additionally
 * require an authenticated user; export/pivot/batch are audited on
 * success and denial.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormQueryTableController {

    private final FormQueryTableService queryTableService;
    private final GridViewService viewService;
    private final GridExportService exportService;
    private final GridExportJobService exportJobService;
    private final org.springframework.beans.factory.ObjectProvider<
            com.example.spike.dataobject.api.GridDataQuery> gridQuery;
    private final com.example.spike.kernel.context.CurrentUserContext
            userContext;
    private final GridBatchEditService batchEditService;
    private final GridPresenceService presenceService;
    private final HeaderAccessService accessControl;
    private final ComponentPermissionService componentPermissions;
    private final AuditTrail auditTrail;

    public FormQueryTableController(FormQueryTableService queryTableService,
                                    GridViewService viewService,
                                    GridExportService exportService,
                                    GridBatchEditService batchEditService,
                                    GridPresenceService presenceService,
                                    HeaderAccessService accessControl,
                                    ComponentPermissionService componentPermissions,
                                    AuditTrail auditTrail,
                                    GridExportJobService exportJobService,
                                    org.springframework.beans.factory.ObjectProvider<
                                            com.example.spike.dataobject.api.GridDataQuery> gridQuery,
                                    com.example.spike.kernel.context.CurrentUserContext userContext) {
        this.queryTableService = queryTableService;
        this.viewService = viewService;
        this.exportService = exportService;
        this.batchEditService = batchEditService;
        this.presenceService = presenceService;
        this.accessControl = accessControl;
        this.componentPermissions = componentPermissions;
        this.auditTrail = auditTrail;
        this.exportJobService = exportJobService;
        this.gridQuery = gridQuery;
        this.userContext = userContext;
    }

    /** Q2 S9 schema endpoint: server-decided masked/editable. */
    @GetMapping(ApiPaths.GRID_SCHEMA)
    public Map<String, Object> gridSchema(
            @PathVariable String definitionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = authorize(user, tenant, groups, null, false);
        var grid = gridQuery.getIfAvailable();
        if (grid == null) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    ProblemIds.INVALID_QUERY, "definition not found");
        }
        userContext.set(new com.example.spike.kernel.context
                .CurrentUserContext.Principal(identity.userId(),
                identity.effectiveTenant(), identity.groups()));
        try {
            var schema = grid.schema(definitionKey);
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("definitionKey", schema.definitionKey());
            out.put("version", schema.version());
            out.put("fields", schema.fields().stream().map(field -> {
                Map<String, Object> map = new java.util.LinkedHashMap<>();
                map.put("field", field.field());
                map.put("label", field.label());
                map.put("type", field.type());
                map.put("required", field.required());
                if (field.enumValues() != null) {
                    map.put("enum", field.enumValues());
                }
                if (field.min() != null) {
                    map.put("min", field.min());
                }
                if (field.max() != null) {
                    map.put("max", field.max());
                }
                if (field.pattern() != null) {
                    map.put("pattern", field.pattern());
                }
                map.put("masked", field.masked());
                map.put("editable", field.editable());
                return map;
            }).toList());
            return out;
        } catch (com.example.spike.dataobject.api.DataObjectException e) {
            throw FormQueryTableService.mapDataObjectError(e);
        } finally {
            userContext.clear();
        }
    }

    @PostMapping(ApiPaths.QUERY_TABLE)
    public Map<String, Object> queryTable(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        // gridData/masterDetail with permissionGroups name themselves
        // via componentRef; the check is fail-closed (see
        // ComponentPermissionService).
        if (body != null && body.isObject()) {
            componentPermissions.require(identity.effectiveTenant(),
                    identity.groups(), identity.isSystem(),
                    body.get(FormFields.COMPONENT_REF));
        }
        return queryTableService.query(identity.userId(), identity.effectiveTenant(),
                identity.groups(), body);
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

    @PostMapping(ApiPaths.GRID_EXPORT_JOBS)
    public ResponseEntity<Map<String, Object>> createExportJob(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        requireExportJobDefinition(identity, body);
        Map<String, Object> job = exportJobService.create(identity.userId(),
                identity.effectiveTenant(), identity.groups(), body);
        audit(identity, "grid.export-job.create", body, "success",
                "job=" + job.get("jobId"));
        return ResponseEntity.accepted().body(job);
    }

    @GetMapping(ApiPaths.GRID_EXPORT_JOB)
    public Map<String, Object> exportJobStatus(
            @PathVariable String jobId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = authorize(user, tenant, groups, null, false);
        return exportJobService.status(identity.userId(),
                identity.effectiveTenant(), jobId);
    }

    @GetMapping(ApiPaths.GRID_EXPORT_JOB_DOWNLOAD)
    public ResponseEntity<byte[]> exportJobDownload(
            @PathVariable String jobId,
            @RequestParam(required = false) String token,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = authorize(user, tenant, groups, null, false);
        var download = exportJobService.download(identity.userId(),
                identity.effectiveTenant(), jobId, token);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, download.contentType())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + download.filename()
                                + "\"")
                .body(download.bytes());
    }

    @PostMapping(ApiPaths.GRID_EXPORT)
    public ResponseEntity<?> export(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = authorize(user, tenant, groups, body, false);
        try {
            long count = queryTableService.filteredCount(identity.userId(),
                    identity.effectiveTenant(), identity.groups(), body);
            if (count >= com.example.spike.form.domain.GridTypes
                    .EXPORT_ASYNC_THRESHOLD) {
                Map<String, Object> job = exportJobService.create(
                        identity.userId(), identity.effectiveTenant(),
                        identity.groups(), body);
                audit(identity, "grid.export.async", body, "success",
                        "rows=" + count + " job=" + job.get("jobId"));
                return ResponseEntity.accepted().body(job);
            }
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
        requirePresenceDefinition(identity, body);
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
        requirePresenceDefinition(identity, body);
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
        requirePresenceDefinition(identity, body);
        return presenceService.release(identity.userId(),
                identity.effectiveTenant(), body);
    }

    /**
     * QA Q2 minor: export-jobs POST validates the definition
     * synchronously — cross-tenant, allowedGroups-excluded and
     * nonexistent definitions are all 404, never 202 then an async
     * failed job (no existence oracle).
     */
    private void requireExportJobDefinition(
            HeaderAccessService.Identity identity, JsonNode body) {
        String definitionKey = body != null && body.isObject()
                && body.get("definitionKey") != null
                && body.get("definitionKey").isString()
                ? body.get("definitionKey").asString() : null;
        try {
            queryTableService.requireGridDefinition(identity.userId(),
                    identity.effectiveTenant(), identity.groups(),
                    definitionKey);
        } catch (FormException e) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    ProblemIds.INVALID_QUERY, "definition not found");
        }
    }

    /** Presence on a cross-tenant/nonexistent definition is 404. */
    private void requirePresenceDefinition(
            HeaderAccessService.Identity identity, JsonNode body) {
        String definitionKey = body != null && body.isObject()
                && body.get("definitionKey") != null
                && body.get("definitionKey").isString()
                ? body.get("definitionKey").asString() : null;
        if (definitionKey == null || definitionKey.isBlank()) {
            return;
        }
        queryTableService.requireGridDefinition(identity.userId(),
                identity.effectiveTenant(), identity.groups(),
                definitionKey);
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
