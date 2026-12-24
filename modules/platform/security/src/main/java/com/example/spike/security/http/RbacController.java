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
import com.example.spike.security.api.RbacModels.PublishOutcome;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.RoleView;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.ShadowResult;
import com.example.spike.security.api.RbacModels.SodRuleView;
import com.example.spike.security.application.RbacRoleService;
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
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RbacController {

    private static final String ADMIN_GROUP = "admin";
    /** Hành động step-up của identity cho quản trị RBAC nhạy cảm. */
    static final String STEP_UP_ACTION = "rbac-admin";

    private final RbacRoleService service;
    private StepUpGuard stepUp;
    private AuditTrail auditTrail;

    public RbacController(RbacRoleService service) {
        this.service = service;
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
        requireAdmin(user, tenant, groups);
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
        return service.listRoles(requireAdmin(user, tenant, groups)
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
                requireAdmin(user, tenant, groups).tenantId(), roleKey,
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
                requireAdmin(user, tenant, groups).tenantId(), roleKey);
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
                requireAdmin(user, tenant, groups).tenantId(), roleKey);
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

    @PostMapping(ApiPaths.SIMULATE)
    public Decision simulate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) SimulateRequest request) {
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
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
        HeaderIdentity identity = requireAdmin(user, tenant, groups);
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

    @ExceptionHandler(RbacException.class)
    public ResponseEntity<Map<String, String>> handle(
            RbacException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }

    private void requireStepUp(String tenantId,
                               HttpServletRequest request) {
        if (stepUp != null) {
            stepUp.require(tenantId, STEP_UP_ACTION, request);
        }
    }

    private HeaderIdentity requireAdmin(String user, String tenant,
                                        String groups) {
        HeaderIdentity identity;
        try {
            identity = HeaderIdentity.parse(user, tenant, groups,
                    HeaderIdentity.Policy.LEGACY_SET_OF);
        } catch (IllegalArgumentException e) {
            throw RbacException.forbidden();
        }
        Set<String> callerGroups = identity.groups() == null ? Set.of()
                : identity.groups();
        if (identity.userId() == null || identity.userId().isBlank()
                || !callerGroups.contains(ADMIN_GROUP)
                        && !callerGroups.contains(
                                RbacModels.ADMIN_PERMISSION)) {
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
