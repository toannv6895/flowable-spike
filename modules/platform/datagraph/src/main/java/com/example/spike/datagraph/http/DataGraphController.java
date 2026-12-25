package com.example.spike.datagraph.http;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.datagraph.api.DataGraphException;
import com.example.spike.datagraph.api.DataGraphModels.CreateGraph;
import com.example.spike.datagraph.api.DataGraphModels.CreateSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.CreateVersion;
import com.example.spike.datagraph.api.DataGraphModels.ExplosionResult;
import com.example.spike.datagraph.api.DataGraphModels.GraphDef;
import com.example.spike.datagraph.api.DataGraphModels.GraphNode;
import com.example.spike.datagraph.api.DataGraphModels.GraphSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;
import com.example.spike.datagraph.api.DataGraphModels.ImpactResult;
import com.example.spike.datagraph.api.DataGraphModels.PickerResult;
import com.example.spike.datagraph.api.DataGraphModels.UpsertNode;
import com.example.spike.datagraph.api.DataGraphModels.WhereUsedResult;
import com.example.spike.datagraph.api.DataGraphService;
import com.example.spike.datagraph.api.ErrorCodes;
import com.example.spike.datagraph.application.DataGraphPermissions;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.security.api.ManagementAccessControl;
import com.example.spike.security.api.RbacAccess;

/**
 * API graph dữ liệu generic. Cổng hai lớp fail-closed:
 * RBAC interceptor theo permission datagraph:* (khi enforce bật)
 * và gate Design legacy của module (access-design/admin cho đọc,
 * access-modeling-write/admin cho ghi) — identity rỗng bị 403.
 * Tenant luôn lấy từ identity, không tin body/header tenant lạ.
 * Node restricted chỉ mở mask khi RBAC cho
 * {@code datagraph:node:view-sensitive} hoặc group admin.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataGraphController {

    private final DataGraphService service;
    private final ManagementAccessControl accessControl;
    private final RbacAccess rbacAccess;

    public DataGraphController(DataGraphService service,
                               ManagementAccessControl accessControl,
                               RbacAccess rbacAccess) {
        this.service = service;
        this.accessControl = accessControl;
        this.rbacAccess = rbacAccess;
    }

    private static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (RuntimeException e) {
            throw new DataGraphException(ErrorCodes.VALIDATION, 422,
                    "asOf phải là ngày yyyy-MM-dd");
        }
    }

    private record Caller(String tenantId, String userId,
                          boolean canViewSensitive) {
    }

    private Caller read(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDesign(identity, () ->
                new DataGraphException(ErrorCodes.FORBIDDEN, 403,
                        "Không có quyền xem graph dữ liệu"));
        return caller(identity, tenant);
    }

    private Caller write(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        boolean allowed = identity.groups() != null
                && (identity.groups().contains("admin")
                        || identity.groups()
                                .contains("access-modeling-write"));
        if (!allowed) {
            throw new DataGraphException(ErrorCodes.FORBIDDEN, 403,
                    "Không có quyền sửa graph dữ liệu");
        }
        return caller(identity, tenant);
    }

    private Caller caller(ManagementAccessControl.Identity identity,
                          String tenantHeader) {
        String tenantId = accessControl.tenantForRead(identity,
                tenantHeader, "default");
        boolean sensitive = identity.groups() != null
                && identity.groups().contains("admin");
        if (!sensitive && identity.userId() != null
                && !identity.userId().isBlank()) {
            try {
                sensitive = rbacAccess.decide(tenantId,
                        identity.userId(),
                        identity.groups() == null ? java.util.Set.of()
                                : identity.groups(),
                        DataGraphPermissions.VIEW_SENSITIVE,
                        List.of()).allowed();
            } catch (RuntimeException ignored) {
                sensitive = false;
            }
        }
        return new Caller(tenantId, identity.userId(), sensitive);
    }

    @PostMapping
    public ResponseEntity<GraphDef> createGraph(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody CreateGraph command) {
        Caller caller = write(user, tenant, groups);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.createGraph(caller.tenantId(), caller.userId(),
                        command));
    }

    @GetMapping
    public List<GraphDef> listGraphs(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.listGraphs(read(user, tenant, groups).tenantId());
    }

    @GetMapping("/{graphKey}")
    public GraphDef getGraph(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey) {
        return service.getGraph(read(user, tenant, groups).tenantId(),
                graphKey);
    }

    @PostMapping("/{graphKey}/nodes")
    public GraphNode upsertNode(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestBody UpsertNode command) {
        Caller caller = write(user, tenant, groups);
        return service.upsertNode(caller.tenantId(), caller.userId(),
                graphKey, command, caller.canViewSensitive());
    }

    @GetMapping("/{graphKey}/nodes")
    public List<GraphNode> listNodes(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "100") int limit) {
        Caller caller = read(user, tenant, groups);
        return service.listNodes(caller.tenantId(), graphKey, q, limit,
                caller.canViewSensitive());
    }

    @PostMapping("/{graphKey}/versions")
    public ResponseEntity<GraphVersion> createVersion(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestBody CreateVersion command) {
        Caller caller = write(user, tenant, groups);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.createVersion(caller.tenantId(),
                        caller.userId(), graphKey, command));
    }

    @GetMapping("/{graphKey}/versions")
    public List<GraphVersion> listVersions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam(required = false) String parent) {
        Caller caller = read(user, tenant, groups);
        return service.listVersions(caller.tenantId(), graphKey,
                parent);
    }

    @PostMapping("/{graphKey}/versions/{versionId}/publish")
    public GraphVersion publishVersion(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @PathVariable String versionId) {
        Caller caller = write(user, tenant, groups);
        return service.publishVersion(caller.tenantId(),
                caller.userId(), graphKey, versionId);
    }

    @GetMapping("/{graphKey}/explode")
    public ExplosionResult explode(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam String root,
            @RequestParam(required = false) String asOf,
            @RequestParam(required = false) BigDecimal quantity,
            @RequestParam(required = false) Integer maxDepth,
            @RequestParam(required = false) Integer maxNodes) {
        Caller caller = read(user, tenant, groups);
        return service.explode(caller.tenantId(), graphKey, root, parseDate(asOf),
                quantity, maxDepth, maxNodes,
                caller.canViewSensitive());
    }

    @GetMapping("/{graphKey}/where-used")
    public WhereUsedResult whereUsed(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam String node,
            @RequestParam(required = false) String asOf,
            @RequestParam(required = false) Integer maxDepth,
            @RequestParam(required = false) Integer maxNodes) {
        Caller caller = read(user, tenant, groups);
        return service.whereUsed(caller.tenantId(), graphKey, node,
                parseDate(asOf), maxDepth, maxNodes, caller.canViewSensitive());
    }

    @GetMapping("/{graphKey}/picker")
    public PickerResult picker(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam String root,
            @RequestParam(required = false) String asOf,
            @RequestParam(required = false) Integer maxDepth,
            @RequestParam(required = false) Integer maxNodes) {
        Caller caller = read(user, tenant, groups);
        return service.picker(caller.tenantId(), graphKey, root, parseDate(asOf),
                maxDepth, maxNodes, caller.canViewSensitive());
    }

    @PostMapping("/{graphKey}/snapshots")
    public ResponseEntity<GraphSnapshot> createSnapshot(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestBody CreateSnapshot command) {
        Caller caller = write(user, tenant, groups);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.createSnapshot(caller.tenantId(),
                        caller.userId(), graphKey, command,
                        caller.canViewSensitive()));
    }

    @GetMapping("/{graphKey}/snapshots/{snapshotId}")
    public GraphSnapshot getSnapshot(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @PathVariable String snapshotId) {
        Caller caller = read(user, tenant, groups);
        return service.getSnapshot(caller.tenantId(), graphKey,
                snapshotId);
    }

    @GetMapping("/{graphKey}/snapshots")
    public java.util.List<GraphSnapshot> listSnapshots(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam(required = false) String consumerRef) {
        Caller caller = read(user, tenant, groups);
        return service.listSnapshots(caller.tenantId(), graphKey,
                consumerRef);
    }

    @GetMapping("/{graphKey}/impact")
    public ImpactResult impact(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String graphKey,
            @RequestParam String versionId) {
        Caller caller = read(user, tenant, groups);
        return service.impact(caller.tenantId(), graphKey, versionId,
                caller.canViewSensitive());
    }
}
