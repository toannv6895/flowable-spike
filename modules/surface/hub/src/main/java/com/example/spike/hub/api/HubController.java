package com.example.spike.hub.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.content.api.ContentDocuments;
import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.application.HubContentService;
import com.example.spike.hub.application.HubDeploymentService;
import com.example.spike.hub.application.HubIdentityService;
import com.example.spike.hub.application.HubIndexService;
import com.example.spike.hub.application.HubInstanceService;
import com.example.spike.hub.application.HubJobService;
import com.example.spike.hub.application.HubMigrationService;
import com.example.spike.hub.application.HubSupport;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub operator API. Every endpoint is gated by a fine-grained
 * {@code hub:<area>:<type>:<action>} permission [docs];
 * {@code access-hub}/{@code admin} (operator) passes everything,
 * {@code access-hub-readonly} (reader) passes reads only, and a
 * custom role carries just the permission strings it needs (403
 * otherwise, including an empty dev-header identity). Another
 * tenant's rows are 404; write actions are audited by the
 * services. Contract: docs/archive/hub-status.md.
 */
@RestController
public class HubController {

    private final HubAccessControl access;
    private final HubSupport support;
    private final HubInstanceService instances;
    private final HubJobService jobs;
    private final HubDeploymentService deployments;
    private final HubContentService content;
    private final HubIndexService indexes;
    private final HubIdentityService identityView;
    private final HubMigrationService migration;

    public HubController(HubAccessControl access, HubSupport support,
                         HubInstanceService instances, HubJobService jobs,
                         HubDeploymentService deployments,
                         HubContentService content, HubIndexService indexes,
                         HubIdentityService identityView,
                         HubMigrationService migration) {
        this.access = access;
        this.support = support;
        this.instances = instances;
        this.jobs = jobs;
        this.deployments = deployments;
        this.content = content;
        this.indexes = indexes;
        this.identityView = identityView;
        this.migration = migration;
    }

    @GetMapping(ApiPaths.OVERVIEW)
    public Map<String, Object> overview(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        String tenantId = support.tenant(identity);
        // Least privilege: overview only carries the areas the
        // caller may read; a single fine-grained permission (audit
        // read, job read, housekeeping execute…) must not leak
        // counts for every other area. Operator/reader read all.
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", tenantId);
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_INSTANCE_READ)) {
            body.put("instances", instances.counts(tenantId));
        }
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_JOB_READ)) {
            body.put("jobs", jobs.counts(tenantId));
        }
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_DEPLOYMENT_READ)) {
            var deploymentCount = deployments.countScanned(tenantId);
            body.put("deployments", deploymentCount.count());
            body.put("deploymentsTruncated",
                    deploymentCount.truncated());
        }
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_CONTENT_READ)) {
            body.put("contentItems", content.count(tenantId));
        }
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_INDEX_READ)) {
            body.put("index", indexes.status(identity));
        }
        return body;
    }

    @GetMapping(ApiPaths.INSTANCES)
    public Map<String, Object> listInstances(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String definitionKey,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_INSTANCE_READ);
        return instances.list(identity, new HubInstanceService.ListRequest(
                type, status, definitionKey, q, from, to, page, perPage));
    }

    @GetMapping(ApiPaths.INSTANCE)
    public Map<String, Object> instanceDetail(
            @PathVariable String type, @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.detail(access.require(user, tenant, groups,
                HubAccessControl.PERM_INSTANCE_READ), type, id);
    }

    @PostMapping(ApiPaths.INSTANCE_ACTIONS)
    public Map<String, Object> instanceAction(
            @PathVariable String type, @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.action(access.requireWrite(user, tenant, groups,
                HubAccessControl.instanceAction(text(body, "action"))),
                type, id, text(body, "action"), text(body, "reason"),
                assignee(body));
    }

    @PostMapping(ApiPaths.INSTANCE_VARIABLES)
    public Map<String, Object> instanceVariable(
            @PathVariable String type, @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.variable(access.requireWrite(user, tenant, groups,
                HubAccessControl.instanceAction(
                        "delete".equals(text(body, "action"))
                                ? "delete" : "update")),
                type, id, text(body, "action"), text(body, "name"),
                jsonValue(body == null ? null : body.get("value")),
                expectedVersion(body));
    }

    @GetMapping(ApiPaths.INSTANCE_VARIABLE)
    public Map<String, Object> instanceVariableFull(
            @PathVariable String type, @PathVariable String id,
            @PathVariable String name,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return instances.fullVariable(access.require(user, tenant, groups,
                HubAccessControl.PERM_INSTANCE_READ), type, id, name);
    }

    @PostMapping(ApiPaths.INSTANCES_BULK)
    public Map<String, Object> instancesBulk(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        java.util.List<HubInstanceService.BulkItem> items =
                new java.util.ArrayList<>();
        JsonNode array = body == null ? null : body.get("items");
        if (array != null && array.isArray()) {
            for (JsonNode node : array) {
                items.add(new HubInstanceService.BulkItem(
                        text(node, "type"), text(node, "id")));
            }
        }
        return instances.bulk(access.requireWrite(user, tenant, groups,
                HubAccessControl.instanceAction(text(body, "action"))),
                text(body, "action"), text(body, "reason"), items);
    }

    /** Dry-run migration validate; needs the migrate write
     * permission like the migration itself (reader is 403). */
    @PostMapping(ApiPaths.INSTANCE_MIGRATION_VALIDATE)
    public Map<String, Object> instanceMigrationValidate(
            @PathVariable String type, @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireWrite(user, tenant, groups,
                HubMigrationService.PERMISSION_MIGRATE);
        return migration.validate(migrationCaller(identity), type, id,
                migrationRequest(body));
    }

    @PostMapping(ApiPaths.INSTANCE_MIGRATION)
    public Map<String, Object> instanceMigration(
            @PathVariable String type, @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireWrite(user, tenant, groups,
                HubMigrationService.PERMISSION_MIGRATE);
        return migration.migrate(migrationCaller(identity), type, id,
                migrationRequest(body));
    }

    @PostMapping(ApiPaths.INSTANCES_MIGRATION_BULK)
    public Map<String, Object> instancesMigrationBulk(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        java.util.List<HubMigrationService.BulkItem> items =
                new java.util.ArrayList<>();
        JsonNode array = body == null ? null : body.get("items");
        if (array != null && array.isArray()) {
            for (JsonNode node : array) {
                items.add(new HubMigrationService.BulkItem(
                        text(node, "type"), text(node, "id")));
            }
        }
        var identity = access.requireWrite(user, tenant, groups,
                HubMigrationService.PERMISSION_MIGRATE);
        return migration.bulk(migrationCaller(identity),
                migrationRequest(body), items);
    }

    private HubMigrationService.Caller migrationCaller(
            HeaderAccessService.Identity identity) {
        return new HubMigrationService.Caller(support.tenant(identity),
                identity.userId());
    }

    private HubMigrationService.Request migrationRequest(JsonNode body) {
        return new HubMigrationService.Request(
                text(body, "toDefinitionId"),
                migrationMappings(body, "activityMappings"),
                migrationMappings(body, "planItemMappings"),
                migrationVariables(body == null ? null
                        : body.get("variables")),
                text(body, "reason"));
    }

    private java.util.List<HubMigrationService.Mapping>
            migrationMappings(JsonNode body, String field) {
        JsonNode array = body == null ? null : body.get(field);
        if (array == null || array.isNull()) {
            return java.util.List.of();
        }
        if (!array.isArray()) {
            throw HubException.invalid(field + " must be a list");
        }
        java.util.List<HubMigrationService.Mapping> mappings =
                new java.util.ArrayList<>();
        for (JsonNode node : array) {
            mappings.add(new HubMigrationService.Mapping(
                    firstText(node, "from", "fromActivityId",
                            "fromPlanItemDefinitionId", "definitionId",
                            "planItemDefinitionId"),
                    firstText(node, "to", "toActivityId",
                            "toPlanItemDefinitionId"),
                    text(node, "toPlanItemId"),
                    text(node, "action")));
        }
        return mappings;
    }

    /** First present alias wins; aliases that disagree are a
     * caller error, never a silent pick. */
    private String firstText(JsonNode node, String... fields) {
        String value = null;
        for (String field : fields) {
            String candidate = text(node, field);
            if (candidate != null) {
                if (value != null && !value.equals(candidate)) {
                    throw HubException.invalid(
                            "mapping aliases must agree");
                }
                value = candidate;
            }
        }
        return value;
    }

    private Map<String, Object> migrationVariables(JsonNode node) {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw HubException.invalid("variables must be an object");
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        node.properties().forEach(entry -> variables.put(
                entry.getKey(), jsonValue(entry.getValue())));
        return variables;
    }

    @PostMapping(ApiPaths.JOBS_BULK)
    public Map<String, Object> jobsBulk(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        java.util.List<HubJobService.BulkItem> items =
                new java.util.ArrayList<>();
        JsonNode array = body == null ? null : body.get("items");
        if (array != null && array.isArray()) {
            for (JsonNode node : array) {
                items.add(new HubJobService.BulkItem(
                        text(node, "engine"), text(node, "kind"),
                        text(node, "id")));
            }
        }
        return jobs.bulk(access.requireWrite(user, tenant, groups,
                HubAccessControl.jobAction(text(body, "action"))),
                text(body, "action"), text(body, "reason"), items);
    }

    @GetMapping(ApiPaths.JOBS)
    public Map<String, Object> listJobs(
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String engine,
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "false")
            boolean onlyException,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_JOB_READ);
        return jobs.list(identity, new HubJobService.ListRequest(kind, engine,
                q, onlyException, page, perPage));
    }

    @GetMapping(ApiPaths.JOB)
    public Map<String, Object> jobDetail(
            @PathVariable String engine, @PathVariable String kind,
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return jobs.detail(access.require(user, tenant, groups,
                HubAccessControl.PERM_JOB_READ), engine, kind,
                id);
    }

    @PostMapping(ApiPaths.JOB_ACTIONS)
    public Map<String, Object> jobAction(
            @PathVariable String engine, @PathVariable String kind,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return jobs.action(access.requireWrite(user, tenant, groups,
                HubAccessControl.jobAction(text(body, "action"))),
                engine, kind,
                id, new HubJobService.ActionRequest(text(body, "action"),
                        intOrNull(body, "retries"),
                        boolOrNull(body, "executeNow"),
                        text(body, "dueDate"), text(body, "reason")));
    }

    @GetMapping(ApiPaths.DEPLOYMENTS)
    public Map<String, Object> listDeployments(
            @RequestParam(required = false) String engine,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String definitionKey,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return deployments.list(access.require(user, tenant, groups,
                HubAccessControl.PERM_DEPLOYMENT_READ), engine,
                q, definitionKey, page, perPage);
    }

    @GetMapping(ApiPaths.DEPLOYMENT)
    public Map<String, Object> deploymentDetail(
            @PathVariable String engine, @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return deployments.detail(access.require(user, tenant, groups,
                HubAccessControl.PERM_DEPLOYMENT_READ), engine,
                id);
    }

    @GetMapping(ApiPaths.DEPLOYMENT_RESOURCE)
    public Map<String, Object> deploymentResource(
            @PathVariable String engine, @PathVariable String id,
            @RequestParam(required = false) String name,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return deployments.resource(access.require(user, tenant, groups,
                HubAccessControl.PERM_DEPLOYMENT_READ),
                engine, id, name);
    }

    @PostMapping(ApiPaths.DEPLOYMENT_DELETE)
    public Map<String, Object> deploymentDelete(
            @PathVariable String engine, @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return deployments.delete(access.requireWrite(user, tenant, groups,
                HubAccessControl.definitionAction("delete")), engine,
                id, Boolean.TRUE.equals(boolOrNull(body, "cascade")),
                text(body, "reason"));
    }

    @PostMapping(ApiPaths.DEFINITION_ACTIONS)
    public Map<String, Object> definitionAction(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return deployments.definitionAction(
                access.requireWrite(user, tenant, groups,
                        HubAccessControl.definitionAction(
                                text(body, "action"))), id,
                text(body, "action"));
    }

    @GetMapping(ApiPaths.CONTENT_ITEMS)
    public Map<String, Object> listContent(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String mimeType,
            @RequestParam(required = false) String definitionId,
            @RequestParam(required = false) String createdBy,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.PERM_CONTENT_READ);
        return content.list(identity, new HubContentService.ListRequest(q,
                scopeType, mimeType, definitionId, createdBy, page, perPage));
    }

    @GetMapping(ApiPaths.CONTENT_ITEM)
    public Map<String, Object> contentDetail(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return content.detail(access.require(user, tenant, groups,
                HubAccessControl.PERM_CONTENT_READ), id);
    }

    @GetMapping(ApiPaths.CONTENT_DOWNLOAD)
    public ResponseEntity<byte[]> contentDownload(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ContentDocuments.DownloadedFile file =
                content.download(access.require(user, tenant, groups,
                        HubAccessControl.PERM_CONTENT_READ), id);
        return download(file.name(), file.mimeType(), file.bytes());
    }

    @GetMapping(ApiPaths.CONTENT_PREVIEW)
    public ResponseEntity<byte[]> contentPreview(
            @PathVariable String id,
            @RequestParam(required = false, defaultValue = "thumbnail")
            String kind,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ContentDocuments.RenditionFile file = content.preview(
                access.require(user, tenant, groups,
                        HubAccessControl.PERM_CONTENT_READ), id, kind);
        return download(file.name(), file.mimeType(), file.bytes());
    }

    @PostMapping(ApiPaths.CONTENT_DELETE)
    public Map<String, Object> contentDelete(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return content.delete(access.requireWrite(user, tenant, groups,
                "hub:content:delete"), id,
                text(body, "reason"));
    }

    @GetMapping(ApiPaths.INDEXES)
    public Map<String, Object> indexStatus(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return indexes.status(access.require(user, tenant, groups,
                HubAccessControl.PERM_INDEX_READ));
    }

    @PostMapping(ApiPaths.INDEX_REBUILD)
    public Map<String, Object> indexRebuild(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return indexes.rebuild(access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_INDEX_REBUILD));
    }

    /** Admin purge: orphan variable/participant rows + dirty
     *  replay under the same per-tenant claim and write gate as
     *  rebuild (reader 403, claim held 409 audited FAILURE). */
    @PostMapping(ApiPaths.INDEX_PURGE)
    public Map<String, Object> indexPurge(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return indexes.purge(access.requireWrite(user, tenant, groups,
                HubAccessControl.PERM_INDEX_REBUILD));
    }

    @GetMapping(ApiPaths.IDENTITY)
    public Map<String, Object> identity(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return identityView.identity(access.require(user, tenant, groups,
                HubAccessControl.PERM_IDENTITY_READ));
    }

    @GetMapping(ApiPaths.AUDIT)
    public Map<String, Object> audit(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String action,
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
        return identityView.audit(access.require(user, tenant, groups,
                HubAccessControl.PERM_AUDIT_READ),
                category, action, from, to, limit, offset);
    }

    private ResponseEntity<byte[]> download(String name, String mimeType,
                                            byte[] bytes) {
        MediaType type;
        try {
            type = mimeType == null ? MediaType.APPLICATION_OCTET_STREAM
                    : MediaType.parseMediaType(mimeType);
        } catch (RuntimeException e) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        String safeName = name == null ? "download"
                : name.replace("\"", "").replace("\n", "").replace("\r", "");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + safeName + "\"")
                .contentType(type)
                .body(bytes);
    }

    /**
     * JSON value for a variable set: scalar, object or array,
     * converted recursively to LinkedHashMap/ArrayList with
     * scalar leaves. Depth/node/key/size caps are enforced by
     * the service normaliser (design §3.5); conversion itself is
     * depth-capped here so a pathological payload cannot blow
     * the stack before validation.
     */
    private Object jsonValue(JsonNode node) {
        return jsonValue(node, 0);
    }

    private Object jsonValue(JsonNode node, int depth) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isNumber()) {
            double number = node.asDouble();
            if (!Double.isFinite(number)) {
                throw HubException.invalid(
                        "variable value must be a finite number");
            }
            return number;
        }
        if (node.isString()) {
            return node.asText();
        }
        if (depth > 16) {
            throw HubException.invalid(
                    "variable value is nested too deep");
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.properties().forEach(entry -> map.put(
                    entry.getKey(),
                    jsonValue(entry.getValue(), depth + 1)));
            return map;
        }
        if (node.isArray()) {
            java.util.List<Object> list = new java.util.ArrayList<>();
            node.forEach(item -> list.add(jsonValue(item, depth + 1)));
            return list;
        }
        throw HubException.invalid("variable value must be text,"
                + " number, boolean, object or array");
    }

    /** expectedVersion, with {@code version} as accepted alias;
     * both present must agree (same rule as the tenant headers). */
    private String expectedVersion(JsonNode body) {
        String expected = text(body, "expectedVersion");
        String alias = text(body, "version");
        if (expected != null && alias != null
                && !expected.equals(alias)) {
            throw HubException.invalid(
                    "expectedVersion and version must agree");
        }
        return expected != null ? expected : alias;
    }

    /** Assign/delegate target: {@code assignee}, with
     * {@code userId} as accepted alias; both present must agree. */
    private String assignee(JsonNode body) {
        String assignee = text(body, "assignee");
        String alias = text(body, "userId");
        if (assignee != null && alias != null
                && !assignee.equals(alias)) {
            throw HubException.invalid(
                    "assignee and userId must agree");
        }
        return assignee != null ? assignee : alias;
    }

    private String text(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isString() && !node.asText().isBlank()
                ? node.asText() : null;
    }

    private Integer intOrNull(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private Boolean boolOrNull(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isBoolean() ? node.asBoolean() : null;
    }

    @SuppressWarnings("unused")
    private HeaderAccessService.Identity unused(
            HeaderAccessService.Identity identity) {
        return identity;
    }
}
