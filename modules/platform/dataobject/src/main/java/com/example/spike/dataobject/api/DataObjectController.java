package com.example.spike.dataobject.api;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.security.api.ManagementAccessControl;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Data Object management + runtime API. Identity headers stand in for OIDC. */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataObjectController {

    private final DataObjectDefinitionService definitionService;
    private final DataObjectInstanceService instanceService;
    private final DataObjectAuditTrail auditTrail;
    private final CurrentUserContext userContext;
    private final ManagementAccessControl accessControl;
    private final org.springframework.beans.factory.ObjectProvider<
            DataObjectMigrationService> migrationService;

    public DataObjectController(DataObjectDefinitionService definitionService,
                                DataObjectInstanceService instanceService,
                                DataObjectAuditTrail auditTrail,
                                CurrentUserContext userContext,
                                ManagementAccessControl accessControl,
                                org.springframework.beans.factory.ObjectProvider<
                                        DataObjectMigrationService> migrationService) {
        this.definitionService = definitionService;
        this.instanceService = instanceService;
        this.auditTrail = auditTrail;
        this.userContext = userContext;
        this.accessControl = accessControl;
        this.migrationService = migrationService;
    }

    /**
     * Q2 A2 ops surface for the dual-path cutover (previously the
     * migration tool had no REST door): dry-run/verify are read-only,
     * apply/rollback/abort flip the single write owner. Design
     * permission required; tenant from identity, never the body.
     * Apply with dirty rows is blocked unless excludeDirty is
     * explicit in the body.
     */
    @GetMapping(ApiPaths.CUTOVER)
    public Map<String, Object> cutoverState(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        String tenantId = accessControl.tenantForRead(identity, tenant,
                DataObjectDefaults.DEFAULT_TENANT);
        definitionService.getRequired(tenantId, key);
        return Map.of("definitionKey", key, "tenantId", tenantId,
                "state", migration().state(tenantId, key).name());
    }

    @PostMapping(ApiPaths.CUTOVER_ACTION)
    public ResponseEntity<DataObjectMigrationService.MigrationReport> cutover(
            @PathVariable String key, @PathVariable String action,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = requireDesign(user, tenant, groups);
        String tenantId = accessControl.tenantForWrite(identity, tenant,
                DataObjectDefaults.DEFAULT_TENANT);
        boolean excludeDirty = body != null
                && body.path("excludeDirty").asBoolean(false);
        definitionService.getRequired(tenantId, key);
        String actor = identity.userId() == null
                ? DataObjectDefaults.ANONYMOUS_USER : identity.userId();
        var report = switch (action) {
            case "dry-run" -> migration().dryRun(tenantId, key);
            case "verify" -> migration().verify(tenantId, key);
            case "apply" -> migration().apply(tenantId, key, actor, excludeDirty);
            case "rollback" -> migration().rollback(tenantId, key, actor);
            case "abort" -> migration().abort(tenantId, key, actor);
            default -> throw new DataObjectException(
                    ErrorCodes.DEFINITION_INVALID, 400,
                    "cutover action must be dry-run, verify, apply, "
                            + "rollback or abort");
        };
        // A blocked/incomplete apply is a conflict, not a success:
        // 409 with the full report body (dirty list included).
        report = scrubCutoverReport(report, groups);
        boolean blockedApply = "apply".equals(action)
                && (report.state()
                        == DataObjectMigrationService.CutoverState.MIGRATING
                        || report.message() != null
                                && report.message().startsWith("Apply blocked"));
        return blockedApply
                ? ResponseEntity.status(409).body(report)
                : ResponseEntity.ok(report);
    }

    /**
     * QA Q2 vòng 3: dirty detail có thể nhúng giá trị định danh
     * (externalId/businessKey/unique) — caller design không phải
     * data-steward chỉ thấy lớp lỗi, steward thấy chi tiết đầy đủ.
     */
    private DataObjectMigrationService.MigrationReport scrubCutoverReport(
            DataObjectMigrationService.MigrationReport report, String groups) {
        if (report == null || report.dirty() == null
                || report.dirty().isEmpty() || isSteward(groups)) {
            return report;
        }
        var dirty = report.dirty().stream().map(entry -> {
            String detail = entry.detail();
            if (detail != null && (detail.contains("externalId '")
                    || detail.contains("businessKey '")
                    || detail.contains(" value "))) {
                detail = "value redacted for non-steward caller";
            }
            return new DataObjectMigrationService.DirtyInstance(
                    entry.legacyId(), entry.errorClass(), detail);
        }).toList();
        return new DataObjectMigrationService.MigrationReport(
                report.tenantId(), report.definitionKey(), report.state(),
                report.dryRun(), report.legacyCount(), report.recordCount(),
                report.migratedCount(), dirty, report.dirtyTotal(),
                report.warnings(), report.transformations(),
                report.legacyChecksum(), report.recordChecksum(),
                report.checksumMatch(), report.excludedLegacyIds(),
                report.message());
    }

    private boolean isSteward(String groups) {
        if (groups == null || groups.isBlank()) {
            return false;
        }
        for (String group : groups.split(",")) {
            if ("data-steward".equals(group.trim())) {
                return true;
            }
        }
        return false;
    }

    private DataObjectMigrationService migration() {
        DataObjectMigrationService service = migrationService.getIfAvailable();
        if (service == null) {
            throw new DataObjectException(ErrorCodes.RECORD_STORE_UNAVAILABLE,
                    503, "Migration service is not available");
        }
        return service;
    }

    private ManagementAccessControl.Identity requireDesign(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDesign(identity, () -> new DataObjectException(
                ErrorCodes.FORBIDDEN, 403, "Permission access-design is required"));
        return identity;
    }

    private void authenticate(String user, String tenant, String groups) {
        userContext.set(new CurrentUserContext.Principal(
                user == null ? DataObjectDefaults.ANONYMOUS_USER : user,
                tenant == null ? DataObjectDefaults.DEFAULT_TENANT : tenant,
                groups == null || groups.isBlank() ? Set.of() : Set.of(groups.split(","))));
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<DataObjectDefinition> listDefinitions(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return definitionService.list(accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT));
    }

    @GetMapping(ApiPaths.DEFINITION)
    public DataObjectDefinition getDefinition(@PathVariable String key,
                                              @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                              @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                              @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return definitionService.getRequired(
                accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT), key);
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public DataObjectDefinition deploy(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                       @RequestBody DataObjectDefinition definition) {
        var identity = requireDesign(user, tenant, groups);
        return definitionService.deploy(definition.withTenant(accessControl.tenantForWrite(
                identity, definition.tenantId(), DataObjectDefaults.DEFAULT_TENANT)));
    }

    @DeleteMapping(ApiPaths.DEFINITION)
    public ResponseEntity<Void> deleteDefinition(@PathVariable String key,
                                                 @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                 @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        definitionService.delete(
                accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.INSTANCES)
    public DataObjectInstance create(@PathVariable String key, @RequestBody JsonNode data,
                                     @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                     @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                     @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return InstanceEgressScope.masked(
                    () -> instanceService.create(key, data));
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.INSTANCES)
    public DataObjectInstance.Page search(@PathVariable String key,
                                          @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                          @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                          @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                          @RequestParam(defaultValue = "") String q,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam Map<String, String> params) {
        authenticate(user, tenant, groups);
        try {
            Map<String, String> filters = new HashMap<>(params);
            filters.keySet().removeAll(Set.of("q", "page", "size"));
            return InstanceEgressScope.masked(
                    () -> instanceService.search(key, q, filters, page, size));
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.INSTANCE)
    public DataObjectInstance get(@PathVariable String key, @PathVariable Long id,
                                  @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                  @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                  @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return InstanceEgressScope.masked(
                    () -> instanceService.get(key, id));
        } finally {
            userContext.clear();
        }
    }

    @PutMapping(ApiPaths.INSTANCE)
    public DataObjectInstance update(@PathVariable String key, @PathVariable Long id, @RequestBody JsonNode data,
                                     @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                     @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                     @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return InstanceEgressScope.masked(
                    () -> instanceService.update(key, id, data));
        } finally {
            userContext.clear();
        }
    }

    @DeleteMapping(ApiPaths.INSTANCE)
    public ResponseEntity<Void> delete(@PathVariable String key, @PathVariable Long id,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            instanceService.delete(key, id);
            return ResponseEntity.noContent().build();
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.LOOKUP)
    public DataObjectInstance lookup(@PathVariable String key, @RequestParam String externalId,
                                     @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                     @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                     @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return InstanceEgressScope.masked(
                    () -> instanceService.lookup(key, externalId));
        } finally {
            userContext.clear();
        }
    }

    @PostMapping(ApiPaths.LINKS)
    public DataObjectInstance.IdentityLink addLink(@PathVariable Long id, @RequestBody LinkRequest request,
                                                   @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                   @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                   @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return instanceService.addLink(id, request.linkType(), request.targetType(), request.targetId());
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.LINKS)
    public List<DataObjectInstance.IdentityLink> links(@PathVariable Long id,
                                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        authenticate(null, tenant, null);
        try {
            return instanceService.links(id);
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.AUDIT)
    public List<DataObjectAuditTrail.AuditEntry> audit(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                      @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                      @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        authenticate(user, accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT), groups);
        try {
            return auditTrail.recentAudit();
        } finally {
            userContext.clear();
        }
    }
}
