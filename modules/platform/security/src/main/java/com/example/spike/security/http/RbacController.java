package com.example.spike.security.http;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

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

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.api.StepUpGuard;
import com.example.spike.kernel.context.TenantDefaults;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.PublishApprovalView;
import com.example.spike.security.application.RbacStore.PendingSubjectGrantView;
import com.example.spike.security.api.RbacModels.PublishOutcome;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.RoleView;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.ShadowResult;
import com.example.spike.security.api.RbacModels.SodRuleView;
import com.example.spike.security.application.RbacFeatureAccessService;
import com.example.spike.security.application.RbacFeatureAccessService.ChangesRequest;
import com.example.spike.security.application.RbacFeatureAccessService.ChangesResult;
import com.example.spike.security.application.RbacFeatureAccessService.PermissionAccess;
import com.example.spike.security.application.RbacFeatureAccessService.ClaimsPreviewResult;
import com.example.spike.security.application.RbacFeatureAccessService.PreviewResult;
import com.example.spike.security.application.RbacMatrixService;
import com.example.spike.security.application.RbacMatrixService.CellsRequest;
import com.example.spike.security.application.RbacMatrixService.CellsResult;
import com.example.spike.security.application.RbacMatrixService.Matrix;
import com.example.spike.security.application.RbacMatrixService.MatrixQuery;
import com.example.spike.security.application.RbacRoleService;
import com.example.spike.security.application.RbacSystemRoleSeeder;
import com.example.spike.web.api.HeaderIdentity;

/**
 * API quản trị RBAC nền + mô phỏng quyết định. Chỉ admin tenant:
 * group {@code admin} hiện tại (bootstrap) hoặc permission
 * {@code identity:role:admin} mang trong group; danh tính rỗng
 * fail-closed 403 như các cổng quản trị khác. Tenant luôn lấy từ
 * danh tính, không từ body/tham số; role của tenant khác trả 404
 * như không tồn tại.
 *
 * <p>Lát 2: thao tác chạm permission nhạy cảm (publish/duyệt
 * publish, gán role nhạy cảm, retire role nhạy cảm, sửa quy tắc
 * SoD) qua step-up {@code rbac-admin} của identity khi guard hiện
 * diện; publish nhạy cảm trả 202 + yêu cầu duyệt hai người thay
 * vì publish ngay; gán trực tiếp user bắt buộc {@code reason} +
 * {@code expiresAt} trong body.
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
    /** Hành động step-up của identity cho quản trị RBAC nhạy cảm. */
    static final String STEP_UP_ACTION = "rbac-admin";
    private static final String OPERATOR_GROUP = "access-hub";
    private static final String ROLE_WRITE = "hub:role:write";
    private static final String ROLE_READ = "hub:role:read";
    private static final String ROLE_VIEW = "identity:role:view";

    private final RbacRoleService service;
    private final RbacFeatureAccessService featureService;
    private final RbacMatrixService matrixService;
    private final RbacSystemRoleSeeder seeder;
    private StepUpGuard stepUp;
    private AuditTrail auditTrail;

    public RbacController(RbacRoleService service,
                          RbacFeatureAccessService featureService,
                          RbacMatrixService matrixService,
                          RbacSystemRoleSeeder seeder) {
        this.service = service;
        this.featureService = featureService;
        this.matrixService = matrixService;
        this.seeder = seeder;
    }

    /**
     * Step-up tuỳ chọn như DesignController: vắng guard (unit
     * test/không có identity) thì không đánh giá MFA; trong app
     * guard của identity luôn hiện diện và policy tenant quyết
     * định có bắt buộc MFA hay không.
     */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setStepUp(StepUpGuard stepUp) {
        this.stepUp = stepUp;
    }

    /** Audit mô phỏng/shadow thủ công (D-07), tuỳ chọn ở test. */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    private void audit(String tenantId, String actor, String action,
                       String detail) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(tenantId,
                    AuditDefaults.AUTHORITY, action, actor, "rbacRole",
                    null, AuditDefaults.SUCCESS, detail)
                    .withContext(AuditTrail.Context.of("security",
                            "hub/roles").withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit không phá thao tác quản trị.
        }
    }

    public record AssignRequest(String subjectType, String subjectId,
                                Scope scope, Instant expiresAt,
                                String reason) {
    }

    public record SodRuleRequest(String leftRoleKey,
                                 String rightRoleKey, String reason,
                                 Boolean enabled) {
    }

    public record RejectRequest(String reason) {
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
            @RequestBody(required = false) RoleDefinition definition,
            @RequestParam(required = false)
            Integer expectedVersion) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        return service.saveDraft(identity.tenantId(), identity.userId(),
                roleKey, definition, expectedVersion);
    }

    /**
     * Publish: 200 + role khi publish ngay; 202 + yêu cầu duyệt
     * khi draft chạm permission nhạy cảm/admin (người thứ hai
     * duyệt qua {@code /publish-approvals/{id}/approve}).
     */
    @PostMapping(ApiPaths.ROLE_PUBLISH)
    public ResponseEntity<?> publish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        if (service.isSensitiveRole(identity.tenantId(), roleKey)) {
            requireStepUp(identity.tenantId(), request);
        }
        PublishOutcome outcome = service.publish(identity.tenantId(),
                identity.userId(), roleKey);
        return outcome.published()
                ? ResponseEntity.ok(outcome.role())
                : ResponseEntity.accepted().body(outcome.approval());
    }

    @GetMapping(ApiPaths.PUBLISH_APPROVALS)
    public List<PublishApprovalView> publishApprovals(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) String status) {
        return service.listPublishApprovals(
                requireAdmin(user, tenant, groups).tenantId(), status);
    }

    @PostMapping(ApiPaths.PUBLISH_APPROVAL_APPROVE)
    public RoleView approvePublish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable long approvalId,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        requireStepUp(identity.tenantId(), request);
        return service.approvePublish(identity.tenantId(),
                identity.userId(), approvalId);
    }

    @PostMapping(ApiPaths.PUBLISH_APPROVAL_REJECT)
    public PublishApprovalView rejectPublish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable long approvalId,
            @RequestBody(required = false) RejectRequest body) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        return service.rejectPublish(identity.tenantId(),
                identity.userId(), approvalId,
                body == null ? null : body.reason());
    }

    @GetMapping(ApiPaths.SOD_RULES)
    public List<SodRuleView> sodRules(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.listSodRules(
                requireAdmin(user, tenant, groups).tenantId());
    }

    @PutMapping(ApiPaths.SOD_RULE)
    public SodRuleView upsertSodRule(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String ruleKey,
            @RequestBody(required = false) SodRuleRequest body,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        requireStepUp(identity.tenantId(), request);
        if (body == null) {
            throw RbacException.invalid("Thiếu nội dung quy tắc SoD");
        }
        return service.upsertSodRule(identity.tenantId(),
                identity.userId(), ruleKey, body.leftRoleKey(),
                body.rightRoleKey(), body.reason(),
                body.enabled() == null || body.enabled());
    }

    @DeleteMapping(ApiPaths.SOD_RULE)
    public ResponseEntity<Void> deleteSodRule(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String ruleKey,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        requireStepUp(identity.tenantId(), request);
        service.deleteSodRule(identity.tenantId(), identity.userId(),
                ruleKey);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.ROLE_RETIRE)
    public RoleView retire(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String roleKey,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        if (service.isSensitiveRole(identity.tenantId(), roleKey)) {
            requireStepUp(identity.tenantId(), request);
        }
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
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        service.deleteDraft(identity.tenantId(), identity.userId(),
                roleKey);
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
            @RequestBody(required = false) AssignRequest body,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        if (body == null) {
            throw RbacException.invalid("Thiếu nội dung gán vai trò");
        }
        if (service.isSensitiveRole(identity.tenantId(), roleKey)) {
            requireStepUp(identity.tenantId(), request);
        }
        return service.assign(identity.tenantId(), identity.userId(),
                identity.groups(), roleKey, body.subjectType(),
                body.subjectId(), body.scope(), body.expiresAt(),
                body.reason());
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
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        service.unassign(identity.tenantId(), identity.userId(),
                roleKey, assignmentId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Permission hiệu lực của chính caller (cho UI ẩn menu/tab
     * theo RBAC). Mọi user đã đăng nhập đọc được của mình; danh
     * tính rỗng fail-closed 403. Header danh tính được máy chủ
     * ghi đè từ session OIDC khi có session.
     */
    @GetMapping(ApiPaths.ME_PERMISSIONS)
    public Map<String, Object> myPermissions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        if (user == null || user.isBlank()) {
            throw RbacException.forbidden();
        }
        String tenantId = tenant == null || tenant.isBlank()
                ? TenantDefaults.DEFAULT_TENANT : tenant.trim();
        Set<String> callerGroups = groupSet(
                groups == null ? List.of()
                        : List.of(groups.split(",")));
        seeder.ensureSeeded(tenantId);
        java.util.TreeSet<String> permissions =
                new java.util.TreeSet<>(service.effectivePermissions(
                        tenantId, user.trim(), callerGroups, null));
        // Group legacy vẫn mở đúng bề mặt cũ trong giai đoạn
        // chuyển đổi (khớp gate enforce + differential).
        if (callerGroups.contains(ADMIN_GROUP)) {
            service.permissions().forEach(
                    def -> permissions.add(def.key()));
        }
        if (callerGroups.contains("access-slas")) {
            permissions.add("sla:sla:view");
            permissions.add("sla:sla:update");
            permissions.add("sla:sla:delete");
        }
        return Map.of("userId", user.trim(), "tenantId", tenantId,
                "groups", callerGroups.stream().sorted().toList(),
                "permissions", List.copyOf(permissions));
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
        Decision decision = service.simulate(identity.tenantId(),
                request.userId(), groupSet(request.groups()),
                request.permission(), request.scopePath());
        audit(identity.tenantId(), identity.userId(),
                "rbac-role.view", "simulate user=" + request.userId()
                        + " permission=" + request.permission()
                        + " allowed=" + decision.allowed());
        return decision;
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
        // Shadow differential chi cap quan tri (lat 2 UI C).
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
        ShadowResult result = service.shadowCompare(
                identity.tenantId(), request.userId(),
                groupSet(request.groups()), request.permission(),
                request.scopePath(), request.legacyAllowed());
        audit(identity.tenantId(), identity.userId(),
                "rbac-role.view", "shadow-compare user="
                        + request.userId() + " permission="
                        + request.permission() + " matched="
                        + result.matched());
        return result;
    }

    public record AllowedGroupRequest(String group,
                                      String resourceType) {
    }

    /**
     * Seed role hệ thống + mapping group cũ cho tenant của
     * caller (idempotent, không ghi đè tuỳ biến admin). Cổng bề
     * mặt cũng seed lười ở lần chạm đầu; endpoint này cho vận
     * hành chủ động seed/kiểm chứng.
     */
    @PostMapping(ApiPaths.SYSTEM_ROLES_SEED)
    public Map<String, Object> seedSystemRoles(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        var outcome = seeder.ensureSeeded(identity.tenantId());
        return Map.of("tenantId", outcome.tenantId(),
                "rolesCreated", outcome.rolesCreated(),
                "assignmentsCreated", outcome.assignmentsCreated(),
                "alreadySeeded", outcome.alreadySeeded());
    }

    /**
     * Mapping allowedGroups của một định nghĩa dữ liệu: group
     * nhận reader thu hẹp theo resourceType (idempotent).
     */
    @PostMapping(ApiPaths.SYSTEM_ROLES_ALLOWED_GROUPS)
    public Map<String, Object> seedAllowedGroup(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false)
            AllowedGroupRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        if (request == null) {
            throw RbacException.invalid(
                    "group và resourceType bắt buộc");
        }
        var outcome = seeder.ensureAllowedGroupMapping(
                identity.tenantId(), request.group(),
                request.resourceType());
        return Map.of("tenantId", outcome.tenantId(),
                "rolesCreated", outcome.rolesCreated(),
                "assignmentsCreated", outcome.assignmentsCreated(),
                "alreadySeeded", outcome.alreadySeeded());
    }


    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(
            ignoreUnknown = true)
    public record PreviewRequest(String userId, String permission) {
    }

    /**
     * Projection theo tính năng của một permission: role nào
     * allow/deny (published + draft, gồm wildcard), chủ thể nào
     * có đường tới quyền và qua đâu. Cấp đọc.
     */
    @GetMapping(ApiPaths.PERMISSION_ACCESS)
    public PermissionAccess permissionAccess(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        HeaderIdentity identity = requireReader(user, tenant, groups);
        seeder.ensureSeeded(identity.tenantId());
        return featureService.access(identity.tenantId(), key);
    }

    /**
     * Thay đổi theo tính năng: sửa effect của role và/hoặc
     * chọn/bỏ chọn chủ thể nhận quyền trực tiếp. 200 khi áp dụng
     * hết; 202 khi có phần publish nhạy cảm chờ duyệt hai người
     * (phần đó chưa có hiệu lực, chủ thể chưa được gán).
     */
    @PostMapping(ApiPaths.PERMISSION_CHANGES)
    public ResponseEntity<ChangesResult> permissionChanges(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody(required = false) ChangesRequest body,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        seeder.ensureSeeded(identity.tenantId());
        if (featureService.requiresStepUp(identity.tenantId(), key,
                body)) {
            requireStepUp(identity.tenantId(), request);
        }
        ChangesResult result = featureService.changes(
                identity.tenantId(), identity.userId(),
                identity.groups(), key, body);
        return result.pendingApprovals().isEmpty()
                ? ResponseEntity.ok(result)
                : ResponseEntity.accepted().body(result);
    }

    /**
     * Mô phỏng một user trên một permission: group do server
     * resolve từ membership chuẩn (không nhận group từ client),
     * kèm bypass legacy admin/access-slas. Cấp đọc.
     */
    @PostMapping(ApiPaths.PREVIEW)
    public PreviewResult preview(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) PreviewRequest body) {
        HeaderIdentity identity = requireReader(user, tenant, groups);
        if (body == null) {
            throw RbacException.invalid(
                    "userId và permission bắt buộc");
        }
        seeder.ensureSeeded(identity.tenantId());
        PreviewResult result = featureService.preview(
                identity.tenantId(), body.userId(), body.permission());
        audit(identity.tenantId(), identity.userId(),
                "rbac-role.view", "preview user=" + body.userId()
                        + " permission=" + body.permission()
                        + " effective=" + result.effective()
                        + " groupsResolved="
                        + result.groupsResolvedFlag());
        return result;
    }

    /**
     * Ma trận theo tính năng/action của tenant caller: hàng
     * permission, ô role/group/user allow/deny/none, gán chờ
     * duyệt. Cấp đọc; tenant từ danh tính, không từ tham số.
     */
    @GetMapping(ApiPaths.MATRIX)
    public Matrix matrix(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String feature,
            @RequestParam(required = false) String q,
            @RequestParam(required = false,
                    defaultValue = "false") boolean sensitiveOnly,
            @RequestParam(required = false) String effect) {
        HeaderIdentity identity = requireReader(user, tenant, groups);
        seeder.ensureSeeded(identity.tenantId());
        Matrix matrix = matrixService.matrix(identity.tenantId(),
                new MatrixQuery(module, feature, q, sensitiveOnly,
                        effect));
        audit(identity.tenantId(), identity.userId(),
                "rbac-role.view", "matrix rows=" + matrix.total()
                        + " module=" + module + " feature="
                        + feature + " sensitiveOnly="
                        + sensitiveOnly + " effect=" + effect);
        return matrix;
    }

    /**
     * Ghi lô ô ma trận (role/group/user theo hàng): 200 khi áp
     * hết, 202 khi có phần nhạy cảm chờ duyệt hai người.
     */
    @PostMapping(ApiPaths.MATRIX_CELLS)
    public ResponseEntity<CellsResult> matrixCells(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) CellsRequest body,
            HttpServletRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
        seeder.ensureSeeded(identity.tenantId());
        if (matrixService.requiresStepUp(identity.tenantId(),
                body)) {
            requireStepUp(identity.tenantId(), request);
        }
        CellsResult result = matrixService.applyCells(
                identity.tenantId(), identity.userId(),
                identity.groups(), body);
        return result.pendingCount() == 0
                ? ResponseEntity.ok(result)
                : ResponseEntity.accepted().body(result);
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(
            ignoreUnknown = true)
    public record ClaimsPreviewRequest(String userId,
                                       String permission,
                                       List<String> groups,
                                       List<String> roles,
                                       List<Scope> scopePath) {
    }

    /**
     * Mô phỏng ánh xạ JWT claims groups+roles -> authority,
     * đối chiếu membership chuẩn của tenant caller. Cấp đọc;
     * tenant trong claims mô phỏng bị bỏ qua.
     */
    @PostMapping(ApiPaths.PREVIEW_CLAIMS)
    public ClaimsPreviewResult previewClaims(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false)
            ClaimsPreviewRequest body) {
        HeaderIdentity identity = requireReader(user, tenant, groups);
        if (body == null) {
            throw RbacException.invalid(
                    "userId và permission bắt buộc");
        }
        seeder.ensureSeeded(identity.tenantId());
        ClaimsPreviewResult result = featureService.previewClaims(
                identity.tenantId(), body.userId(),
                body.permission(), body.groups(), body.roles(),
                body.scopePath());
        audit(identity.tenantId(), identity.userId(),
                "rbac-role.view", "preview-claims user="
                        + body.userId() + " permission="
                        + body.permission() + " effective="
                        + result.effective() + " unknown="
                        + result.unknownAuthorities());
        return result;
    }

    /**
     * Hợp đồng ánh xạ claims -> RBAC subject (own-decision):
     * groups và roles gộp một tập authority, so khớp chuỗi
     * chính xác với subject group của assignment trong tenant
     * của phiên đã xác thực; authority không có assignment thì
     * không mở quyền nào; preview đối chiếu canonical và loại
     * authority chỉ có trong claim khỏi quyết định hiệu lực.
     */
    @GetMapping(ApiPaths.CLAIMS_MAPPING)
    public Map<String, Object> claimsMapping(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        requireReader(user, tenant, groups);
        return Map.of(
                "groupsClaim", "groups",
                "rolesClaim", "roles",
                "merge", "groups+roles gộp một tập authority",
                "subjectMatch",
                "so khớp chuỗi chính xác với subject group của "
                        + "assignment, trong tenant của phiên",
                "tenantSource",
                "tenant của phiên/token đã xác thực, không lấy "
                        + "từ body mô phỏng",
                "unknownAuthority",
                "không có assignment khớp thì không mở quyền; "
                        + "preview loại authority ngoài membership "
                        + "chuẩn khỏi quyết định hiệu lực",
                "legacyBypass",
                "admin mọi permission, access-slas chỉ SLA "
                        + "legacy, hiện rõ trong preview");
    }

    /** Gán chủ thể chờ duyệt hai người (chỉ cấp quản trị). */
    @GetMapping(ApiPaths.PENDING_SUBJECT_GRANTS)
    public List<PendingSubjectGrantView> pendingSubjectGrants(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) String status) {
        return service.listPendingSubjectGrants(
                requireAdmin(user, tenant, groups).tenantId(),
                status);
    }

    @ExceptionHandler(RbacException.class)
    public ResponseEntity<Map<String, String>> handle(
            RbacException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }

    private HeaderIdentity requireReader(String user, String tenant,
                                         String groups) {
        return requireAccess(user, tenant, groups, false);
    }

    private void requireStepUp(String tenantId,
                               HttpServletRequest request) {
        if (stepUp != null) {
            stepUp.require(tenantId, STEP_UP_ACTION, request);
        }
    }

    private HeaderIdentity requireAdmin(String user, String tenant,
                                        String groups) {
        return requireAccess(user, tenant, groups, true);
    }

    /**
     * Cổng quản trị vai trò theo contract Hub (QA D-02):
     * {@code hub:role:read} xem, {@code hub:role:write} sửa,
     * {@code access-hub}/{@code admin} toàn quyền; admin qua
     * assignment RBAC ({@code identity:role:admin} hoặc
     * {@code hub:role:*}) cũng vào được. Thiếu user hoặc tenant
     * là 403 fail-closed, không rơi vào tenant mặc định (D-08);
     * group trùng được dedupe như các cổng khác.
     */
    private HeaderIdentity requireAccess(String user, String tenant,
                                         String groups,
                                         boolean write) {
        if (user == null || user.isBlank() || tenant == null
                || tenant.isBlank()) {
            throw RbacException.forbidden();
        }
        Set<String> callerGroups = new java.util.LinkedHashSet<>();
        if (groups != null) {
            for (String group : groups.split(",")) {
                if (!group.isBlank()) {
                    callerGroups.add(group.trim());
                }
            }
        }
        String tenantId = tenant.trim();
        String userId = user.trim();
        boolean legacy = callerGroups.contains(ADMIN_GROUP)
                || callerGroups.contains("access-hub")
                || callerGroups.contains(RbacModels.ADMIN_PERMISSION)
                || callerGroups.contains("hub:role:write")
                || !write && (callerGroups.contains("hub:role:read")
                        || callerGroups.contains("identity:role:view"));
        if (!legacy) {
            seeder.ensureSeeded(tenantId);
            var scopePath = List.of(
                    new com.example.spike.security.api.RbacModels
                            .Scope("surface", "hub"));
            legacy = service.decide(tenantId, userId, callerGroups,
                    RbacModels.ADMIN_PERMISSION, scopePath).allowed()
                    || service.decide(tenantId, userId, callerGroups,
                            "hub:role:write", scopePath).allowed()
                    || !write && (service.decide(tenantId, userId,
                            callerGroups, "hub:role:read", scopePath)
                            .allowed()
                            || service.decide(tenantId, userId,
                                    callerGroups, "identity:role:view",
                                    scopePath).allowed());
        }
        if (!legacy) {
            throw RbacException.forbidden();
        }
        return new HeaderIdentity(userId, tenantId, callerGroups);
    }

    private static Set<String> groupSet(List<String> groups) {
        return groups == null ? Set.of() : Set.copyOf(groups);
    }
}
