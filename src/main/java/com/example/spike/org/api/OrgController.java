package com.example.spike.org.api;

import java.math.BigDecimal;
import java.util.List;

import com.example.spike.org.api.OrgModels.ApprovalCheckRequest;
import com.example.spike.org.api.OrgModels.ApprovalCheckView;
import com.example.spike.org.api.OrgModels.DelegateRequest;
import com.example.spike.org.api.OrgModels.DelegateView;
import com.example.spike.org.api.OrgModels.PositionRequest;
import com.example.spike.org.api.OrgModels.PositionView;
import com.example.spike.org.api.OrgModels.ResolveView;
import com.example.spike.org.api.OrgModels.TreeNode;
import com.example.spike.org.api.OrgModels.UnitRequest;
import com.example.spike.org.api.OrgModels.UnitView;
import com.example.spike.org.api.OrgModels.UserRequest;
import com.example.spike.org.api.OrgModels.UserView;
import com.example.spike.org.application.OrgDirectoryService;
import com.example.spike.org.application.OrgRoutingService;
import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.org.domain.OrgException;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Org directory API: CRUD for units/positions/users/delegates, the unit
 * tree, rule-based routing resolution and the approval authority check.
 * Tenant comes from the X-Tenant-Id header, falling back to the canonical
 * X-Tenant header (ApiHeaders.TENANT) used by the other modules, then to
 * the default tenant. Path ids accept the numeric id or the code/userId.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class OrgController {

    private final OrgDirectoryService directory;
    private final OrgRoutingService routing;

    public OrgController(OrgDirectoryService directory, OrgRoutingService routing) {
        this.directory = directory;
        this.routing = routing;
    }

    private String tenant(String tenant, String tenantId) {
        return OrgDefaults.tenantOf(tenant, tenantId);
    }

    // ---------------------------------------------------------------- units

    @GetMapping(ApiPaths.UNITS)
    public List<UnitView> listUnits(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.listUnits(tenant(tenant, tenantId));
    }

    @GetMapping(ApiPaths.UNIT)
    public UnitView getUnit(@PathVariable String id,
                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.getUnit(tenant(tenant, tenantId), id);
    }

    @PostMapping(ApiPaths.UNITS)
    public ResponseEntity<UnitView> createUnit(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody UnitRequest request) {
        requireWrite(groups);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(directory.createUnit(tenant(tenant, tenantId), request));
    }

    @PutMapping(ApiPaths.UNIT)
    public UnitView updateUnit(@PathVariable String id,
                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                               @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                               @RequestBody UnitRequest request) {
        requireWrite(groups);
        return directory.updateUnit(tenant(tenant, tenantId), id, request);
    }

    @PatchMapping(ApiPaths.UNIT)
    public UnitView patchUnit(@PathVariable String id,
                              @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                              @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                              @RequestBody UnitRequest request) {
        requireWrite(groups);
        return directory.updateUnit(tenant(tenant, tenantId), id, request);
    }

    @DeleteMapping(ApiPaths.UNIT)
    public ResponseEntity<Void> deleteUnit(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireWrite(groups);
        directory.deleteUnit(tenant(tenant, tenantId), id);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------ positions

    @GetMapping(ApiPaths.POSITIONS)
    public List<PositionView> listPositions(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.listPositions(tenant(tenant, tenantId));
    }

    @GetMapping(ApiPaths.POSITION)
    public PositionView getPosition(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.getPosition(tenant(tenant, tenantId), id);
    }

    @PostMapping(ApiPaths.POSITIONS)
    public ResponseEntity<PositionView> createPosition(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PositionRequest request) {
        requireWrite(groups);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(directory.createPosition(tenant(tenant, tenantId), request));
    }

    @PutMapping(ApiPaths.POSITION)
    public PositionView updatePosition(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PositionRequest request) {
        requireWrite(groups);
        return directory.updatePosition(tenant(tenant, tenantId), id, request);
    }

    @PatchMapping(ApiPaths.POSITION)
    public PositionView patchPosition(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody PositionRequest request) {
        requireWrite(groups);
        return directory.updatePosition(tenant(tenant, tenantId), id, request);
    }

    @DeleteMapping(ApiPaths.POSITION)
    public ResponseEntity<Void> deletePosition(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireWrite(groups);
        directory.deletePosition(tenant(tenant, tenantId), id);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- users

    @GetMapping(ApiPaths.USERS)
    public List<UserView> listUsers(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.listUsers(tenant(tenant, tenantId));
    }

    @GetMapping(ApiPaths.USER)
    public UserView getUser(@PathVariable String id,
                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.getUser(tenant(tenant, tenantId), id);
    }

    @PostMapping(ApiPaths.USERS)
    public ResponseEntity<UserView> createUser(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody UserRequest request) {
        requireWrite(groups);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(directory.createUser(tenant(tenant, tenantId), request));
    }

    @PutMapping(ApiPaths.USER)
    public UserView updateUser(@PathVariable String id,
                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                               @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                               @RequestBody UserRequest request) {
        requireWrite(groups);
        return directory.updateUser(tenant(tenant, tenantId), id, request);
    }

    @PatchMapping(ApiPaths.USER)
    public UserView patchUser(@PathVariable String id,
                              @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                              @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                              @RequestBody UserRequest request) {
        requireWrite(groups);
        return directory.updateUser(tenant(tenant, tenantId), id, request);
    }

    @DeleteMapping(ApiPaths.USER)
    public ResponseEntity<Void> deleteUser(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireWrite(groups);
        directory.deleteUser(tenant(tenant, tenantId), id);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------ delegates

    @GetMapping(ApiPaths.DELEGATES)
    public List<DelegateView> listDelegates(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.listDelegates(tenant(tenant, tenantId));
    }

    @GetMapping(ApiPaths.DELEGATE)
    public DelegateView getDelegate(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.getDelegate(tenant(tenant, tenantId), id);
    }

    @PostMapping(ApiPaths.DELEGATES)
    public ResponseEntity<DelegateView> createDelegate(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody DelegateRequest request) {
        requireWrite(groups);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(directory.createDelegate(tenant(tenant, tenantId), request));
    }

    @PutMapping(ApiPaths.DELEGATE)
    public DelegateView updateDelegate(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody DelegateRequest request) {
        requireWrite(groups);
        return directory.updateDelegate(tenant(tenant, tenantId), id, request);
    }

    @PatchMapping(ApiPaths.DELEGATE)
    public DelegateView patchDelegate(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody DelegateRequest request) {
        requireWrite(groups);
        return directory.updateDelegate(tenant(tenant, tenantId), id, request);
    }

    @DeleteMapping(ApiPaths.DELEGATE)
    public ResponseEntity<Void> deleteDelegate(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireWrite(groups);
        directory.deleteDelegate(tenant(tenant, tenantId), id);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------- tree / resolve / check

    @GetMapping(ApiPaths.TREE)
    public List<TreeNode> tree(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireRead(groups);
        return directory.tree(tenant(tenant, tenantId));
    }

    @GetMapping(ApiPaths.RESOLVE)
    public ResolveView resolve(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestParam String rule,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String positionCode,
            @RequestParam(required = false) String amount) {
        requireRead(groups);
        BigDecimal parsedAmount = parseAmount(amount);
        return routing.resolve(tenant(tenant, tenantId), rule, userId, positionCode, parsedAmount)
                .toView(userId, positionCode, parsedAmount);
    }

    @PostMapping(ApiPaths.APPROVAL_CHECK)
    public ApprovalCheckView approvalCheck(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = OrgDefaults.TENANT_HEADER_ALIAS, required = false) String tenantId,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody ApprovalCheckRequest request) {
        requireRead(groups);
        if (request == null) {
            throw OrgException.invalid("Request body is required");
        }
        return routing.checkApproval(tenant(tenant, tenantId), request.approverId(),
                request.initiatorId(), request.amount());
    }


    // W4-IDO-1 (wave4 assurance): org writes are identity-admin only and
    // reads fail closed for an explicit no-group caller, like the other
    // modules. Empty groups keep the documented dev/system-caller pattern
    // (IdentityAdminService.requireAdmin); in oidc mode the runtime guard
    // requires authentication and a no-group token carries the sentinel.
    private static final String NO_GROUPS_SENTINEL = "__oidc_no_groups__";

    private java.util.Set<String> parseGroups(String groups) {
        if (groups == null || groups.isBlank()) {
            return java.util.Set.of();
        }
        java.util.Set<String> parsed = new java.util.LinkedHashSet<>();
        for (String g : groups.split(",")) {
            if (!g.isBlank()) parsed.add(g.trim());
        }
        return parsed;
    }

    private void requireWrite(String groups) {
        java.util.Set<String> parsed = parseGroups(groups);
        if (parsed.isEmpty() || parsed.contains("admin")
                || parsed.contains("access-identity-admin")) {
            return;
        }
        throw new OrgException(
                com.example.spike.org.domain.ErrorCodes.FORBIDDEN, 403,
                "admin or access-identity-admin group required");
    }

    private void requireRead(String groups) {
        java.util.Set<String> parsed = parseGroups(groups);
        if (parsed.isEmpty()
                || !(parsed.size() == 1
                        && parsed.contains(NO_GROUPS_SENTINEL))) {
            return;
        }
        throw new OrgException(
                com.example.spike.org.domain.ErrorCodes.FORBIDDEN, 403,
                "You do not have permission for this action");
    }

    private BigDecimal parseAmount(String amount) {
        if (amount == null || amount.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(amount.trim());
        } catch (NumberFormatException e) {
            throw OrgException.invalid("amount must be a number: " + amount);
        }
    }
}
