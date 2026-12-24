package com.example.spike.security.http;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.context.TenantDefaults;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.RoleView;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.ShadowResult;
import com.example.spike.security.application.RbacRoleService;
import com.example.spike.web.api.HeaderIdentity;

/**
 * API quản trị RBAC nền + mô phỏng quyết định. Cấp quản trị:
 * group {@code admin}/{@code access-hub} (operator Hub, khớp
 * canWriteSecurityPanel ở UI) hoặc permission
 * {@code identity:role:admin}/{@code hub:role:write} mang trong
 * group. Cấp đọc (lát 2 UI): thêm {@code identity:role:view}/
 * {@code hub:role:read} chỉ cho GET + mô phỏng, ghi vẫn 403.
 * Danh tính rỗng fail-closed 403 như các cổng quản trị khác.
 * Tenant luôn lấy từ danh tính, không từ body/tham số; role của
 * tenant khác trả 404 như không tồn tại.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RbacController {

    private static final String ADMIN_GROUP = "admin";
    private static final String OPERATOR_GROUP = "access-hub";
    private static final String ROLE_WRITE = "hub:role:write";
    private static final String ROLE_READ = "hub:role:read";
    private static final String ROLE_VIEW = "identity:role:view";

    private final RbacRoleService service;

    public RbacController(RbacRoleService service) {
        this.service = service;
    }

    public record AssignRequest(String subjectType, String subjectId,
                                Scope scope) {
    }

    public record SimulateRequest(String userId, List<String> groups,
                                  String permission,
                                  List<Scope> scopePath) {
    }

    public record EffectiveRequest(String userId, List<String> groups,
                                   List<Scope> scopePath) {
    }

    public record ShadowCompareRequest(String userId,
                                       List<String> groups,
                                       String permission,
                                       List<Scope> scopePath,
                                       Boolean legacyAllowed) {
    }

    @GetMapping(ApiPaths.PERMISSIONS)
    public List<PermissionDef> permissions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        requireReader(user, tenant, groups);
        return service.permissions();
    }

    @GetMapping(ApiPaths.ROLES)
    public List<RoleView> listRoles(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.listRoles(requireReader(user, tenant, groups)
                .tenantId());
    }

    @GetMapping(ApiPaths.ROLE)
    public RoleView getRole(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey,
            @RequestParam(required = false) Integer version) {
        return service.getRole(
                requireReader(user, tenant, groups).tenantId(), roleKey,
                version);
    }

    @GetMapping(ApiPaths.ROLE_VERSIONS)
    public List<RoleView> listVersions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey) {
        return service.listVersions(
                requireReader(user, tenant, groups).tenantId(), roleKey);
    }

    @PutMapping(ApiPaths.ROLE_DRAFT)
    public RoleView saveDraft(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey,
            @RequestBody(required = false) RoleDefinition definition) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        return service.saveDraft(identity.tenantId(), identity.userId(),
                roleKey, definition);
    }

    @PostMapping(ApiPaths.ROLE_PUBLISH)
    public RoleView publish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        return service.publish(identity.tenantId(), identity.userId(),
                roleKey);
    }

    @PostMapping(ApiPaths.ROLE_RETIRE)
    public RoleView retire(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        return service.retire(identity.tenantId(), identity.userId(),
                roleKey);
    }

    @DeleteMapping(ApiPaths.ROLE_DRAFT)
    public ResponseEntity<Void> deleteDraft(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey) {
        service.deleteDraft(
                requireAdmin(user, tenant, groups).tenantId(), roleKey);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.ASSIGNMENTS)
    public List<AssignmentView> listAssignments(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey) {
        return service.listAssignments(
                requireReader(user, tenant, groups).tenantId(), roleKey);
    }

    @PostMapping(ApiPaths.ASSIGNMENTS)
    public AssignmentView assign(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey,
            @RequestBody(required = false) AssignRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        if (request == null) {
            throw RbacException.invalid("Thiếu nội dung gán vai trò");
        }
        return service.assign(identity.tenantId(), identity.userId(),
                roleKey, request.subjectType(), request.subjectId(),
                request.scope());
    }

    @DeleteMapping(ApiPaths.ASSIGNMENT)
    public ResponseEntity<Void> unassign(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey,
            @PathVariable long assignmentId) {
        service.unassign(requireAdmin(user, tenant, groups).tenantId(),
                roleKey, assignmentId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.SIMULATE)
    public Decision simulate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) SimulateRequest request) {
        HeaderIdentity identity = requireReader(user, tenant, groups);
        if (request == null || request.userId() == null
                || request.userId().isBlank()) {
            throw RbacException.invalid("userId bắt buộc");
        }
        if (!service.isRegistered(request.permission())) {
            throw RbacException.invalid(
                    "permission chưa đăng ký trong registry");
        }
        return service.simulate(identity.tenantId(), request.userId(),
                groupSet(request.groups()), request.permission(),
                request.scopePath());
    }

    @PostMapping(ApiPaths.EFFECTIVE_PERMISSIONS)
    public Map<String, Object> effectivePermissions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) EffectiveRequest request) {
        HeaderIdentity identity = requireReader(user, tenant, groups);
        if (request == null || request.userId() == null
                || request.userId().isBlank()) {
            throw RbacException.invalid("userId bắt buộc");
        }
        return Map.of("userId", request.userId(), "permissions",
                service.effectivePermissions(identity.tenantId(),
                        request.userId(), groupSet(request.groups()),
                        request.scopePath()));
    }

    @GetMapping(ApiPaths.SHADOW_DECISIONS)
    public List<ShadowDecisionView> shadowDecisions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false, defaultValue = "false")
            boolean mismatchesOnly,
            @RequestParam(required = false, defaultValue = "100")
            int limit) {
        return service.shadowDecisions(
                requireAdmin(user, tenant, groups).tenantId(),
                mismatchesOnly, limit);
    }

    /**
     * Ghi một so sánh shadow thủ công (QA/vận hành kiểm chứng
     * differential); hiệu lực trả về luôn là quyết định cũ.
     */
    @PostMapping(ApiPaths.SHADOW_COMPARE)
    public ShadowResult shadowCompare(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false)
            ShadowCompareRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        if (request == null || request.userId() == null
                || request.userId().isBlank()
                || request.legacyAllowed() == null) {
            throw RbacException.invalid(
                    "userId và legacyAllowed bắt buộc");
        }
        return service.shadowCompare(identity.tenantId(),
                request.userId(), groupSet(request.groups()),
                request.permission(), request.scopePath(),
                request.legacyAllowed());
    }

    @ExceptionHandler(RbacException.class)
    public ResponseEntity<Map<String, String>> handle(
            RbacException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }

    private HeaderIdentity requireAdmin(String user, String tenant,
                                        String groups) {
        return require(user, tenant, groups, true);
    }

    private HeaderIdentity requireReader(String user, String tenant,
                                          String groups) {
        return require(user, tenant, groups, false);
    }

    private HeaderIdentity require(String user, String tenant,
                                   String groups, boolean write) {
        HeaderIdentity identity;
        try {
            identity = HeaderIdentity.parse(user, tenant, groups,
                    HeaderIdentity.Policy.LEGACY_SET_OF);
        } catch (IllegalArgumentException e) {
            throw RbacException.forbidden();
        }
        Set<String> callerGroups = identity.groups() == null ? Set.of()
                : identity.groups();
        boolean admin = callerGroups.contains(ADMIN_GROUP)
                || callerGroups.contains(OPERATOR_GROUP)
                || callerGroups.contains(RbacModels.ADMIN_PERMISSION)
                || callerGroups.contains(ROLE_WRITE);
        boolean reader = admin || callerGroups.contains(ROLE_VIEW)
                || callerGroups.contains(ROLE_READ);
        if (identity.userId() == null || identity.userId().isBlank()
                || write && !admin || !write && !reader) {
            throw RbacException.forbidden();
        }
        String tenantId = identity.tenantId() == null
                || identity.tenantId().isBlank()
                        ? TenantDefaults.DEFAULT_TENANT
                        : identity.tenantId();
        return new HeaderIdentity(identity.userId(), tenantId,
                callerGroups);
    }

    private static Set<String> groupSet(List<String> groups) {
        return groups == null ? Set.of() : Set.copyOf(groups);
    }
}
